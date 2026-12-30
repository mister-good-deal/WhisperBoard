package helium314.keyboard.latin.whisper

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val TAG = "SherpaModelManager"
private const val MAX_REDIRECTS = 5

/**
 * Telecharge et gere les fichiers d'un [LocalModel] dans externalFilesDir.
 *
 * Multi-file atomique : chaque fichier est ecrit en .tmp, verifie (taille et SHA-256), puis
 * renomme. Un fichier present sous son nom final est donc complet et verifie.
 */
class SherpaModelManager(private val context: Context, val model: LocalModel = DictationPrefs(context).model) {

    val modelDir: File get() = File(context.getExternalFilesDir(null), model.dirName)

    fun isInstalled(): Boolean = modelDir.let { dir -> model.files.all { File(dir, it.name).length() == it.size } }

    fun deleteModel(): Boolean = modelDir.deleteRecursively()

    /** Throws [ChecksumException] when a file is not the pinned one, another [IOException] on network errors. */
    suspend fun downloadModel(onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val dir = modelDir.apply { mkdirs() }
        var done = 0L
        onProgress(0f)
        for (file in model.files) {
            val target = File(dir, file.name)
            if (target.length() != file.size) {
                val temp = File(dir, "${file.name}.tmp")
                try {
                    Log.d(TAG, "Downloading ${file.name} (${file.size / 1_000_000} MB)")
                    download(file, temp) { onProgress((done + it).toFloat() / model.totalBytes) }
                    target.delete()
                    if (!temp.renameTo(target)) throw IOException("Rename failed: ${temp.name}")
                } finally {
                    temp.delete()
                }
            }
            done += file.size
        }
        Log.d(TAG, "${model.title} installed in ${dir.absolutePath}")
    }

    private fun download(file: ModelFile, target: File, onBytes: (Long) -> Unit) {
        val connection = openConnectionFollowRedirects(model.url(file))
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK)
                throw IOException("HTTP ${connection.responseCode} for ${file.name}")
            connection.inputStream.use { input ->
                target.outputStream().use { output -> copyVerified(input, output, file, onBytes) }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnectionFollowRedirects(urlString: String): HttpURLConnection {
        var currentUrl = URL(urlString)
        repeat(MAX_REDIRECTS) {
            val connection = currentUrl.openConnection() as HttpURLConnection
            connection.connectTimeout = 30_000
            connection.readTimeout = 60_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "WhisperBoard/1.0")
            connection.connect()
            val code = connection.responseCode
            if (code !in 300..399) return connection
            val location = connection.getHeaderField("Location")
                ?: throw IOException("Redirect without Location header")
            connection.disconnect()
            currentUrl = URL(currentUrl, location)
        }
        throw IOException("Too many redirects ($MAX_REDIRECTS)")
    }
}
