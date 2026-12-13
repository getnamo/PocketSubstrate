package dev.pocketsubstrate

import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.PixelCopy
import android.webkit.WebView
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

/** Private, non-mirroring display. Only the scratch app is attached to this window. */
internal class TestDisplay(private val context: Context) : AutoCloseable {
    private val metrics = context.resources.displayMetrics
    private val handler = Handler(Looper.getMainLooper())
    private val reader = ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, PixelFormat.RGBA_8888, 2)
    private var display: VirtualDisplay? = null
    private var window: Presentation? = null

    fun attach(view: WebView) {
        reader.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, handler)
        val manager = context.getSystemService(DisplayManager::class.java)
        val target = checkNotNull(manager.createVirtualDisplay("Studio preview", reader.width, reader.height,
            metrics.densityDpi, reader.surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION)) { "Cannot create test display" }
        display = target
        val presentation = Presentation(context, target.display)
        window = presentation
        presentation.setContentView(view)
        presentation.show()
    }

    suspend fun screenshot(view: WebView): String {
        val target = checkNotNull(window?.window)
        check(view.isAttachedToWindow && view.width > 0 && view.height > 0) { "Test display is unavailable" }
        val position = IntArray(2)
        view.getLocationInWindow(position)
        val bounds = android.graphics.Rect(position[0], position[1], position[0]+view.width, position[1]+view.height)
        val scale = minOf(1f, 1000f / maxOf(view.width, view.height))
        val bitmap = Bitmap.createBitmap((view.width*scale).toInt(), (view.height*scale).toInt(), Bitmap.Config.ARGB_8888)
        val result = CompletableDeferred<Int>()
        PixelCopy.request(target, bounds, bitmap, { result.complete(it) }, handler)
        check(withTimeoutOrNull(5000) { result.await() } == PixelCopy.SUCCESS) { "Could not capture test window" }
        return withContext(Dispatchers.Default) {
            try {
                val bytes = ByteArrayOutputStream()
                for (quality in listOf(85, 65, 45, 25)) {
                    bytes.reset()
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, bytes))
                    if (bytes.size() <= 52000) return@withContext Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
                }
                error("Test image exceeds upload limit")
            } finally { bitmap.recycle() }
        }
    }

    override fun close() {
        window?.dismiss()
        display?.release()
        reader.setOnImageAvailableListener(null, null)
        reader.close()
    }
}
