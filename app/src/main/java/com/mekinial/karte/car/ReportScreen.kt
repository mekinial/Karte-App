package com.mekinial.karte.car

import com.mekinial.karte.draw
import com.mekinial.karte.core.PinColors
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.Template
import androidx.car.app.versioning.CarAppApiLevels
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import com.mekinial.karte.core.CarCall
import com.mekinial.karte.core.ConvoyState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * What the Report button opens: big pictures, one tap, and back to the map. It covers the map, so it
 * also closes by itself: after a while, or at once when a car ahead stops suddenly ([CarCall.inTheWay]).
 */
class ReportScreen(
    carContext: CarContext,
    convoy: Flow<ConvoyState>,
    private val send: (CarCall) -> Unit = CarCall::send,
) : Screen(carContext) {
    init {
        lifecycleScope.launch {
            delay(CarCall.CLOSE_AFTER_MS)
            finish()
        }
        lifecycleScope.launch {
            var opened: ConvoyState? = null
            convoy.first { now -> CarCall.inTheWay(opened ?: now.also { opened = it }, now) }
            finish()
        }
    }

    override fun onGetTemplate(): Template {
        val items = ItemList.Builder()
        CarCall.entries.take(room()).forEach { call ->
            items.addItem(
                GridItem.Builder()
                    .setTitle(call.label)
                    .setImage(picture(call), GridItem.IMAGE_TYPE_LARGE)
                    .setOnClickListener {
                        send(call)
                        CarToast.makeText(carContext, call.told, CarToast.LENGTH_SHORT).show()
                        finish()
                    }
                    .build(),
            )
        }
        return GridTemplate.Builder()
            .setTitle(CarCall.TITLE)
            .setHeaderAction(Action.BACK)
            .setSingleList(items.build())
            .build()
    }

    /** How many the car shows; at least six, in every car. */
    private fun room(): Int {
        if (carContext.carAppApiLevel < CarAppApiLevels.LEVEL_2) return 6
        return runCatching { carContext.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_GRID) }
            .getOrDefault(6).coerceAtLeast(1)
    }

    private fun picture(call: CarCall): CarIcon = CarIcon.Builder(IconCompat.createWithBitmap(callPicture(carContext, call))).build()
}

/** The call's icon on a round badge, as large as the car draws it. */
internal fun callPicture(context: Context, call: CarCall, size: Int = 160): Bitmap {
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val middle = size / 2f
    canvas.drawCircle(middle, middle, middle, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(call.color) })
    call.icon.draw(context, canvas, middle, middle, size * 0.56f, Color.parseColor(PinColors.ICON))
    return bitmap
}
