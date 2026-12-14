package com.example.regroup.car

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.ImageView
import com.example.regroup.core.ConvoySession
import com.example.regroup.core.ConvoyState
import java.io.File

/**
 * Debug builds only: the car screen's map without Android Auto. Draws [CarMap] into an off-screen
 * 800×480 surface (a common car screen size), with the practice convoy, and after a few seconds
 * (for the map tiles) saves it as car-map-800x480.png in the app's external files folder. The
 * template's card and buttons are sketched on top where the car would draw them.
 *
 *   adb shell am start -n com.mekinial.karte/com.example.regroup.car.CarMapPreviewActivity
 *   adb pull /sdcard/Android/data/com.mekinial.karte/files/car-map-800x480.png
 */
class CarMapPreviewActivity : Activity() {
    private val width = 800
    private val height = 480
    private val visible = Rect(300, 0, 704, height) // left of the buttons, right of the info card
    private val main = Handler(Looper.getMainLooper())
    private lateinit var reader: ImageReader
    private lateinit var map: CarMap
    @Volatile private var latest: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = ImageView(this).apply { setBackgroundColor(Color.BLACK) }
        setContentView(view)

        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader.setOnImageAvailableListener({ r ->
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                if (image.format != PixelFormat.RGBA_8888 && image.format != ImageFormat.UNKNOWN) return@setOnImageAvailableListener
                val plane = image.planes[0]
                val rowPixels = plane.rowStride / plane.pixelStride
                val padded = Bitmap.createBitmap(rowPixels, height, Bitmap.Config.ARGB_8888)
                padded.copyPixelsFromBuffer(plane.buffer)
                latest = Bitmap.createBitmap(padded, 0, 0, width, height)
            } finally {
                image.close()
            }
        }, main)

        ConvoySession.start() // the practice convoy
        map = CarMap(this, onFailed = { Log.w(TAG, "Car map failed; the car would show the radar") })
        if (!map.start(reader.surface, width, height, 160)) Log.w(TAG, "Car map didn't start")
        map.visibleArea(visible)
        map.show(ConvoySession.current())
        val ticks = object : Runnable {
            override fun run() {
                map.show(ConvoySession.current())
                main.postDelayed(this, 1000)
            }
        }
        main.post(ticks)
        main.postDelayed({
            main.removeCallbacks(ticks)
            val shot = latest
            if (shot == null) {
                Log.w(TAG, "No frame came from the car map")
                return@postDelayed
            }
            val picture = withTemplate(shot, ConvoySession.current())
            val file = File(getExternalFilesDir(null), "car-map-800x480.png")
            file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            view.setImageBitmap(picture)
            Log.i(TAG, "Saved ${file.absolutePath}")
        }, 12_000)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        map.stop()
        reader.close()
        super.onDestroy()
    }

    /** A sketch of where NavigationTemplate's info card and action strip sit over the map. */
    private fun withTemplate(map: Bitmap, state: ConvoyState): Bitmap {
        val out = map.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val card = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 32, 36, 40) }
        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 22f; isFakeBoldText = true }
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(200, 205, 210); textSize = 17f }
        c.drawRoundRect(RectF(16f, 16f, 284f, 116f), 16f, 16f, card)
        c.drawText(state.statusTitle.take(24), 32f, 52f, title)
        c.drawText(state.statusDetail.take(30), 32f, 84f, body)
        val button = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 32, 36, 40) }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 15f; textAlign = Paint.Align.CENTER }
        listOf("Regroup", "Need fuel", "Pulled over", "Maps").forEachIndexed { i, text ->
            val top = 16f + i * 52f
            c.drawRoundRect(RectF(712f, top, 788f, top + 44f), 22f, 22f, button)
            c.drawText(text, 750f, top + 28f, label)
        }
        return out
    }

    private companion object {
        const val TAG = "CarMapPreview"
    }
}
