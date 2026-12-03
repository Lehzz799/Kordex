/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.widget

import androidx.glance.appwidget.GlanceAppWidget

class KordexLyricsWidgetReceiver : PlaybackWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = KordexLyricsWidget()
}
