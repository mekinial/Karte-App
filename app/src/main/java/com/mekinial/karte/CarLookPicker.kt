package com.mekinial.karte

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mekinial.karte.core.CarBody
import com.mekinial.karte.core.CarPaint
import com.mekinial.karte.core.MyCarLook

/**
 * How your car shows on the others' maps: its shape and colour, drawn from above. Both start as
 * what your car's name suggests ([car]); [body] and [paint] are what you picked (null: not picked).
 */
@Composable
fun CarLookPicker(
    car: String,
    body: CarBody?,
    paint: CarPaint?,
    onPick: (CarBody?, CarPaint?) -> Unit,
) {
    val look = MyCarLook.resolve(car, body, paint)
    // The boxes grow with large text, so "Hatchback" isn't cut in two.
    val grow = LocalDensity.current.fontScale.coerceIn(1f, 2f)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("On the map", style = MaterialTheme.typography.titleSmall)
        Text(
            "Other drivers see your car in this shape and colour.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()).height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CarBody.entries.forEach { b ->
                val selected = b == look.body
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                    modifier = Modifier
                        .width(76.dp * grow).heightIn(min = 84.dp).fillMaxHeight()
                        .selectable(selected = selected, role = Role.RadioButton, onClick = { onPick(b, paint) })
                        .semantics { contentDescription = b.label },
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center, modifier = Modifier.padding(4.dp)) {
                        CarPreview(look.copy(body = b), size = 44.dp)
                        Text(b.label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2)
                    }
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CarPaint.entries.forEach { p ->
                val selected = p == look.paint
                Box(
                    Modifier
                        .size(48.dp)
                        .selectable(selected = selected, role = Role.RadioButton, onClick = { onPick(body, p) })
                        .semantics { contentDescription = p.label },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(Color(android.graphics.Color.parseColor(p.hex)))
                            .border(
                                if (selected) 3.dp else 1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else Color(0x33000000),
                                CircleShape,
                            ),
                    )
                }
            }
        }
        if (body != null || paint != null) {
            TextButton(onClick = { onPick(null, null) }) { Text("Go by my car's name") }
        }
    }
}
