/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.widget

import androidx.glance.appwidget.GlanceAppWidget

class KordexGlassPillWidgetReceiver : PlaybackWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = KordexGlassPillWidget()
}
