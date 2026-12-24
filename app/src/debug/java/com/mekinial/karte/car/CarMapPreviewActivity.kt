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
import com.mekinial.karte.R
import com.mekinial.karte.core.CarCall
import com.mekinial.karte.core.CarIdle
import com.mekinial.karte.core.ConvoyTone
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
 * convoy: the map shows the whole convoy, not the road ahead of you.
 * directions: the car's turn card and arrival bar, as with Karte's directions on.
 * split: the two cars behind yours are 2 km back.
 * report: only the Report button's grid (-report added to the name).
 * width, height, dpi (--ei): another car screen's size, without the sketched card and buttons.
 * right: with width, a right-hand-drive car, where the card is on the right and the buttons on the left.
 * seconds: how long to wait before the picture is saved (12 if left out).
 * lost: the second car has had no signal for 3 minutes (drawn faded, "seen 3 min ago").
 */
class CarMapPreviewActivity : Activity() {
    private var width = 800
    private var height = 480
    private var dpi = 160
    private val main = Handler(Looper.getMainLooper())
    private lateinit var reader: ImageReader
    private lateinit var car: CarMapSurface
    @Volatile private var latest: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        width = intent.getIntExtra("width", width)
        height = intent.getIntExtra("height", height)
        dpi = intent.getIntExtra("dpi", dpi)
        val otherSize = intent.hasExtra("width")
        // Left of the buttons, right of the info card; on a narrow screen the card is above the map.
        val dp = dpi / 160f
        val visible = if (width / dp < 600) Rect(0, (130 * dp).toInt(), width, height)
        else if (intent.getBooleanExtra("right", false)) Rect((96 * dp).toInt(), 0, width - (300 * dp).toInt(), height)
        else Rect((300 * dp).toInt(), 0, width - (96 * dp).toInt(), height)
        val seconds = intent.getIntExtra("seconds", 12)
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
        val whole = intent.getBooleanExtra("convoy", false)
        val split = intent.getBooleanExtra("split", false)
        val directions = intent.getBooleanExtra("directions", false)
        if (intent.getBooleanExtra("report", false)) {
            val picture = reportGrid()
            File(getExternalFilesDir(null), "car-map-800x480-report.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            view.setImageBitmap(picture)
            car = CarMapSurface(this)
            return
        }
        if (idle) MeetStore.load(System.currentTimeMillis())
        val name = "car-map-${width}x${height}" + (if (idle) "-idle" else "") + (if (day) "-day" else "") + (if (radar) "-radar" else "") + (if (zoom != 0) "-zoom$zoom" else "") + (if (lost) "-lost" else "") + (if (whole) "-convoy" else "") + (if (directions) "-directions" else "") + (if (split) "-split" else "") + (if (seconds != 12) "-${seconds}s" else "") + (if (intent.getBooleanExtra("right", false)) "-right" else "") + ".png"
        fun current(): ConvoyState {
            // You're in the middle; with split, the two cars behind you are 2 km back.
            val practice = ConvoySession.current().let { it.copy(myCarId = it.carsInOrder.getOrNull(2)?.id) }
            val s = if (!split) practice else {
                val back = practice.carsInOrder.drop(3).map { it.id }
                practice.copy(cars = practice.cars.map { if (it.id in back) it.copy(metersAlongRoute = (it.metersAlongRoute - 2000).coerceAtLeast(0.0)) else it })
            }
            if (idle) return CarIdle.current()
            val quiet = s.carsInOrder.getOrNull(1)?.id ?: return s
            return if (lost) s.copy(signalLostIds = s.signalLostIds + quiet, lastSeenMinutes = mapOf(quiet to 3)) else s
        }
        car = CarMapSurface(this, mapAllowed = !radar, dark = !day)
        car.follow(!whole)
        car.show(current())
        car.onSurfaceAvailable(SurfaceContainer(reader.surface, width, height, dpi))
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
            val picture = if (otherSize) outlined(shot, visible) else withTemplate(shot, current(), directions)
            val file = File(getExternalFilesDir(null), name)
            file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            view.setImageBitmap(picture)
            Log.i(TAG, "Saved ${file.absolutePath}")
        }, seconds * 1000L + 3_000L * flips)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        car.release()
        reader.close()
        super.onDestroy()
    }

    private val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 32, 36, 40) }

    private fun text(size: Float, bold: Boolean = false, grey: Boolean = false, align: Paint.Align = Paint.Align.LEFT) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (grey) Color.rgb(200, 205, 210) else Color.WHITE
        textSize = size
        isFakeBoldText = bold
        textAlign = align
    }

    /** At other sizes only the map, with a line round the part the car's card and buttons leave uncovered. */
    private fun outlined(map: Bitmap, visible: Rect): Bitmap = map.copy(Bitmap.Config.ARGB_8888, true).also {
        Canvas(it).drawRect(visible, Paint().apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.YELLOW })
    }

    /** A sketch of where the car draws NavigationTemplate's card, arrival bar and buttons over the map; the car's own look differs. */
    private fun withTemplate(map: Bitmap, state: ConvoyState, directions: Boolean): Bitmap {
        val out = map.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val tone = when (state.tone) {
            ConvoyTone.TOGETHER -> Color.rgb(24, 110, 60)
            ConvoyTone.SPLIT -> Color.rgb(170, 45, 40)
            ConvoyTone.WAITING -> Color.rgb(40, 90, 170)
            ConvoyTone.QUIET -> dark.color
        }
        c.drawRoundRect(RectF(16f, 16f, 284f, 116f), 16f, 16f, Paint(dark).apply { color = tone })
        if (directions) {
            icon(c, R.drawable.ic_turn_right, 30, 34, 60)
            c.drawText("350 m", 104f, 58f, text(26f, bold = true))
            c.drawText("Turn right onto", 104f, 82f, text(17f))
            c.drawText("Raffles Avenue", 104f, 102f, text(17f))
            c.drawRoundRect(RectF(16f, 400f, 284f, 464f), 16f, 16f, dark)
            c.drawText("7:48 · 18 min · 12.4 km", 32f, 428f, text(18f, bold = true))
            c.drawText(state.lockLine, 32f, 452f, text(16f, grey = true))
        } else {
            c.drawText(state.statusTitle.take(24), 32f, 52f, text(22f, bold = true))
            c.drawText(state.statusDetail.take(32), 32f, 84f, text(16f, grey = true))
        }
        val buttons = if (directions) listOf(R.drawable.ic_car_report, R.drawable.ic_car_sound, R.drawable.ic_car_close)
        else listOf(R.drawable.ic_car_report, R.drawable.ic_car_navigate)
        buttons.forEachIndexed { i, id ->
            val left = 788f - (buttons.size - i) * 64f
            c.drawRoundRect(RectF(left, 16f, left + 56f, 68f), 26f, 26f, dark)
            icon(c, id, left.toInt() + 14, 28, 28)
        }
        listOf(R.drawable.ic_car_zoom_in, R.drawable.ic_car_zoom_out, R.drawable.ic_car_convoy).forEachIndexed { i, id ->
            val top = 280f + i * 62f
            c.drawRoundRect(RectF(732f, top, 788f, top + 54f), 26f, 26f, dark)
            icon(c, id, 746, top.toInt() + 13, 28)
        }
        return out
    }

    private fun icon(c: Canvas, id: Int, x: Int, y: Int, size: Int) {
        getDrawable(id)?.apply { setBounds(x, y, x + size, y + size) }?.draw(c)
    }

    /** The Report button's grid, as a car lays it out. */
    private fun reportGrid(): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.rgb(18, 20, 24))
        c.drawText(CarCall.TITLE, 48f, 48f, text(26f, bold = true))
        CarCall.entries.forEachIndexed { i, call ->
            val x = 110f + (i % 4) * 190f
            val y = 90f + (i / 4) * 190f
            c.drawBitmap(callPicture(this, call), null, RectF(x - 55, y, x + 55, y + 110), Paint(Paint.FILTER_BITMAP_FLAG))
            c.drawText(call.label, x, y + 145, text(20f, align = Paint.Align.CENTER))
        }
        return out
    }

    private companion object {
        const val TAG = "CarMapPreview"
    }
}
