package com.openmausbot.companion.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Blur just the strips behind the floating controls. Keep a gradient on older Android. */
@Composable
internal fun Modifier.chatFrost(top: Dp, bottom: Dp): Modifier {
    val scene = rememberGraphicsLayer()
    val header = rememberGraphicsLayer()
    val footer = rememberGraphicsLayer()
    val canvasColor = MaterialTheme.colorScheme.surface
    return drawWithCache {
        val radius = 9.dp.toPx()
        val effect = BlurEffect(radius, radius, TileMode.Clamp)
        val canBlur = effect.isSupported()
        header.renderEffect = if (canBlur) effect else null
        footer.renderEffect = if (canBlur) effect else null
        val width = size.width.roundToInt()
        val height = size.height.roundToInt()
        val topHeight = top.roundToPx().coerceIn(0, height / 2)
        val bottomHeight = bottom.roundToPx().coerceIn(0, height / 2)
        val padding = (2 * radius).roundToInt()
        val paint = Paint()
        val strongTint = canvasColor.copy(alpha = if (canBlur) 0.55f else 0.76f)
        val topTint = Brush.verticalGradient(listOf(strongTint, canvasColor.copy(alpha = 0f)), endY = topHeight.toFloat())
        val bottomTint = Brush.verticalGradient(
            listOf(canvasColor.copy(alpha = 0f), strongTint),
            startY = (height - bottomHeight).toFloat(),
        )
        val topMask = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), endY = topHeight.toFloat())
        val bottomMask = Brush.verticalGradient(
            listOf(Color.Transparent, Color.Black),
            startY = (height - bottomHeight).toFloat(),
        )
        onDrawWithContent {
            if (canBlur) {
                scene.record { this@onDrawWithContent.drawContent() }
                drawLayer(scene)
                drawFrostStrip(scene, header, 0, width, topHeight, padding, canvasColor, topMask, paint)
                drawFrostStrip(scene, footer, height - bottomHeight, width, bottomHeight, padding, canvasColor, bottomMask, paint)
            } else {
                drawContent()
            }
            drawRect(topTint, size = Size(size.width, topHeight.toFloat()))
            drawRect(
                bottomTint,
                topLeft = Offset(0f, (height - bottomHeight).toFloat()),
                size = Size(size.width, bottomHeight.toFloat()),
            )
        }
    }
}

private fun DrawScope.drawFrostStrip(
    scene: GraphicsLayer,
    strip: GraphicsLayer,
    top: Int,
    width: Int,
    height: Int,
    padding: Int,
    canvasColor: Color,
    mask: Brush,
    paint: Paint,
) {
    if (width == 0 || height == 0) return
    val origin = (top - padding).toFloat()
    strip.record(size = IntSize(width, height + 2 * padding)) {
        drawRect(canvasColor)
        translate(top = -origin) { drawLayer(scene) }
    }
    val bounds = Rect(Offset(0f, top.toFloat()), Size(width.toFloat(), height.toFloat()))
    clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom) {
        drawContext.canvas.withSaveLayer(bounds, paint) {
            translate(top = origin) { drawLayer(strip) }
            drawRect(mask, topLeft = bounds.topLeft, size = bounds.size, blendMode = BlendMode.DstIn)
        }
    }
}
