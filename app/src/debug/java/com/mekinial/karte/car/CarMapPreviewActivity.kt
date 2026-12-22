package com.mekinial.karte.car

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
import androidx.car.app.SurfaceContainer
import com.mekinial.karte.core.CarIdle
import com.mekinial.karte.core.ConvoySession
import com.mekinial.karte.core.MeetStore
import com.mekinial.karte.core.ConvoyState
import java.io.File

/**
 * Debug builds only: the car screen without Android Auto. Hands an off-screen 800×480 surface (a
 * common car screen size) to [CarMapSurface], exactly as the car would, with the practice convoy,
 * and after a few seconds (for the map tiles) saves it as a PNG in the app's external files folder.
 * The template's card and buttons are sketched on top where the car would draw them.
 *
 *   adb shell am start -n com.mekinial.karte/com.mekinial.karte.car.CarMapPreviewActivity [--ez day true] [--ez radar true] [--ei zoom 1]
 *   adb pull /sdcard/Android/data/com.mekinial.karte/files/car-map-800x480.png   (-day / -radar / -zoom1 added to the name)
 *
 * day: the day map, as when the car asks for light mode. radar: the fallback the car shows if the map can't start.
 * zoom: presses the zoom-in (or, negative, zoom-out) button that many times after 6 seconds.
 * idle: no convoy started, so the car shows your next meet, or nothing but the map (see CarIdle).
 * flips: changes between day and night that many times first, as when the headlights go on and off.
 * lost: the second car has had no signal for 3 minutes (drawn faded, "seen 3 min ago").
 */
class CarMapPreviewActivity : Activity() {
    private val width = 800
    private val height = 480
    private val visible = Rect(300, 0, 704, height) // left of the buttons, right of the info card
    private val main = Handler(Looper.getMainLooper())
    private lateinit var reader: ImageReader
    private lateinit var car: CarMapSurface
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
        val day = intent.getBooleanExtra("day", false)
        val radar = intent.getBooleanExtra("radar", false)
        val zoom = intent.getIntExtra("zoom", 0)
        val lost = intent.getBooleanExtra("lost", false)
        val idle = intent.getBooleanExtra("idle", false)
        if (idle) MeetStore.load(System.currentTimeMillis())
        val name = "car-map-800x480" + (if (idle) "-idle" else "") + (if (day) "-day" else "") + (if (radar) "-radar" else "") + (if (zoom != 0) "-zoom$zoom" else "") + (if (lost) "-lost" else "") + ".png"
        fun current(): ConvoyState {
            val s = ConvoySession.current()
            if (idle) return CarIdle.current()
            val quiet = s.carsInOrder.getOrNull(1)?.id ?: return s
            return if (lost) s.copy(signalLostIds = s.signalLostIds + quiet, lastSeenMinutes = mapOf(quiet to 3)) else s
        }
        car = CarMapSurface(this, mapAllowed = !radar, dark = !day)
        car.show(current())
        car.onSurfaceAvailable(SurfaceContainer(reader.surface, width, height, 160))
        car.onVisibleAreaChanged(visible)
        Log.i(TAG, if (car.showsMap) "Drawing the map" else "Drawing the radar")
        val ticks = object : Runnable {
            override fun run() {
                car.show(current())
                main.postDelayed(this, 1000)
            }
        }
        main.post(ticks)
        val flips = intent.getIntExtra("flips", 0)
        for (i in 1..flips) main.postDelayed({ car.setDark(if (i % 2 == 1) day else !day) }, 3_000L * i)
        if (zoom != 0) main.postDelayed({ repeat(kotlin.math.abs(zoom)) { if (zoom > 0) car.zoomIn() else car.zoomOut() } }, 6_000)
        main.postDelayed({
            main.removeCallbacks(ticks)
            val shot = latest
            if (shot == null) {
                Log.w(TAG, "No frame came from the car map")
                return@postDelayed
            }
            val picture = withTemplate(shot, current())
            val file = File(getExternalFilesDir(null), name)
            file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            view.setImageBitmap(picture)
            Log.i(TAG, "Saved ${file.absolutePath}")
        }, 12_000 + 3_000L * flips)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        car.release()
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
        listOf("Need fuel", "Pulled over", "Maps").forEachIndexed { i, text ->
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
