package com.precisevolumedial.app.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.precisevolumedial.app.R
import com.precisevolumedial.app.ui.theme.Spacing
import com.precisevolumedial.app.update.UpdateError
import com.precisevolumedial.app.update.UpdateManager
import com.precisevolumedial.app.update.UpdateState

/** New version offer, download progress and errors. The system installer shows its own confirmation after this. */
@Composable
fun UpdateDialog(updates: UpdateManager) {
    val visible by updates.dialogVisible.collectAsStateWithLifecycle()
    val state by updates.state.collectAsStateWithLifecycle()
    if (!visible) return
    val release = when (val s = state) {
        is UpdateState.Available -> s.release
        is UpdateState.Downloading -> s.release
        is UpdateState.Installing -> s.release
        else -> return
    }

    AlertDialog(
        onDismissRequest = updates::hideDialog,
        title = { Text(stringResource(R.string.update_title, release.version)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                when (val s = state) {
                    is UpdateState.Downloading -> {
                        Text(stringResource(R.string.update_downloading, s.percent))
                        LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    is UpdateState.Installing -> Text(stringResource(R.string.update_installing))
                    is UpdateState.Available -> {
                        s.error?.let { Text(stringResource(it.label()), color = MaterialTheme.colorScheme.error) }
                        Text(
                            plainNotes(release.notes),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                        )
                    }
                    else -> Unit
                }
            }
        },
        confirmButton = {
            if (state !is UpdateState.Downloading) {
                TextButton(onClick = updates::downloadAndInstall) {
                    val retry = state is UpdateState.Installing || (state as? UpdateState.Available)?.error != null
                    Text(stringResource(if (retry) R.string.update_retry else R.string.update_install))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = updates::hideDialog) {
                Text(stringResource(if (state is UpdateState.Downloading) R.string.update_hide else R.string.update_later))
            }
        },
    )
}

private fun UpdateError.label(): Int = when (this) {
    UpdateError.Download -> R.string.update_error_download
    UpdateError.Signature -> R.string.update_error_signature
    UpdateError.Install -> R.string.update_error_install
}

/** Release notes are Markdown: drop the marks that would show up as noise. */
private fun plainNotes(markdown: String): String = markdown.lineSequence()
    .map { it.trimEnd().replace(Regex("^#+\\s*"), "").replace(Regex("^- "), "• ").replace("**", "").replace("`", "") }
    .joinToString("\n").trim()
