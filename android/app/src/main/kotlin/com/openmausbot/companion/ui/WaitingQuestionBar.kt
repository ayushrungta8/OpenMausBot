package com.openmausbot.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun attentionHighlight(): Modifier {
    val palette = studioPalette()
    val shape = RoundedCornerShape(14.dp)
    return Modifier
        .background(palette.wash, shape)
        .border(1.dp, palette.violet, shape)
        .padding(vertical = 4.dp)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WaitingQuestionBar(
    question: ChatUpdate,
    onOpen: (() -> Unit)?,
    onReply: () -> Unit,
    onDismiss: (() -> Unit)?,
    dismissing: Boolean = false,
) {
    val palette = studioPalette()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .background(palette.wash, RoundedCornerShape(18.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column(
            modifier = if (onOpen != null) Modifier.clickable(
                role = Role.Button, onClickLabel = "Show question", onClick = onOpen,
            ).heightIn(min = 48.dp) else Modifier,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = question.routineName ?: question.sourceName,
                color = palette.sub,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = question.line.ifBlank { "Waiting for your reply" },
                color = palette.ink,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = onReply, enabled = !dismissing) {
                Text("Reply", color = palette.ink)
            }
            if (onDismiss != null) {
                TextButton(onClick = onDismiss, enabled = !dismissing) {
                    Text("Dismiss", color = palette.sub)
                }
            }
        }
    }
}
