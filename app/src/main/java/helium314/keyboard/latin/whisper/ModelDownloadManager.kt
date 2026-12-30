// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.whisper

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private const val TAG = "ModelDownloadManager"

/**
 * The chosen local model and its download state, shared by every screen that shows it (settings
 * home card, dictation screen, welcome wizard) so a download started in one is visible in the others.
 */
object ModelDownloadManager {

    sealed interface State {
        data object Missing : State
        data class Downloading(val progress: Float) : State
        data class Failed(@StringRes val message: Int) : State
        data object Installed : State
    }

    var state: State by mutableStateOf(State.Missing)
        private set

    /** The model [state] is about. */
    var selected: LocalModel by mutableStateOf(LocalModel.ULTRA)
        private set

    val sizeMB: Int get() = (selected.totalBytes / 1_000_000).toInt()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun refresh(context: Context) {
        if (state is State.Downloading) return
        val manager = SherpaModelManager(context.applicationContext)
        selected = manager.model
        state = if (manager.isInstalled()) State.Installed else State.Missing
    }

    /** Models already downloaded stay on the device until deleted. Ignored during a download. */
    fun select(context: Context, model: LocalModel) {
        if (state is State.Downloading || model == selected) return
        context.prefs().edit { putString(Settings.PREF_DICTATION_MODEL, model.name.lowercase()) }
        refresh(context)
        reloadEngine(context)
    }

    fun download(context: Context) {
        if (state is State.Downloading) return
        val manager = SherpaModelManager(context.applicationContext, selected)
        state = State.Downloading(0f)
        scope.launch {
            state = try {
                manager.downloadModel { progress -> state = State.Downloading(progress) }
                State.Installed
            } catch (e: IOException) {
                Log.e(TAG, "Model download failed", e)
                State.Failed(if (e is ChecksumException) R.string.dictation_model_checksum_failed else R.string.whisper_download_failed)
            }
            ModelKeepAliveService.sync(context.applicationContext)
        }
    }

    fun delete(context: Context) {
        SherpaModelManager(context.applicationContext, selected).deleteModel()
        state = State.Missing
        reloadEngine(context)
    }

    /** Drops the loaded model after a settings change, the keyboard loads the new one when it opens. */
    fun reloadEngine(context: Context) {
        val app = context.applicationContext
        scope.launch {
            withContext(Dispatchers.IO) { ParakeetHolder.release() }
            ModelKeepAliveService.sync(app)
        }
    }
}
