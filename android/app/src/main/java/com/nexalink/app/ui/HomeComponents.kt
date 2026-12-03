package com.nexalink.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal enum class HomeGlyph { LINK, DEVICES, CHAT, LOCATION }

@Composable
internal fun Glyph(glyph: HomeGlyph, modifier: Modifier, accent: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val color = if (accent) colors.secondary else colors.primary
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val line = 1.8.dp.toPx()
        val corner = CornerRadius(w * .14f)
        fun rectangle(x: Float, y: Float, width: Float, height: Float) {
            drawRoundRect(color, Offset(w * x, h * y), Size(w * width, h * height), corner,
                style = Stroke(line))
        }
        fun segment(x: Float, y: Float, endX: Float, endY: Float) {
            drawLine(color, Offset(w * x, h * y), Offset(w * endX, h * endY), line, StrokeCap.Round)
        }
        when (glyph) {
            HomeGlyph.LINK -> {
                segment(.23f, .77f, .77f, .23f)
                drawCircle(color, w * .15f, Offset(w * .23f, h * .77f))
                drawCircle(color, w * .15f, Offset(w * .77f, h * .23f))
            }
            HomeGlyph.DEVICES -> {
                rectangle(.08f, .12f, .53f, .63f)
                rectangle(.48f, .33f, .43f, .55f)
            }
            HomeGlyph.CHAT -> {
                rectangle(.09f, .14f, .82f, .59f)
                segment(.25f, .74f, .22f, .88f)
                segment(.22f, .88f, .43f, .74f)
                segment(.29f, .42f, .71f, .42f)
            }
            HomeGlyph.LOCATION -> {
                drawCircle(color, w * .32f, Offset(w * .5f, h * .4f), style = Stroke(line))
                drawCircle(color, w * .09f, Offset(w * .5f, h * .4f))
                segment(.29f, .64f, .5f, .89f)
                segment(.71f, .64f, .5f, .89f)
            }
        }
    }
}

/** Animate presentation without retaining an outgoing connection screen. */
@Composable
internal fun Entrance(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(240)) }
    Box(modifier.graphicsLayer {
        alpha = progress.value
        translationY = 8.dp.toPx() * (1f - progress.value)
    }) { content() }
}

@Composable
internal fun PageHeader(title: String, description: String, glyph: HomeGlyph) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth()
            .background(Brush.linearGradient(listOf(colors.primaryContainer, colors.surface)),
                MaterialTheme.shapes.extraLarge)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Glyph(glyph, Modifier.size(25.dp), accent = true)
        Text(title, style = MaterialTheme.typography.headlineLarge)
        if (description.isNotBlank()) {
            Text(description, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun PeerCard(
    name: String,
    glyph: HomeGlyph,
    onOpen: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.large,
        color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth()
                    .semantics {
                        if (onOpen == null) stateDescription = if (expanded) "Expanded" else "Collapsed"
                    }
                    .clickable(role = Role.Button) {
                        if (onOpen != null) onOpen() else expanded = !expanded
                    }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(Modifier.size(43.dp).background(colors.primaryContainer, CircleShape),
                    contentAlignment = Alignment.Center) { Glyph(glyph, Modifier.size(20.dp)) }
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Verified device", color = colors.secondary, style = MaterialTheme.typography.bodySmall)
                }
                Text(if (onOpen != null) "›" else if (expanded) "−" else "+",
                    color = colors.primary, style = MaterialTheme.typography.titleLarge)
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(tween(230)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(170)) + fadeOut(tween(120))
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 10.dp)) {
                    content()
                }
            }
        }
    }
}
