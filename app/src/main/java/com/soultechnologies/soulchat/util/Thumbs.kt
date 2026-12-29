package com.soultechnologies.soulchat.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache

/**
 * Decoded photos, downsampled and capped, so a chat full of pictures cannot exhaust a small phone.
 * Decoding happens on a background thread; this only remembers the result.
 */
object Thumbs {

    private val cache = object : LruCache<String, Bitmap>(limitKb()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    private fun limitKb(): Int = (Runtime.getRuntime().maxMemory() / 1024L / 8L).toInt().coerceAtLeast(8 * 1024)

    fun bitmap(mid: String, bytes: ByteArray?, target: Int = 720): Bitmap? {
        if (bytes == null || bytes.isEmpty()) return null
        cache.get(mid)?.let { return it }
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var scale = 1
            while (bounds.outWidth / scale > target || bounds.outHeight / scale > target) scale *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = scale }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
            cache.put(mid, bmp)
            bmp
        } catch (e: OutOfMemoryError) {
            cache.evictAll()
            null
        } catch (e: Exception) {
            null
        }
    }
}
