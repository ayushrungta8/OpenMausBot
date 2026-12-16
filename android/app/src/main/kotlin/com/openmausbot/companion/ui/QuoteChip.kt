package com.openmausbot.companion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.core.MessageQuote
import com.openmausbot.companion.core.ResolvedQuote

private val QuoteChipShape = RoundedCornerShape(
    topStart = 6.dp,
    topEnd = 14.dp,
    bottomEnd = 14.dp,
    bottomStart = 6.dp,
)

@Composable
fun QuoteChip(
    threadId: String,
    messageId: String,
    quote: MessageQuote,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
) {
    val session = LocalCompanion.current.session
    val binding by session.quoteBindingGeneration.collectAsState()
    val key = listOf(threadId, messageId, quote.threadId, quote.messageId, quote.kind.name, binding)
    var resolved by remember(key) { mutableStateOf<ResolvedQuote?>(null) }
    LaunchedEffect(key) {
        resolved = session.resolveQuote(threadId, messageId)
    }
    QuoteChipContent(quote = quote, resolved = resolved, onOpen = onOpen, modifier = modifier)
}

@Composable
internal fun QuoteChipContent(
    quote: MessageQuote,
    resolved: ResolvedQuote?,
    onOpen: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val palette = studioPalette()
    val dark = palette.canvas.luminance() < 0.5f
    val accent = palette.violet
    val labelColor = palette.violet
    val available = resolved as? ResolvedQuote.Available
    val surface = if (dark) lerp(palette.canvas, palette.lilac, 0.28f) else lerp(palette.canvas, palette.lilac, 0.90f)
    val background = if (available != null) surface else surface.copy(alpha = 0.72f)
    val shape = QuoteChipShape
    val base = modifier
        .fillMaxWidth()
        .clip(shape)
        .background(background)
        .drawBehind {
            val stripe = 3.dp.toPx()
            val left = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - stripe
            drawRect(
                color = if (available != null) accent else accent.copy(alpha = 0.55f),
                topLeft = Offset(left, 0f),
                size = Size(stripe, size.height),
            )
        }

    when {
        resolved == null -> Column(
            modifier = base
                .heightIn(min = 54.dp)
                .padding(start = 11.dp, end = 11.dp, top = 9.dp, bottom = 11.dp)
                .semantics { contentDescription = "Loading quoted message" },
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            PlaceholderBar(width = 92.dp, height = 10.dp, color = labelColor.copy(alpha = 0.45f))
            PlaceholderBar(width = 210.dp, height = 11.dp, color = secondaryTint.copy(alpha = 0.28f))
            PlaceholderBar(width = 142.dp, height = 11.dp, color = secondaryTint.copy(alpha = 0.28f))
        }

        available == null -> Box(
            modifier = base
                .heightIn(min = 42.dp)
                .padding(horizontal = 11.dp, vertical = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = "Source unavailable",
                color = secondaryTint,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        else -> {
            val clickable = onOpen != null
            Column(
                modifier = base
                    .then(
                        if (clickable) {
                            Modifier.clickable(role = Role.Button) { onOpen?.invoke() }
                        } else {
                            Modifier
                        },
                    )
                    .heightIn(min = MIN_TOUCH_TARGET)
                    .padding(start = 11.dp, end = 11.dp, top = 9.dp, bottom = 11.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = QuoteFormatting.kindLabel(available.kind) + " · " + QuoteFormatting.chipLabel(available),
                        color = labelColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    ArrowUpRight(color = labelColor)
                }
                Text(
                    text = available.text,
                    color = palette.ink,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    letterSpacing = (-0.3).sp,
                )
            }
        }
    }
}

@Composable
private fun PlaceholderBar(width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp, color: Color) {
    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(5.dp))
            .background(color),
    )
}

@Composable
internal fun ArrowUpRight(color: Color) {
    Canvas(modifier = Modifier.size(17.dp)) {
        val stroke = 1.85.dp.toPx()
        val inset = size.minDimension * 0.29f
        val endInset = size.minDimension * 0.29f
        val topRight = Offset(size.width - endInset, inset)
        val bottomRight = Offset(size.width - endInset, size.height - endInset)
        val bottomLeft = Offset(inset, size.height - endInset)
        drawLine(color, Offset(inset, inset), topRight, stroke, cap = StrokeCap.Round)
        drawLine(color, topRight, bottomRight, stroke, cap = StrokeCap.Round)
        drawLine(color, bottomLeft, topRight, stroke, cap = StrokeCap.Round)
    }
}
