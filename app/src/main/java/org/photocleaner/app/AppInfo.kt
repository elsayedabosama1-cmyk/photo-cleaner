package org.photocleaner.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * The installed version, read from the package manager. The number is written once, in the build
 * file, and never copied into code.
 */
object AppInfo {
    fun versionName(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    } catch (e: Exception) { "?" }

    fun versionCode(ctx: Context): Int = try {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else legacyCode(info)
    } catch (e: Exception) { 0 }

    @Suppress("DEPRECATION")
    private fun legacyCode(info: android.content.pm.PackageInfo): Int = info.versionCode

    fun androidVersion(): String = "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})"
}

/**
 * The update check: one GET for a public JSON file, compared with the installed versionCode.
 *
 * Nothing about the user is sent — no identifiers, no token, no query string — and the app never
 * downloads or installs anything itself. A failed check is reported as a failure, never as "you are
 * on the latest version".
 */
object UpdateCheck {
    /**
     * The published manifest: one public JSON file listing the newest version of each app.
     * The old address (elsayedabosama1-cmyk.github.io/policies) answered 404, so every check in
     * 1.4 reported "could not check". This is the account that actually serves the file.
     */
    const val MANIFEST_URL = "https://elsayed-app-support.github.io/policies/latest.json"

    private const val PREFS = "update"
    private const val K_LAST = "last_check_ms"
    private const val K_AUTO = "auto_on_open"
    private val main = Handler(Looper.getMainLooper())

    fun lastCheckMs(ctx: Context): Long =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(K_LAST, 0L)

    fun autoOnOpen(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(K_AUTO, true)

    fun setAutoOnOpen(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(K_AUTO, on).apply()
    }

    fun check(ctx: Context, onResult: (UpdateLogic.Result) -> Unit) {
        val app = ctx.applicationContext
        if (MANIFEST_URL.isBlank()) {
            onResult(UpdateLogic.Result.Failed("manifest not set"))
            return
        }
        Thread {
            val result = try { fetch(app) } catch (e: Exception) {
                UpdateLogic.Result.Failed(e.message?.take(80) ?: "network")
            }
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(K_LAST, System.currentTimeMillis()).apply()
            main.post { onResult(result) }
        }.apply { name = "update-check"; isDaemon = true }.start()
    }

    private fun fetch(app: Context): UpdateLogic.Result {
        val c = (URL(MANIFEST_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            if (c.responseCode != 200) return UpdateLogic.Result.Failed("HTTP ${c.responseCode}")
            val body = c.inputStream.use { read(it, UpdateLogic.MAX_BYTES + 1) }
            return UpdateManifest.parse(body, AppInfo.versionCode(app))
        } finally {
            c.disconnect()
        }
    }

    private fun read(input: InputStream, limit: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
            if (out.size() > limit) break
        }
        return out.toString("UTF-8")
    }
}
