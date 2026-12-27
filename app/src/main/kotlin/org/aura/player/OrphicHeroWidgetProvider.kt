package org.aura.player

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent

/**
 * 4×2 editorial Orphic poster widget with blurred artwork, bundled Pixelify Sans mark,
 * source chip, progress bar with timestamps, and glowing play button.
 */
class OrphicHeroWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        OrphicWidgetProvider.lastFullHeroKey = ""
        OrphicWidgetProvider.updateAll(context, OrphicWidgetProvider.currentSnapshot)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        OrphicWidgetProvider.handleAction(context, intent.action)
    }
}
