package com.gregmking.soonersaid

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews

/** Starts and finishes from the home screen. What happens in between is on the pill. */
class DictateWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = manager.updateAppWidget(ids, views(context))

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TOGGLE) return super.onReceive(context, intent)
        // It ended without a word. The next tap opens the app, which can say why.
        if (!DictationService.toggle()) show(context)
    }

    companion object {
        private const val TOGGLE = "toggle"

        fun of(context: Context) = ComponentName(context, DictateWidget::class.java)

        fun placed(context: Context) = AppWidgetManager.getInstance(context)?.getAppWidgetIds(of(context))?.isNotEmpty() == true

        fun show(context: Context) {
            if (placed(context)) AppWidgetManager.getInstance(context).updateAppWidget(of(context), views(context))
        }

        fun views(context: Context) = RemoteViews(mapOf(SizeF(40f, 40f) to view(context, 64f), SizeF(140f, 40f) to view(context, 136f)))

        private fun view(context: Context, width: Float) = RemoteViews(context.packageName, R.layout.widget).apply {
            val busy = DictationService.recording.value
            setViewLayoutWidth(R.id.button, width, TypedValue.COMPLEX_UNIT_DIP)
            setInt(R.id.button, "setBackgroundResource", if (busy) R.drawable.widget_busy else R.drawable.widget_ready)
            setViewVisibility(R.id.open, if (busy) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.close, if (busy) View.VISIBLE else View.GONE)
            setContentDescription(R.id.button, context.getString(if (busy) R.string.stop else R.string.dictate))
            setOnClickPendingIntent(
                R.id.button,
                if (DictationService.connected.value) PendingIntent.getBroadcast(
                    context, 0, Intent(context, DictateWidget::class.java).setAction(TOGGLE), PendingIntent.FLAG_IMMUTABLE,
                ) else PendingIntent.getActivity(context, 0, DictateActivity.intent(context), PendingIntent.FLAG_IMMUTABLE),
            )
        }
    }
}
