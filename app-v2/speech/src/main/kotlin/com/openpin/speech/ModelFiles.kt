package com.openpin.speech

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One immutable export. Never execute remote model code or unpack an archive. */
class ModelFiles(private val directory: File) {
    internal data class Asset(val name: String, val size: Long, val sha: String)

    private val files = listOf(
        Asset("tokens.e2e.txt", 9982, "4af4f59269ff664ea6a55838b12fa0cb5e07bd5e019202b4d38b3fbc9275e923"),
        Asset("v4_rnnt_640ms_e2e_decoder.onnx", 4599971, "9d670e5d65660991c9b4bc634ebbbb1833b7ae2e591bcdf02b64087742fc9012"),
        Asset("v4_rnnt_640ms_e2e_joint.onnx", 2712939, "2562c6928dddd340910e8fec75094417d7cbadea7dcea7d4df99892397a19cff"),
        Asset("v4_rnnt_640ms_stream_frontend.onnx", 3228803, "ace0f495c4f57cf8c09e1c961e7b811693b26066627bd7e2dddb46548fe2a570"),
        Asset("v4_rnnt_640ms_stream_step.int8.onnx", 241144602, "c0eb2185b884ceaef5f0ab79d01f6032591577f1aabbf04b85e7e157436ed69c"),
    )
    private val base = "https://huggingface.co/ai-babai/gigaam-v4-onnx/resolve/" +
        "b383b237364db47ff2e0682cde51be5396c97b7b/rnnt-streaming-640ms/"
    private val total = files.sumOf { it.size }

    fun bytesOnDisk(): Long = directory.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    fun present() = files.all { directory.resolve(it.name).length() == it.size }

    private fun MessageDigest.hex() = digest().joinToString("") { "%02x".format(it) }

    internal fun verifiedDirectory(): File {
        for (file in files) {
            val path = directory.resolve(file.name)
            check(path.length() == file.size)
            val hash = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(65536)
            path.inputStream().use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    hash.update(buffer, 0, n)
                }
            }
            check(hash.hex() == file.sha) { "Invalid model checksum" }
        }
        return directory
    }

    /** Caller serializes installation with model use. Publish only verified files.
     * An interrupted download can be retried without trusting a partial file. */
    suspend fun install(progress: (Int) -> Unit, open: (String) -> InputStream) {
        check(directory.isDirectory || directory.mkdirs())
        val temp = directory.resolve("download.tmp")
        var received = 0L
        try {
            for (file in files) {
                val hash = MessageDigest.getInstance("SHA-256")
                var bytes = 0L
                currentCoroutineContext().ensureActive()
                open(base + file.name).use { input ->
                    temp.outputStream().use { output ->
                        val buffer = ByteArray(65536)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            bytes += n
                            check(bytes <= file.size) { "Model download exceeds expected length" }
                            hash.update(buffer, 0, n)
                            output.write(buffer, 0, n)
                            received += n
                            progress((received * 100 / total).toInt())
                        }
                    }
                }
                check(bytes == file.size && hash.hex() == file.sha) { "Invalid model download" }
                check(temp.renameTo(directory.resolve(file.name)))
            }
        } finally {
            temp.delete()
        }
    }

    fun remove() {
        for (name in files.map { it.name } + "download.tmp") {
            val path = directory.resolve(name)
            check(!path.exists() || path.delete())
        }
    }
}
