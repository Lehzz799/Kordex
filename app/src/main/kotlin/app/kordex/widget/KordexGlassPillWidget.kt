/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider

class KordexGlassPillWidget : GlanceAppWidget() {
    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(
        context: Context,
        id: GlanceId,
    ) {
        provideContent {
            KordexGlassPillContent(context)
        }
    }
}

@Composable
private fun KordexGlassPillContent(context: Context) {
    val prefs = currentState<Preferences>()
    val state = prefs.toWidgetPlaybackState(context)
    val currentLyric = prefs[MusicWidgetKeys.CURRENT_LYRIC_LINE].orEmpty()
    val size = LocalSize.current
    val innerHeight = (size.height - 12.dp).coerceAtLeast(48.dp)
    val artSize = (innerHeight - 12.dp).coerceIn(32.dp, 54.dp)

    WidgetTheme(state.dominantColor, WidgetSurfaceStyle.Tonal, context) { palette ->
        WidgetSurface(state, palette, context, contentPadding = 6.dp) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier =
                    GlanceModifier
                        .fillMaxSize()
                        .cornerRadius(innerHeight / 2)
                        .background(Color(0xFF0F213F))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                WidgetArtwork(
                    artPath = state.artPath,
                    context = context,
                    contentDescription = null,
                    targetSize = artSize,
                    shape = WidgetArtShape.Circle,
                    palette = palette,
                    modifier = GlanceModifier.size(artSize),
                )
                Spacer(GlanceModifier.width(10.dp))
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = state.title,
                        style =
                            TextStyle(
                                color = ColorProvider(Color.White),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                        maxLines = 1,
                    )
                    val subtitle =
                        currentLyric.ifBlank { state.artist }
                    Text(
                        text = subtitle,
                        style =
                            TextStyle(
                                color = ColorProvider(Color(0xFF7CC6FE)),
                                fontSize = 11.sp,
                            ),
                        maxLines = 1,
                    )
                }
                Spacer(GlanceModifier.width(6.dp))
                WidgetEqualizer(state.isPlaying, palette, context, size = 16.dp)
                if (state.isAvailable) {
                    Spacer(GlanceModifier.width(6.dp))
                    WidgetHeroPlayButton(state, palette, context, artSize)
                }
            }
        }
    }
}
