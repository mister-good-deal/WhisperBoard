// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.whisper

import androidx.annotation.StringRes
import helium314.keyboard.latin.R
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

class ModelFile(val name: String, val size: Long, val sha256: String)

class ChecksumException(name: String) : IOException("$name does not match its pinned SHA-256")

/**
 * The speech models offered in the settings, all sherpa-onnx exports of the same transducer type.
 *
 * A fixed list on purpose: the engine only runs models exported for it, and each file is pinned to
 * a Hugging Face commit and a SHA-256, so a changed or tampered repository is refused.
 */
enum class LocalModel(
    val title: String,
    @StringRes val summary: Int,
    private val repo: String,
    val revision: String,
    val files: List<ModelFile>,
) {
    ULTRA(
        "Parakeet Ultra", R.string.dictation_model_ultra_summary,
        "sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra-int8", "4b0343cafa24552cee726dedd0c36d7aaf97d87d",
        listOf(
            ModelFile("encoder.int8.onnx", 653312951, "11c856ea0e80397aeff33bdb14ff80e7adf67d331da1797626a9c57b16aa1250"),
            ModelFile("decoder.int8.onnx", 11845274, "1fab98fe6c12aded87d2da66272cc9e148d0a0044ce3850a12fe56302ec4a922"),
            ModelFile("joiner.int8.onnx", 6355277, "8a71aaccfdba3d451775507a889afd2257d2e754463fd81095a8c8f290f924c2"),
            ModelFile("tokens.txt", 93939, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
        ),
    ),
    V3(
        "Parakeet v3", R.string.dictation_model_v3_summary,
        "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8", "1b9656b62082e659d631466eedad15e7fa75b2e0",
        listOf(
            ModelFile("encoder.int8.onnx", 653312901, "75746d7d8c3c386eb12e4a853f97bc821c577f2635aba078777ed3466c5dfd2f"),
            ModelFile("decoder.int8.onnx", 11845274, "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5"),
            ModelFile("joiner.int8.onnx", 6355277, "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98"),
            ModelFile("tokens.txt", 93939, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
        ),
    ),
    V2_ENGLISH(
        "Parakeet v2", R.string.dictation_model_v2_summary,
        "sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8", "c71fb9dd741f3f98f5149db796c59affd29341f3",
        listOf(
            ModelFile("encoder.int8.onnx", 652282309, "928beda4b0aeebed5f577a60d7047a798228073fc3d32782ed3e7526f5760353"),
            ModelFile("decoder.int8.onnx", 7257753, "4d097bae3bac5c96018d5293ba39f1b657296102b142affda40378f38b020f41"),
            ModelFile("joiner.int8.onnx", 1739080, "77a29f3e5ac7d37074e0af465391b80f314015d5b97f0f90c6c7767f1d56f428"),
            ModelFile("tokens.txt", 9384, "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d"),
        ),
    ),
    REDUX_INT4(
        "Parakeet Redux int4", R.string.dictation_model_redux_summary,
        "sherpa-onnx-nemo-parakeet-tdt-0.6b-redux-int4", "1c67bb26a4625f3167c2e6fc16394cba227151a3",
        listOf(
            ModelFile("encoder.int4.onnx", 41929245, "cb828d8fafdaa1cc6d1778bc3f2749bd537a84c4203f461abe703f5cc246f0ee"),
            ModelFile("encoder.int4.weights", 328192000, "5fbbdc7f17fc2ef4895210425a656472b9015afd66183a3dab6822219def1a91"),
            ModelFile("decoder.int8.onnx", 11845274, "208eb17e9580245ee596a467045e5bd013e4a4225df30f53b801743406223453"),
            ModelFile("joiner.int8.onnx", 6355277, "b37a7e10c1747684caba81f4209068a9dc8427f80ba4a180b9d9b05d045d2e40"),
            ModelFile("tokens.txt", 93939, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
        ),
    );

    val totalBytes: Long = files.sumOf { it.size }
    val dirName: String get() = "model-" + name.lowercase()

    fun url(file: ModelFile) = "https://huggingface.co/csukuangfj/$repo/resolve/$revision/${file.name}"

    /** The onnx graph for "encoder", "decoder" or "joiner". */
    fun graph(role: String): String = files.first { it.name.startsWith(role) && it.name.endsWith(".onnx") }.name

    companion object {
        fun fromPref(value: String?): LocalModel = entries.find { it.name.equals(value, ignoreCase = true) } ?: ULTRA
    }
}

/** Copies a download and throws [ChecksumException] unless it is exactly the pinned file. */
internal fun copyVerified(input: InputStream, output: OutputStream, file: ModelFile, onBytes: (Long) -> Unit) {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var done = 0L
    while (true) {
        val n = input.read(buffer)
        if (n == -1) break
        done += n
        if (done > file.size) throw ChecksumException(file.name) // never fill the storage with something else
        output.write(buffer, 0, n)
        digest.update(buffer, 0, n)
        onBytes(done)
    }
    // a short read is a lost connection, not a tampered file
    if (done < file.size) throw IOException("${file.name} is incomplete ($done of ${file.size} bytes)")
    if (digest.digest().joinToString("") { "%02x".format(it) } != file.sha256) throw ChecksumException(file.name)
}
