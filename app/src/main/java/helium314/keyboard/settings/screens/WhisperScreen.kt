// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.BackButton
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.whisper.LocalModel
import helium314.keyboard.latin.whisper.ModelDownloadManager
import helium314.keyboard.latin.whisper.SherpaClient
import helium314.keyboard.settings.Setting
import helium314.keyboard.settings.preferences.ListPreference

@Composable
fun WhisperSettingsScreen(onClickBack: () -> Unit) {
    Scaffold(
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text(stringResource(R.string.whisper_settings_title)) },
                navigationIcon = {
                    BackButton(onClickBack)
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            LanguageSelector()

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            MicButtonModeSelector()

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            TextCleanupSection()

            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.dictation_model_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            ModelSelector()
            ThreadSelector()
            KeepModelLoadedRow()
        }
    }
}

@Composable
private fun LanguageSelector() {
    val context = LocalContext.current
    val prefs = context.prefs()
    val items = listOf("fr", "en", "nl", "de", "auto")
    val labels = listOf("Francais", "English", "Nederlands", "Deutsch", "Auto-detect")
    var selected by remember {
        mutableStateOf(
            prefs.getString(Settings.PREF_WHISPER_LANGUAGE, Defaults.PREF_WHISPER_LANGUAGE)!!
        )
    }

    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            text = stringResource(R.string.whisper_language_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(8.dp))
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            items.forEachIndexed { index, value ->
                SegmentedButton(
                    selected = selected == value,
                    onClick = {
                        selected = value
                        prefs.edit { putString(Settings.PREF_WHISPER_LANGUAGE, value) }
                    },
                    shape = SegmentedButtonDefaults.itemShape(index, items.size)
                ) {
                    Text(labels[index], style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

fun createWhisperSettings(context: Context) = listOf(
    Setting(context, Settings.PREF_WHISPER_LANGUAGE, R.string.whisper_language_title) {
        val items = listOf(
            "Francais" to "fr",
            "English" to "en",
            "Nederlands" to "nl",
            "Deutsch" to "de",
            "Auto-detect" to "auto",
        )
        ListPreference(it, items, Defaults.PREF_WHISPER_LANGUAGE)
    },
)

/** The models of [LocalModel], with download and delete for the chosen one. */
@Composable
private fun ModelSelector() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { ModelDownloadManager.refresh(context) }
    val state = ModelDownloadManager.state
    val enabled = state !is ModelDownloadManager.State.Downloading

    Column(modifier = Modifier.selectableGroup()) {
        LocalModel.entries.forEach { model ->
            val selected = model == ModelDownloadManager.selected
            val size = "${model.totalBytes / 1_000_000} MB"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected, enabled = enabled, role = Role.RadioButton) { ModelDownloadManager.select(context, model) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = selected, onClick = null, enabled = enabled)
                Column(modifier = Modifier.padding(start = 12.dp)) {
                    Text(model.title, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = stringResource(model.summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (selected && state is ModelDownloadManager.State.Installed) "$size · ${stringResource(R.string.whisper_active)}" else size,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (selected) ModelDownloadControls(showDelete = true)
                }
            }
        }
    }
}

/** Number of CPU threads of the engine, with the time of the last dictation to compare values. */
@Composable
private fun ThreadSelector() {
    val context = LocalContext.current
    val prefs = context.prefs()
    val items = listOf(2, 4, 6, 8)
    var selected by remember {
        mutableIntStateOf(prefs.getInt(Settings.PREF_DICTATION_THREADS, Defaults.PREF_DICTATION_THREADS))
    }

    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            text = stringResource(R.string.dictation_threads_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = SherpaClient.lastDecode?.let {
                stringResource(R.string.dictation_threads_last, it.audioMs / 1000f, it.decodeMs, it.threads)
            } ?: stringResource(R.string.dictation_threads_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            items.forEachIndexed { index, value ->
                SegmentedButton(
                    selected = selected == value,
                    onClick = {
                        selected = value
                        prefs.edit { putInt(Settings.PREF_DICTATION_THREADS, value) }
                        ModelDownloadManager.reloadEngine(context)
                    },
                    shape = SegmentedButtonDefaults.itemShape(index, items.size)
                ) {
                    Text("$value", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
