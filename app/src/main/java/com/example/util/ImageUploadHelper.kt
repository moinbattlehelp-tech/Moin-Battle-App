package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import java.io.ByteArrayOutputStream

object ImageUploadHelper {
    /**
     * Reads an image Uri, scales down if dimensions exceed [maxDimension],
     * and compresses to JPEG byte array at [quality] percent.
     */
    fun compressImageUri(
        context: Context,
        uri: Uri,
        maxDimension: Int = 960,
        quality: Int = 72
    ): ByteArray? {
        return try {
            val inputStream = context.contentResolver.openInputStream(uri) ?: return null
            val rawBytes = inputStream.use { it.readBytes() }
            compressImageBytes(
                rawBytes = rawBytes,
                maxDimension = maxDimension,
                initialQuality = quality,
                maxBytes = 220_000
            )
        } catch (e: Exception) {
            Log.e("ImageUploadHelper", "Failed to compress image uri: $uri", e)
            null
        }
    }

    /**
     * Decodes raw image bytes, scales down proportionally if larger than [maxDimension],
     * and adaptively compresses to JPEG under [maxBytes] so uploads are fast and Base64
     * Data URL fallbacks always stay safely under Firestore's 1 MiB document size limit.
     *
     * Returns null if [rawBytes] cannot be decoded as a Bitmap.
     */
    fun compressImageBytes(
        rawBytes: ByteArray,
        maxDimension: Int = 1080,
        initialQuality: Int = 78,
        maxBytes: Int = 180_000
    ): ByteArray? {
        if (rawBytes.isEmpty()) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            val origW = bounds.outWidth
            val origH = bounds.outHeight
            if (origW <= 0 || origH <= 0) return null

            var sampleSize = 1
            while ((origW / sampleSize) > maxDimension * 2 || (origH / sampleSize) > maxDimension * 2) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decodedBitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                ?: return null

            var workingBitmap = scaleDownIfNeeded(decodedBitmap, maxDimension)
            var currentMaxDim = maxDimension
            var outputBytes = ByteArray(0)

            // Adaptively lower JPEG quality and dimensions if needed to fit within maxBytes
            for (scaleAttempt in 0..2) {
                var currentQuality = initialQuality
                do {
                    val outputStream = ByteArrayOutputStream()
                    workingBitmap.compress(Bitmap.CompressFormat.JPEG, currentQuality, outputStream)
                    outputBytes = outputStream.toByteArray()
                    currentQuality -= 14
                } while (outputBytes.size > maxBytes && currentQuality >= 28)

                if (outputBytes.size <= maxBytes) break

                currentMaxDim = (currentMaxDim * 0.72f).toInt().coerceAtLeast(480)
                workingBitmap = scaleDownIfNeeded(workingBitmap, currentMaxDim)
            }

            outputBytes.takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            Log.e("ImageUploadHelper", "Failed to compress image bytes: ${e.message}")
            null
        }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= maxDimension && height <= maxDimension) return bitmap
        val ratio = width.toFloat() / height.toFloat()
        val (newWidth, newHeight) = if (ratio > 1f) {
            maxDimension to (maxDimension / ratio).toInt().coerceAtLeast(1)
        } else {
            (maxDimension * ratio).toInt().coerceAtLeast(1) to maxDimension
        }
        return Bitmap.createScaledBitmap(bitmap, newWidth, newHeight, true)
    }
}
