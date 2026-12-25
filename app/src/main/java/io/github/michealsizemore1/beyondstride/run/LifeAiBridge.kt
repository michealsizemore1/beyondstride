package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import android.webkit.WebView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 🔑 The Life tab's AI on BeyondStride's own Anthropic key (Dec 25 2026, owner: "Yes, that is OK concerning the key").
 * The bundled Life page (assets/cc) hands each Anthropic request to BeyondStride (BSNative.aiStart, see journalOriginalFetch in
 * daily-planner-storage-qol.js); this sends it to the fixed Anthropic messages address with BeyondStride's key and gives the
 * reply back (window.__bsAiDone). The key never enters the page, its storage, backups or the copy.
 */
object LifeAiBridge {
    fun has(ctx: Context) = AiFood.hasKey(ctx.applicationContext)
    fun start(ctx: Context, web: WebView, id: String, body: String) {
        val app = ctx.applicationContext
        Thread {
            var status = 502; var text: String
            try {
                JSONObject(body)   // only a JSON request body is sent
                val c = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true; connectTimeout = 20_000; readTimeout = 300_000
                    setRequestProperty("x-api-key", AiFood.key(app)); setRequestProperty("anthropic-version", "2023-06-01"); setRequestProperty("content-type", "application/json") }
                c.outputStream.use { it.write(body.toByteArray()) }
                status = c.responseCode
                text = ((if (status in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText()) ?: "{}"
            } catch (e: Exception) { text = JSONObject().put("error", JSONObject().put("message", e.message ?: "The AI could not be reached.")).toString() }
            CcEngine.ui.post { try { web.evaluateJavascript("window.__bsAiDone&&__bsAiDone(${JSONObject.quote(id)},$status,${JSONObject.quote(text)})", null) } catch (e: Exception) { } }
        }.start()
    }
}
