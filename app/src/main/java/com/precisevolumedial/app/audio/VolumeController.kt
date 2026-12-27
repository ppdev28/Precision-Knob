package com.precisevolumedial.app.audio

import android.content.Context
import android.database.ContentObserver
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.roundToInt

/**
 * Snapshot of one stream.
 * - Native streams: [percent] is rounded to the nearest system step.
 * - Fine media volume ([fine] = true): [percent] has 1% resolution = system step + [trimDb] attenuation.
 */
data class StreamVolume(
    val level: Int = 0,
    val min: Int = 0,
    val max: Int = 0,
    val muted: Boolean = false,
    val percent: Int = 0,
    val trimDb: Float = 0f,
    val fine: Boolean = false,
    /** Set by [VolumeController.step]: the device refused the system step this change needs. */
    val refused: Boolean = false,
) {
    val available: Boolean get() = max > min
    val steps: Int get() = max - min
}

class VolumeController(context: Context, private val fx: AudioFxEngine) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val percentBeforeMute = mutableMapOf<AudioStreamType, Int>()
    private val tableCache = mutableMapOf<Triple<Int, Int, Int>, List<Float>>()

    /** Volume moved by this app (service, dial, popup): fine trim changes never reach the system observer. */
    private val local = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private var trimDb = 0f
    private var lastSetLevel: Int? = null
    private var lastSetAt = 0L

    /** A step the system was asked to make for us (see [handOver]) and has not been seen yet. */
    private data class Handover(val level: Int, val percent: Int, val at: Long)
    private var handover: Handover? = null

    /** Fine (1%) control needs the global audio effect, and only applies to media: the trim affects the whole mix. */
    fun isFine(stream: AudioStreamType) = stream == AudioStreamType.Media && fx.isTrimAvailable

    fun read(stream: AudioStreamType): StreamVolume {
        val id = stream.androidStream
        val min = audioManager.getStreamMinVolume(id)
        val max = audioManager.getStreamMaxVolume(id)
        val level = audioManager.getStreamVolume(id)
        val muted = audioManager.isStreamMute(id) || (level == min && min == 0)
        val base = StreamVolume(level = level, min = min, max = max, muted = muted)
        if (max <= min) return base

        if (!isFine(stream)) {
            // The trim belongs to Media only: reading Ring or Alarm (the popup does) must not clear it.
            if (stream == AudioStreamType.Media) {
                trimDb = 0f
                handover = null
            }
            return base.copy(percent = (((level - min) * 100f) / (max - min)).roundToInt().coerceIn(0, 100))
        }
        detectExternalChange(level)
        val table = stepTable(stream, min, max)
        val percent = handover?.percent ?: VolumeMapper.percentFor(level - min, trimDb, table)
        return base.copy(
            // Silenced by attenuation alone when the device refuses to go down to step 0.
            muted = muted || percent == 0,
            percent = percent,
            trimDb = trimDb,
            fine = true,
        )
    }

    /** Sets 0..100%. Media gets 1% resolution; other streams snap to the nearest system step. */
    fun setPercent(stream: AudioStreamType, percent: Int): StreamVolume {
        val current = read(stream)
        if (!current.available) return current
        val p = percent.coerceIn(0, 100)
        if (!current.fine) {
            return setLevel(stream, current.min + (p * current.steps / 100f).roundToInt())
        }
        handover = null
        val table = stepTable(stream, current.min, current.max)
        val target = VolumeMapper.targetFor(p, table)
        trimDb = target.trimDb
        fx.setTrimDb(trimDb)
        return setLevel(stream, current.min + target.index) { actual ->
            // The trim was meant for another step: recompute it, or the volume jumps the wrong way.
            trimDb = VolumeMapper.trimFor(p, actual - current.min, table)
            fx.setTrimDb(trimDb)
        }
    }

    /** One step = 1% for media, one system step otherwise. */
    fun step(stream: AudioStreamType, delta: Int): StreamVolume {
        val current = read(stream)
        if (current.fine) return setPercent(stream, current.percent + delta)
        return setLevel(stream, (current.level + delta).coerceIn(current.min, current.max))
    }

    /**
     * Some ROMs silently ignore volume changes from apps that are not on screen, but still obey the volume keys.
     * Call this right before letting the system handle a key up: it prepares the trim for the next system step, so
     * that the result is [percent] (or as close as one step allows) instead of the full step.
     */
    fun handOver(stream: AudioStreamType, percent: Int) {
        val current = read(stream)
        if (!current.fine || current.level >= current.max) return
        val table = stepTable(stream, current.min, current.max)
        val next = current.level + 1
        trimDb = VolumeMapper.trimFor(percent, next - current.min, table)
        fx.setTrimDb(trimDb)
        handover = Handover(next, VolumeMapper.percentFor(next - current.min, trimDb, table), SystemClock.uptimeMillis())
    }

    fun toggleMute(stream: AudioStreamType): StreamVolume {
        val current = read(stream)
        if (current.muted) {
            if (audioManager.isStreamMute(stream.androidStream)) {
                audioManager.adjustStreamVolume(stream.androidStream, AudioManager.ADJUST_UNMUTE, 0)
            }
            return setPercent(stream, percentBeforeMute.remove(stream)?.takeIf { it > 0 } ?: 10)
        }
        percentBeforeMute[stream] = current.percent
        return setPercent(stream, 0)
    }

    /** [onRefused] runs with the real level when the system did not apply [level]. */
    private fun setLevel(stream: AudioStreamType, level: Int, onRefused: (Int) -> Unit = {}): StreamVolume {
        if (stream == AudioStreamType.Media) {
            lastSetLevel = level
            lastSetAt = SystemClock.uptimeMillis()
        }
        try {
            audioManager.setStreamVolume(stream.androidStream, level, 0)
        } catch (_: SecurityException) {
            // Some ROMs refuse volume changes (e.g. Do Not Disturb policy); the state is re-read below.
        }
        // Other ROMs ignore the call without any error, so the result is always checked.
        var actual = audioManager.getStreamVolume(stream.androidStream)
        if (actual != level) actual = adjustTo(stream, actual, level)
        if (actual != level) onRefused(actual)
        // Notify only now: trim and system step are both applied, so a listener never reads a half-updated state.
        local.tryEmit(Unit)
        val result = read(stream)
        // With fine control, a step that is too loud is not a problem: the trim covers the difference.
        return result.copy(refused = if (result.fine) actual < level else actual != level)
    }

    /** realmeUI blocks setStreamVolume for apps that are not on screen, but not single steps. Returns the level reached. */
    private fun adjustTo(stream: AudioStreamType, from: Int, level: Int): Int {
        val direction = if (level > from) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        var current = from
        while (current != level) {
            try {
                audioManager.adjustStreamVolume(stream.androidStream, direction, 0)
            } catch (_: SecurityException) {
                break
            }
            val next = audioManager.getStreamVolume(stream.androidStream)
            // Stop when refused, and never go past the target.
            if (next == current || (next > level) != (current > level)) return next
            current = next
        }
        return current
    }

    /** Hardware keys or other apps moved the system step: the old trim no longer applies. */
    private fun detectExternalChange(level: Int) {
        handover?.let {
            val landed = level == it.level
            if (!landed && level < it.level && SystemClock.uptimeMillis() - it.at <= SettleMs) return
            handover = null
            if (!landed) {
                // The system did something else with the key: go back to a plain system step.
                trimDb = 0f
                fx.setTrimDb(0f)
            }
            lastSetLevel = level
            return
        }
        val expected = lastSetLevel
        val settled = SystemClock.uptimeMillis() - lastSetAt > SettleMs
        if (settled && expected != level && trimDb != 0f) {
            trimDb = 0f
            fx.setTrimDb(0f)
        }
        lastSetLevel = level
    }

    private fun stepTable(stream: AudioStreamType, min: Int, max: Int): List<Float> {
        val device = outputDeviceType()
        return tableCache.getOrPut(Triple(stream.androidStream, device, max - min)) {
            val raw = runCatching {
                (min..max).map { audioManager.getStreamVolumeDb(stream.androidStream, it, device) }
            }.getOrNull()
            val table = raw?.let(VolumeMapper::normalize)
            if (table != null && VolumeMapper.isUsable(table)) table else VolumeMapper.linearTable(max - min)
        }
    }

    private fun outputDeviceType(): Int {
        val connected = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }.toSet()
        return DevicePriority.firstOrNull { it in connected } ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    }

    /** Emits whenever any volume changes (hardware keys, other apps, system UI, this app's own fine trim). */
    fun changes(): Flow<Unit> = merge(local, systemChanges())

    private fun systemChanges(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        appContext.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, observer)
        awaitClose { appContext.contentResolver.unregisterContentObserver(observer) }
    }

    private companion object {
        const val SettleMs = 600L
        val DevicePriority = listOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        )
    }
}
