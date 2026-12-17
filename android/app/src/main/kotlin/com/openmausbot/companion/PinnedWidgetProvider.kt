package com.openmausbot.companion

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.openmausbot.companion.core.HomeWidget
import com.openmausbot.companion.core.Session
import com.openmausbot.companion.notifications.LocalNotificationPoster
import com.openmausbot.companion.notifications.NotificationIntents
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.sample

/** Shows the newest widget a bot pinned for the phone's home screen. */
class PinnedWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val session = (context.applicationContext as? OpenMausApp)?.session
        render(context, manager, ids, session?.state?.value?.latestHomeWidget, session?.status?.value is Session.Status.Live)
    }

    companion object {
        private val LINE_IDS = intArrayOf(
            R.id.pinned_widget_line_0,
            R.id.pinned_widget_line_1,
            R.id.pinned_widget_line_2,
            R.id.pinned_widget_line_3,
            R.id.pinned_widget_line_4,
            R.id.pinned_widget_line_5,
            R.id.pinned_widget_line_6,
            R.id.pinned_widget_line_7,
        )

        @OptIn(FlowPreview::class)
        internal suspend fun observe(context: Context, session: Session) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, PinnedWidgetProvider::class.java)
            var previous: Signature? = null
            var initialized = false
            combine(session.state, session.status) { _, _ -> Unit }.sample(500).collect {
                val ids = manager.getAppWidgetIds(component)
                if (ids.isEmpty()) {
                    initialized = false
                } else {
                    val widget = session.state.value.latestHomeWidget
                    val signature = Signature(widget?.id, widget?.updatedAt, widget?.title, widget?.root?.toString(), session.status.value is Session.Status.Live)
                    if (!initialized || signature != previous) {
                        render(context, manager, ids, widget, session.status.value is Session.Status.Live)
                        previous = signature
                        initialized = true
                    }
                }
            }
        }

        private data class Signature(
            val id: String?,
            val updatedAt: Long?,
            val title: String?,
            val root: String?,
            val live: Boolean,
        )

        internal fun render(context: Context, manager: AppWidgetManager, ids: IntArray, widget: HomeWidget?, live: Boolean) {
            val views = RemoteViews(context.packageName, R.layout.pinned_widget)
            views.setTextViewText(R.id.pinned_widget_title, widget?.title?.takeIf { it.isNotBlank() } ?: context.getString(R.string.widget_pinned))
            val lines = if (widget == null) {
                listOf(
                    PinnedWidgetLine(
                        context.getString(if (live) R.string.widget_no_pinned else R.string.widget_open_to_update),
                        PinnedWidgetTone.CAPTION,
                    ),
                )
            } else {
                PinnedWidgetContent.lines(widget.root).ifEmpty {
                    listOf(PinnedWidgetLine(context.getString(R.string.widget_empty), PinnedWidgetTone.CAPTION))
                }
            }
            LINE_IDS.forEachIndexed { index, id ->
                val line = lines.getOrNull(index)
                if (line == null) {
                    views.setViewVisibility(id, View.GONE)
                } else {
                    views.setViewVisibility(id, View.VISIBLE)
                    views.setTextViewText(id, line.text)
                    views.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, when (line.tone) {
                        PinnedWidgetTone.TITLE -> 15f
                        PinnedWidgetTone.BODY -> 14f
                        PinnedWidgetTone.CAPTION -> 12f
                        PinnedWidgetTone.BUTTON -> 13f
                    })
                    views.setTextColor(id, when (line.tone) {
                        PinnedWidgetTone.CAPTION -> 0xFFD1D1D1.toInt()
                        PinnedWidgetTone.BUTTON -> 0xFFA5B4FC.toInt()
                        else -> 0xFFF5F5F5.toInt()
                    })
                    line.action?.let { action ->
                        pendingIntent(context, 200 + index, action, widget)?.let { views.setOnClickPendingIntent(id, it) }
                    }
                }
            }
            val rootAction = widget?.let { PinnedWidgetAction.OpenThread(it.botId, it.threadId) }
            pendingIntent(context, 180, rootAction, widget)?.let { views.setOnClickPendingIntent(R.id.pinned_widget_root, it) }
            manager.updateAppWidget(ids, views)
        }

        private fun pendingIntent(context: Context, requestCode: Int, action: PinnedWidgetAction?, widget: HomeWidget?): PendingIntent? {
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val effective = action ?: widget?.let { PinnedWidgetAction.OpenThread(it.botId, it.threadId) }
            return when (effective) {
                is PinnedWidgetAction.OpenUrl -> {
                    val uri = Uri.parse(effective.url)
                    if (uri.scheme != "http" && uri.scheme != "https") return null
                    val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    PendingIntent.getActivity(context, requestCode, intent, flags)
                }
                is PinnedWidgetAction.OpenThread -> {
                    val intent = Intent(context, MainActivity::class.java).apply {
                        this.action = NotificationIntents.ACTION_OPEN
                        data = NotificationIntents.contentUri(effective.botId, effective.threadId)
                        this.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                        putExtra(LocalNotificationPoster.EXTRA_BOT_ID, effective.botId)
                        putExtra(LocalNotificationPoster.EXTRA_THREAD_ID, effective.threadId)
                    }
                    PendingIntent.getActivity(context, requestCode, intent, flags)
                }
                null -> PendingIntent.getActivity(
                    context,
                    requestCode,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    flags,
                )
            }
        }
    }
}
