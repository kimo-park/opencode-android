package ai.opencode.android.tools

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.roundToInt

/** Bounded image resize, without overwriting the original or other exports. */
internal object ImageTools {
    data class Result(val output: File, val width: Int, val height: Int, val inputWidth: Int, val inputHeight: Int)
    private val busy = AtomicBoolean(false)
    fun resize(root: File, requested: String, maxWidth: Int, maxHeight: Int, active: () -> Boolean): Result {
        check(busy.compareAndSet(false, true)) { "Another image is being processed" }
        try { return resizeOnce(root, requested, maxWidth, maxHeight, active) } finally { busy.set(false) }
    }
    private fun resizeOnce(root: File, requested: String, maxWidth: Int, maxHeight: Int, active: () -> Boolean): Result {
        require(maxWidth in 1..2048 && maxHeight in 1..2048) { "Dimensions must be 1 to 2048 pixels" }
        val input = WorkspaceFiles.input(root, requested)
        require(input.length() <= 32L * 1024 * 1024) { "Image exceeds 32 MiB" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        Files.newInputStream(input.toPath(), LinkOption.NOFOLLOW_LINKS).use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth.toLong() * bounds.outHeight <= 80_000_000L) { "Unsupported or excessively large image" }
        require(bounds.outMimeType in setOf("image/jpeg", "image/png", "image/webp")) { "Only JPEG, PNG and WebP are supported" }
        var sample = 1
        while ((bounds.outWidth / sample).toLong() * (bounds.outHeight / sample) > 4_000_000L) sample *= 2
        check(active()) { "Cancelled" }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = Files.newInputStream(input.toPath(), LinkOption.NOFOLLOW_LINKS).use { BitmapFactory.decodeStream(it, null, options) }
            ?: error("Could not decode image")
        var scaled: Bitmap? = null
        var temp: java.nio.file.Path? = null
        try {
            val exports = WorkspaceFiles.exports(root)
            val factor = minOf(1.0, maxWidth.toDouble() / bitmap.width, maxHeight.toDouble() / bitmap.height)
            val w = max(1, (bitmap.width * factor).roundToInt()); val h = max(1, (bitmap.height * factor).roundToInt())
            scaled = if (bitmap.width == w && bitmap.height == h) bitmap else Bitmap.createScaledBitmap(bitmap, w, h, true)
            temp = Files.createTempFile(exports, ".image-", ".tmp")
            Files.newOutputStream(temp).use { out -> check(scaled.compress(Bitmap.CompressFormat.PNG, 100, out)) { "Could not encode PNG" } }
            require(Files.size(temp) <= 64L * 1024 * 1024) { "PNG exceeds output limit" }
            check(active()) { "Cancelled" }
            val result = exports.resolve("image-${UUID.randomUUID()}.png")
            Files.move(temp, result)
            return Result(result.toFile(), w, h, bounds.outWidth, bounds.outHeight)
        } finally {
            if (temp != null) Files.deleteIfExists(temp)
            if (scaled != null && scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
        }
    }
}
