package com.mekinial.karte

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mekinial.karte.core.Meet
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The one main action of a screen: pine by day, ivory at night. */
@Composable
fun MainButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    content: @Composable RowScope.() -> Unit,
) = Button(onClick, modifier, enabled, Brand.Control, colors, contentPadding = ButtonPadding, content = content)

/** Any other action beside it: a hairline, and the text's own colour. */
@Composable
fun LineButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    OutlinedButton(
        onClick, modifier, enabled, Brand.Control,
        ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = if (enabled) 0.6f else 0.25f)),
        contentPadding = ButtonPadding, content = content,
    )

/** A quiet filled button, for the quick calls. */
@Composable
fun SoftButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(
        containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface,
    ),
    contentPadding: PaddingValues = ButtonPadding,
    content: @Composable RowScope.() -> Unit,
) = FilledTonalButton(onClick, modifier, enabled, Brand.Control, colors, contentPadding = contentPadding, content = content)

private val ButtonPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)

/** The thin line round every card and panel, in place of a shadow. */
@Composable
fun hairline(): BorderStroke = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

/** The day of a meet as a small calendar tile: "SUN / 14". */
@Composable
fun DateBlock(meet: Meet, modifier: Modifier = Modifier) {
    val date = Date(meet.startsAtEpochMs)
    Column(
        modifier
            .width(56.dp)
            .clip(Brand.Control)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            SimpleDateFormat("EEE", Locale.getDefault()).format(date).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            fontWeight = FontWeight.Bold,
        )
        Text(
            SimpleDateFormat("d", Locale.getDefault()).format(date),
            style = MaterialTheme.typography.titleLarge,
            fontSize = 25.sp,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        Text(
            SimpleDateFormat("MMM", Locale.getDefault()).format(date),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

fun timeText(meet: Meet): String =
    java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(Date(meet.startsAtEpochMs))

/** A small rounded tag: "You're going", "Full", "Practice". */
@Composable
fun Pill(text: String, container: Color, content: Color, outlined: Boolean = false) {
    val shape = RoundedCornerShape(50)
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = content,
        modifier = Modifier
            .clip(shape)
            .then(if (outlined) Modifier.border(1.dp, content.copy(alpha = 0.5f), shape) else Modifier.background(container))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/** The route as a line of stops, the same three-dots-on-a-road as the app icon. */
@Composable
fun RouteTimeline(start: String, stops: List<String>, finish: String) {
    val places = listOf(start) + stops + finish
    Column {
        places.forEachIndexed { i, name ->
            val first = i == 0
            val last = i == places.lastIndex
            // The line runs the full height of each row, so it joins every dot down to the finish.
            Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), verticalAlignment = Alignment.Top) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(20.dp).fillMaxHeight()) {
                    Box(
                        Modifier.size(if (first || last) 14.dp else 10.dp).clip(CircleShape)
                            .background(if (last) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary),
                    )
                    if (!last) Box(Modifier.width(3.dp).weight(1f).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.padding(bottom = if (last) 0.dp else 10.dp)) {
                    Text(
                        when {
                            first -> "MEET AT"
                            last -> "FINISH"
                            else -> "STOP"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 1.sp,
                    )
                    Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** A driver's initials in a circle, coloured by name so each driver keeps their colour (deep tones: the bright ones are the convoy's). */
@Composable
fun Initials(name: String, size: Int = 36) {
    val palette = listOf(0xFF2F5D4A, 0xFF3E5C76, 0xFF6B4E71, 0xFF87573A, 0xFF3F6266, 0xFF7A4B52, 0xFF5E5A3E)
    val color = Color(palette[(name.lowercase().hashCode() and 0x7fffffff) % palette.size])
    Box(Modifier.size(size.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        Text(
            name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" },
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (size * 0.38).sp,
        )
    }
}

@Composable
fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        letterSpacing = 1.2.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
    )
}

@Suppress("unused")
private val keepArrangement = Arrangement.spacedBy(0.dp)

/**
 * Keeps a screen's content to a readable width, centred, so lists and forms don't stretch across
 * the whole screen when the phone is sideways (or on a tablet). Put it after any scroll modifier,
 * so the whole screen still scrolls.
 */
fun Modifier.readableWidth(): Modifier = this.wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 640.dp)
