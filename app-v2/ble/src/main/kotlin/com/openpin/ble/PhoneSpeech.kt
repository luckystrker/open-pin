package com.openpin.ble

import android.content.Context
import com.openpin.speech.LocalSpeech
import com.openpin.speech.ModelFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class PhoneSpeechState(
    val selected: Boolean = false,
    val installed: Boolean = false,
    val progress: Int? = null,
    val failed: Boolean = false,
)

/** Model downloads never share authentication, cookies or headers with the AI provider. */
internal class PhoneSpeech(context: Context, private val scope: CoroutineScope, preferPhone: Boolean) {
    private val prefs = context.getSharedPreferences("speech", Context.MODE_PRIVATE)
    private val files = ModelFiles(context.noBackupFilesDir.resolve("gigaam-v4-rnnt-b383b237"))
    fun modelBytes() = files.bytesOnDisk()
    val engine = LocalSpeech(files, scope)
    // Migrate once. Adding a chat API key later must never enable audio uploads.
    private val usePhone = if (prefs.contains("phone")) prefs.getBoolean("phone", true)
        else preferPhone.also { prefs.edit().putBoolean("phone", it).apply() }
    private val status = MutableStateFlow(
        PhoneSpeechState(selected = usePhone, installed = files.present())
    )
    val state = status.asStateFlow()
    val selected get() = state.value.selected
    private var download: Job? = null

    fun select(enabled: Boolean) {
        check(state.value.progress == null)
        check(prefs.edit().putBoolean("phone", enabled).commit())
        status.update { it.copy(selected = enabled) }
        if (!enabled) engine.unload()
    }

    fun install() {
        check(selected && state.value.progress == null)
        engine.unload()
        status.update { it.copy(progress = 0, installed = false, failed = false) }
        download = scope.launch {
            try {
                val client = OkHttpClient.Builder()
                    .followSslRedirects(false)
                    .readTimeout(45, TimeUnit.SECONDS)
                    .build()
                files.install({ percent ->
                    if (percent != state.value.progress) status.update { it.copy(progress = percent) }
                }) { url ->
                    val response = client.newCall(Request.Builder().url(url).build()).execute()
                    val body = response.body
                    if (!response.isSuccessful || body == null) {
                        response.close()
                        error("Model download failed")
                    }
                    body.byteStream()
                }
                status.update { it.copy(installed = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.update { it.copy(failed = true) }
            } finally {
                status.update { it.copy(progress = null) }
            }
        }
    }

    fun cancel() = download?.cancel()

    fun remove() {
        check(state.value.progress == null)
        engine.unload()
        files.remove()
        // Deleting files never authorises cloud uploads.
        status.update { it.copy(installed = false, failed = false) }
    }
}
