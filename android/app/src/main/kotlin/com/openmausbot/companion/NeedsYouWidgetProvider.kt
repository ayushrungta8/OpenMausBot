package com.openmausbot.companion

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.openmausbot.companion.core.Session
import com.openmausbot.companion.ui.UpdateKind
import com.openmausbot.companion.ui.updates
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.sample

/** Home-screen count uses the same pending conversations as the Updates bell. */
class NeedsYouWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val session = (context.applicationContext as? OpenMausApp)?.session ?: return
        render(context, manager, ids, count(session))
    }

    companion object {
        @OptIn(FlowPreview::class)
        internal suspend fun observe(context: Context, session: Session) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, NeedsYouWidgetProvider::class.java)
            var previous: Int? = null
            var initialized = false
            combine(session.state, session.status) { _, _ -> Unit }.sample(500).collect {
                val ids = manager.getAppWidgetIds(component)
                if (ids.isEmpty()) {
                    initialized = false
                } else {
                    val current = count(session)
                    if (!initialized || current != previous) {
                        render(context, manager, ids, current)
                        previous = current
                        initialized = true
                    }
                }
            }
        }

        private fun count(session: Session): Int? =
            if (session.status.value is Session.Status.Live) {
                session.state.value.updates.count { it.kind == UpdateKind.NEEDS_YOU }
            } else {
                null
            }

        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray, count: Int?) {
            val views = RemoteViews(context.packageName, R.layout.needs_you_widget)
            val summary = when (count) {
                null -> context.getString(R.string.widget_open_to_update)
                0 -> context.getString(R.string.widget_nothing_needs_you)
                else -> context.resources.getQuantityString(R.plurals.widget_needs_you_count, count, count)
            }
            views.setTextViewText(R.id.widget_summary, summary)
            val launch = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            views.setOnClickPendingIntent(
                R.id.widget_root,
                PendingIntent.getActivity(context, 81, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
            manager.updateAppWidget(ids, views)
        }
    }
}
