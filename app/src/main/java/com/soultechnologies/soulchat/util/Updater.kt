package com.soultechnologies.soulchat.util

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import com.soultechnologies.soulchat.BuildConfig
import com.soultechnologies.soulchat.R
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Updates come from the project's own GitHub releases, the same way his other apps do it. */
object Updater {

    private const val REPO = "soul-technologies/SoulChat"
    private val main = Handler(Looper.getMainLooper())

    fun check(ctx: Context, onStatus: (String) -> Unit) {
        Thread {
            fun say(s: String) = main.post { onStatus(s) }
            try {
                val conn = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", "SoulChat")
                conn.connectTimeout = 15000
                conn.readTimeout = 15000
                if (conn.responseCode != 200) {
                    say(ctx.getString(R.string.update_failed))
                    return@Thread
                }
                val body = conn.inputStream.bufferedReader().readText()
                val release = JSONObject(body)
                val tag = release.optString("tag_name").removePrefix("v")
                if (!newer(tag, BuildConfig.VERSION_NAME)) {
                    say(ctx.getString(R.string.update_none))
                    return@Thread
                }
                say(ctx.getString(R.string.update_found, tag))

                val assets = release.optJSONArray("assets")
                var url: String? = null
                if (assets != null) for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    val n = a.optString("name")
                    if (!n.endsWith(".apk", true)) continue
                    val isOwner = n.contains("owner", true)
                    if (isOwner == BuildConfig.OWNER) url = a.optString("browser_download_url")
                }
                if (url == null) {
                    say(ctx.getString(R.string.update_failed))
                    return@Thread
                }
                val dir = File(ctx.filesDir, "updates").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val out = File(dir, "SoulChat-$tag.apk")
                val dl = URL(url).openConnection() as HttpURLConnection
                dl.setRequestProperty("User-Agent", "SoulChat")
                dl.connectTimeout = 20000
                dl.readTimeout = 60000
                dl.inputStream.use { input -> out.outputStream().use { o -> input.copyTo(o) } }
                // an update only installs if it is signed by the same key as the app already on the phone
                if (!signedLikeUs(ctx, out)) {
                    out.delete()
                    say(ctx.getString(R.string.update_failed))
                    return@Thread
                }
                main.post {
                    say(ctx.getString(R.string.update_install))
                    install(ctx, out)
                }
            } catch (e: Exception) {
                say(ctx.getString(R.string.update_failed))
            }
        }.start()
    }

    /** Same signing certificate as the installed app, or it is not ours and will not be offered. */
    private fun signedLikeUs(ctx: Context, apk: File): Boolean = try {
        val pm = ctx.packageManager
        val flags = if (android.os.Build.VERSION.SDK_INT >= 28)
            android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
        else @Suppress("DEPRECATION") android.content.pm.PackageManager.GET_SIGNATURES
        val mine = pm.getPackageInfo(ctx.packageName, flags)
        val theirs = pm.getPackageArchiveInfo(apk.absolutePath, flags)
        val a = if (android.os.Build.VERSION.SDK_INT >= 28)
            mine.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        else @Suppress("DEPRECATION") mine.signatures?.firstOrNull()?.toByteArray()
        val b = if (android.os.Build.VERSION.SDK_INT >= 28)
            theirs?.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        else @Suppress("DEPRECATION") theirs?.signatures?.firstOrNull()?.toByteArray()
        a != null && b != null && a.contentEquals(b)
    } catch (e: Exception) {
        false
    }

    private fun newer(tag: String, current: String): Boolean {
        val a = tag.split(".").map { it.toIntOrNull() ?: 0 }
        val b = current.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun install(ctx: Context, apk: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(ctx, "${BuildConfig.APPLICATION_ID}.fileprovider", apk)
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(i)
        }
    }
}
