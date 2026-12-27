package com.precisevolumedial.app.update

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A published version: [apkUrl] is the APK attached to the GitHub release. */
data class AppRelease(val version: String, val notes: String, val apkUrl: String, val size: Long, val sha256: String?)

/** Reads the public GitHub releases of the project. No account, token or device data is sent. */
class UpdateClient {
    /** Latest stable release, or null when it has no APK attached. Blocking: call it off the main thread. */
    fun latest(): AppRelease? {
        val text = open(LatestUrl).use { it.inputStream.bufferedReader().readText() }
        val json = JSONObject(text)
        val assets = json.getJSONArray("assets")
        val apk = (0 until assets.length()).map(assets::getJSONObject)
            .firstOrNull { it.getString("name").endsWith(".apk") && it.getString("browser_download_url").startsWith(DownloadPrefix) }
            ?: return null
        return AppRelease(
            version = json.getString("tag_name").removePrefix("v"),
            notes = json.optString("body"),
            apkUrl = apk.getString("browser_download_url"),
            size = apk.getLong("size"),
            sha256 = apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
        )
    }

    /** Downloads to [target], reporting 0..100. Throws when the file does not match the published size and hash. */
    fun download(release: AppRelease, target: File, onProgress: (Int) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        var done = 0L
        open(release.apkUrl).use { connection ->
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        done += read
                        if (done > release.size) throw IOException("Unexpected file size")
                        onProgress((done * 100 / release.size).toInt())
                    }
                }
            }
        }
        if (done != release.size) throw IOException("Incomplete download")
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        if (release.sha256 != null && !hash.equals(release.sha256, ignoreCase = true)) throw IOException("Checksum mismatch")
    }

    private fun open(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        // The default agent carries the phone model and Android build.
        connection.setRequestProperty("User-Agent", "PreciseKnob")
        if (connection.responseCode != 200) {
            val code = connection.responseCode
            connection.disconnect()
            throw IOException("HTTP $code")
        }
        return connection
    }

    private inline fun <T> HttpURLConnection.use(block: (HttpURLConnection) -> T): T = try { block(this) } finally { disconnect() }

    private companion object {
        const val LatestUrl = "https://api.github.com/repos/ppdev28/Precision-Knob/releases/latest"
        const val DownloadPrefix = "https://github.com/ppdev28/Precision-Knob/releases/download/"
    }
}

/** Compares dotted versions numerically ("1.10.0" > "1.9"). Anything that is not a plain version is never newer. */
fun isNewerVersion(candidate: String, current: String): Boolean {
    val a = parseVersion(candidate) ?: return false
    val b = parseVersion(current) ?: return false
    for (i in 0 until maxOf(a.size, b.size)) {
        val diff = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
        if (diff != 0) return diff > 0
    }
    return false
}

private fun parseVersion(text: String): List<Int>? =
    text.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: return null }
