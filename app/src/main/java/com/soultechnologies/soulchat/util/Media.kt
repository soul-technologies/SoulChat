package com.soultechnologies.soulchat.util

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/** Voice notes: record to an m4a in the cache, play back from a decrypted copy. */
class VoiceRecorder(private val ctx: Context) {

    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

    fun start(): Boolean {
        return try {
            val f = File(ctx.cacheDir, "rec-${System.currentTimeMillis()}.m4a")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(44100)
            r.setAudioEncodingBitRate(64000)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            file = f
            startedAt = System.currentTimeMillis()
            true
        } catch (e: Exception) {
            runCatching { recorder?.release() }
            recorder = null
            false
        }
    }

    fun stop(): Pair<File, Int>? {
        val r = recorder ?: return null
        val f = file ?: return null
        val secs = ((System.currentTimeMillis() - startedAt) / 1000).toInt().coerceAtLeast(1)
        return try {
            r.stop()
            r.release()
            recorder = null
            if (f.exists() && f.length() > 0) Pair(f, secs) else null
        } catch (e: Exception) {
            runCatching { r.release() }
            recorder = null
            null
        }
    }

    fun cancel() {
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        file?.delete()
        file = null
    }
}

object Player {
    private var mp: MediaPlayer? = null

    fun play(bytes: ByteArray, ctx: Context, onDone: () -> Unit = {}): Boolean {
        return try {
            stop()
            val f = File(ctx.cacheDir, "play-${System.currentTimeMillis()}.m4a")
            f.writeBytes(bytes)
            val p = MediaPlayer()
            p.setDataSource(f.absolutePath)
            p.setOnCompletionListener {
                stop()
                f.delete()
                onDone()
            }
            p.prepare()
            p.start()
            mp = p
            true
        } catch (e: Exception) {
            false
        }
    }

    fun stop() {
        runCatching { mp?.stop() }
        runCatching { mp?.release() }
        mp = null
    }
}
