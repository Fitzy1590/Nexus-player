package com.nexus.player.diag

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.widget.Toast
import com.nexus.player.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Posts the sanitised diagnostic package as an issue using the user's own GitHub token (GitHub App device flow:
 * no secret ships in the APK; the app's permissions, not an OAuth scope, limit the token). The token lives in app-private prefs and is never logged.
 */
object GithubUpload {
    private const val REPO = "Fitzy1590/nexus-diagnostics" // private: reports name what was playing
    private const val MAX_BODY = 60_000
    private val http = OkHttpClient()

    val available get() = BuildConfig.GITHUB_CLIENT_ID.isNotEmpty()

    private fun prefs(c: Context) = c.getSharedPreferences("nexus_gh", Context.MODE_PRIVATE)

    @Volatile private var sending = false

    /** [onFail] runs on the UI thread so the report can still be saved on the device. */
    fun upload(activity: Activity, state: String, onFail: () -> Unit) {
        if (sending) { toast(activity, "Already sending…"); return }
        sending = true
        val text = DiagLog.body(activity, state)
        var dialog: AlertDialog? = null
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val token = prefs(activity).getString("token", null)
                val first = token?.let { post(it, text) }
                if (first is String || (first is Int && first != 401)) first else {
                    prefs(activity).edit().remove("token").apply()
                    val t = deviceFlow(activity) { msg -> activity.runOnUiThread {
                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        dialog?.dismiss()
                        dialog = AlertDialog.Builder(activity).setTitle("Send to GitHub").setMessage(msg).show()
                    } }
                    prefs(activity).edit().putString("token", t).apply()
                    post(t, text)
                }
            }.onSuccess { r ->
                if (r is String) toast(activity, "Sent: $r")
                else { toast(activity, "Send failed (HTTP $r)"); activity.runOnUiThread(onFail) }
            }.onFailure { toast(activity, "Send failed: ${it.javaClass.simpleName}"); activity.runOnUiThread(onFail) }
            sending = false
            activity.runOnUiThread { dialog?.dismiss() }
        }
    }

    /** Returns the issue URL on success, else the HTTP status. */
    private fun post(token: String, text: String): Any {
        val body = DiagText.clip(text, MAX_BODY)
        val json = JSONObject().put("title", "Diagnostic log " + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date()))
            .put("body", "```\n$body\n```").toString()
        val req = Request.Builder().url("https://api.github.com/repos/$REPO/issues")
            .header("Authorization", "Bearer $token").header("Accept", "application/vnd.github+json")
            .post(json.toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use { r ->
            return if (r.isSuccessful) JSONObject(r.body!!.string()).getString("html_url") else r.code
        }
    }

    private suspend fun deviceFlow(ctx: Context, show: (String) -> Unit): String {
        val d = form("https://github.com/login/device/code", "client_id" to BuildConfig.GITHUB_CLIENT_ID)
        val device = d.getString("device_code")
        show("On your phone open ${d.getString("verification_uri")} and enter:\n\n${d.getString("user_code")}")
        var interval = d.optInt("interval", 5) * 1000L
        val deadline = System.currentTimeMillis() + d.optInt("expires_in", 900) * 1000L
        while (System.currentTimeMillis() < deadline) {
            delay(interval)
            val r = form("https://github.com/login/oauth/access_token", "client_id" to BuildConfig.GITHUB_CLIENT_ID,
                "device_code" to device, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code")
            r.optString("access_token").takeIf { it.isNotEmpty() }?.let { return it }
            when (r.optString("error")) {
                "authorization_pending" -> Unit
                "slow_down" -> interval += 5000
                else -> error("device flow: ${r.optString("error")}")
            }
        }
        error("device flow expired")
    }

    private fun form(url: String, vararg kv: Pair<String, String>): JSONObject {
        val b = FormBody.Builder().apply { kv.forEach { add(it.first, it.second) } }.build()
        http.newCall(Request.Builder().url(url).header("Accept", "application/json").post(b).build()).execute().use { return JSONObject(it.body!!.string()) }
    }

    private fun toast(a: Activity, m: String) = a.runOnUiThread { Toast.makeText(a, m, Toast.LENGTH_LONG).show() }
}
