package com.openmausbot.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R
import com.openmausbot.companion.core.AgendaEvent
import com.openmausbot.companion.core.AgendaResponse
import com.openmausbot.companion.core.AgendaSourceState
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.Session
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class HomeUpcomingEvent(
    val title: String,
    val time: String,
    val start: Instant,
)

internal class HomeAgenda {
    private var botId: String? = null
    private var response: AgendaResponse? = null
    private var expires = Instant.MIN
    private var event: HomeUpcomingEvent? = null

    fun upcoming(botId: String?, now: Instant = Instant.now()): HomeUpcomingEvent? =
        if (this.botId == botId && now < expires) HomeUpcoming.visible(event, now) else null


    fun store(botId: String, response: AgendaResponse?, now: Instant = Instant.now()) {
        this.botId = botId
        this.response = response
        event = response?.let { HomeUpcoming.next(it, now) }
        expires = now.plusSeconds(60)
    }

    fun take(botId: String, now: Instant = Instant.now()): AgendaResponse? {
        val result = response
        response = null
        return result?.takeIf { botId == this.botId && now < expires }
    }
}

internal object HomeUpcoming {
    private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

    fun defaultBot(bots: List<Bot>, preferredId: String? = null): Bot? =
        bots.firstOrNull { it.id == preferredId && it.hidden != true } ?: bots.firstOrNull { it.hidden != true }

    fun active(status: Session.Status, connectionId: String?): Boolean =
        connectionId != null && status == Session.Status.Live

    fun canLoad(status: Session.Status, connectionId: String?, searching: Boolean): Boolean =
        !searching && active(status, connectionId)

    fun next(response: AgendaResponse, now: Instant = Instant.now()): HomeUpcomingEvent? {
        val calendar = response.sources.googlecalendar
        val readable = calendar.canRead &&
            (calendar.state == AgendaSourceState.READY || calendar.state == AgendaSourceState.READ_ONLY)
        if (!readable) return null

        val zoneName = response.timeZone
        val zone = AgendaRules.zoneId(zoneName)
        val today = AgendaRules.today(zoneName, now)
        return response.events
            .asSequence()
            .filter { !it.allDay && it.status != "cancelled" }
            .mapNotNull { event ->
                val start = AgendaRules.eventInstant(event, zoneName) ?: return@mapNotNull null
                if (!start.isAfter(now) || start.atZone(zone).toLocalDate().toString() != today) {
                    return@mapNotNull null
                }
                event to start
            }
            .minWithOrNull(
                compareBy<Pair<AgendaEvent, Instant>>(
                    { it.second },
                    { it.first.title },
                    { it.first.id },
                ),
            )
            ?.let { (event, start) ->
                HomeUpcomingEvent(
                    title = event.title.ifBlank { "Untitled event" },
                    time = start.atZone(zone).toLocalTime().format(TIME_FORMAT),
                    start = start,
                )
            }
    }

    fun visible(event: HomeUpcomingEvent?, now: Instant = Instant.now()): HomeUpcomingEvent? =
        event?.takeIf { it.start.isAfter(now) }
}

@Composable
internal fun HomeUpcomingCard(
    event: HomeUpcomingEvent,
    onClick: () -> Unit,
) {
    val palette = studioPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = StudioGutter, end = StudioGutter, top = 0.dp, bottom = 10.dp)
            .heightIn(min = 68.dp)
            .clip(RoundedCornerShape(21.dp))
            .background(palette.lilac)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(palette.canvas),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_home_calendar_clock),
                contentDescription = null,
                tint = palette.violet,
                modifier = Modifier.size(23.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "Up next · ${event.time}",
                color = palette.violet,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.W600,
                letterSpacing = (-0.3).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = event.title,
                color = palette.ink,
                fontSize = 15.sp,
                lineHeight = 20.25.sp,
                fontWeight = FontWeight.W600,
                letterSpacing = (-0.5).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_studio_chevron_right),
            contentDescription = null,
            tint = palette.violet,
            modifier = Modifier.size(17.dp),
        )
    }
}
