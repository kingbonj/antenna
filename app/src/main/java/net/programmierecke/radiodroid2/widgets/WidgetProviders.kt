package net.programmierecke.radiodroid2.widgets

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle

abstract class AntennaWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { WidgetPlayers.update(context, it) }
        WidgetFeedRefresh.schedule(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        WidgetPlayers.update(context, id)
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        WidgetSources.remove(context, ids)
        ids.forEach(WidgetPlayers::forget)
        WidgetFeedRefresh.schedule(context)
    }

    override fun onRestored(context: Context, oldIds: IntArray, newIds: IntArray) {
        WidgetSources.restore(context, oldIds, newIds)
    }
}

class CompactWidgetProvider : AntennaWidgetProvider()
class MediumWidgetProvider : AntennaWidgetProvider()
class LargeWidgetProvider : AntennaWidgetProvider()
