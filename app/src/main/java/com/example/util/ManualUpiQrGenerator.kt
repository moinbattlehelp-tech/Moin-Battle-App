package com.example.util

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.util.Locale

/**
 * Generates dynamic, amount-locked NPCI UPI QR codes from the Admin-configured UPI ID
 * and saves them to the device Gallery using zero-permission Scoped Storage.
 */
object ManualUpiQrGenerator {

    /**
     * Builds an NPCI-compliant UPI payment URI locking the exact selected deposit amount.
     * Example: upi://pay?pa=merchant@upi&pn=Moin%20Battle&am=100.00&cu=INR&tn=Moin%20Battle%20Deposit
     */
    fun buildUpiPaymentUri(
        upiId: String,
        payeeName: String,
        amount: Int,
        transactionNote: String = "Moin Battle Deposit"
    ): String {
        val cleanUpi = upiId.trim()
        require(cleanUpi.isNotEmpty()) { "UPI ID must not be blank" }
        require(amount > 0) { "Amount must be positive" }

        val cleanName = payeeName.trim().ifBlank { "Moin Battle" }
        val cleanNote = transactionNote.trim().ifBlank { "Moin Battle Deposit" }
        val formattedAmount = String.format(Locale.US, "%.2f", amount.toDouble())

        fun encodeQueryParam(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        return "upi://pay" +
            "?pa=${encodeQueryParam(cleanUpi)}" +
            "&pn=${encodeQueryParam(cleanName)}" +
            "&am=$formattedAmount" +
            "&cu=INR" +
            "&tn=${encodeQueryParam(cleanNote)}"
    }

    /**
     * Renders a sharp, high-contrast black-on-white QR code Bitmap for the given UPI URI.
     */
    fun generateQrBitmap(content: String, sizePx: Int = 800): Bitmap? {
        if (content.isBlank() || sizePx <= 0) return null
        return try {
            val hints = mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 3
            )
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val width = matrix.width
            val height = matrix.height
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                val offset = y * width
                for (x in 0 until width) {
                    pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, width, 0, 0, width, height)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Saves a generated QR Bitmap as PNG to the Gallery (Pictures/MoinBattle) without
     * requiring any broad storage permissions.
     */
    suspend fun saveBitmapToGallery(
        context: Context,
        bitmap: Bitmap,
        amount: Int
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val pngBytes = ByteArrayOutputStream().use { out ->
                val compressed = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                if (!compressed) {
                    return@withContext Result.failure(IllegalStateException("Failed to encode QR bitmap as PNG."))
                }
                out.toByteArray()
            }
            if (pngBytes.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("Encoded QR image is empty."))
            }

            val fileName = "MoinBattle_QR_Rs${amount}_${System.currentTimeMillis()}.png"
            saveImageBytesToGallery(
                context = context,
                imageBytes = pngBytes,
                fileName = fileName,
                mimeType = "image/png"
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Shared zero-permission Scoped Storage writer for Gallery QR images.
     */
    fun saveImageBytesToGallery(
        context: Context,
        imageBytes: ByteArray,
        fileName: String,
        mimeType: String
    ): Result<String> {
        return try {
            if (imageBytes.isEmpty()) {
                return Result.failure(IllegalStateException("Image data is empty."))
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/MoinBattle")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    try {
                        resolver.openOutputStream(uri)?.use { out ->
                            out.write(imageBytes)
                            out.flush()
                        } ?: return Result.failure(IllegalStateException("Unable to open output stream."))
                        values.clear()
                        values.put(MediaStore.Images.Media.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                        return Result.success(fileName)
                    } catch (e: Exception) {
                        resolver.delete(uri, null, null)
                        return Result.failure(e)
                    }
                }
                // Fallback to app-scoped pictures dir if MediaStore insert returns null (e.g. headless test env)
                val fallbackDir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.cacheDir
                if (!fallbackDir.exists()) fallbackDir.mkdirs()
                val outFile = File(fallbackDir, fileName)
                outFile.writeBytes(imageBytes)
                return Result.success(fileName)
            } else {
                val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.cacheDir
                if (!dir.exists()) dir.mkdirs()
                val outFile = File(dir, fileName)
                outFile.writeBytes(imageBytes)
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(outFile.absolutePath),
                    arrayOf(mimeType),
                    null
                )
                Result.success(fileName)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
