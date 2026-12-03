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
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider

class KordexLyricsWidget : GlanceAppWidget() {
    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(
        context: Context,
        id: GlanceId,
    ) {
        provideContent {
            KordexLyricsWidgetContent(context)
        }
    }
}

@Composable
private fun KordexLyricsWidgetContent(context: Context) {
    val prefs = currentState<Preferences>()
    val state = prefs.toWidgetPlaybackState(context)
    val currentLyric = prefs[MusicWidgetKeys.CURRENT_LYRIC_LINE].orEmpty()
    val nextLyric = prefs[MusicWidgetKeys.NEXT_LYRIC_LINE].orEmpty()
    val size = LocalSize.current
    val compact = size.height < 130.dp

    val glassSurface = Color(0xFF0E1D38)
    val lyricContainer = Color(0xFF172F57)
    val silverText = Color(0xFFE8F1FC)
    val softBlueText = Color(0xFF7CC6FE)

    WidgetTheme(state.dominantColor, WidgetSurfaceStyle.Tonal, context) { palette ->
        WidgetSurface(state, palette, context, contentPadding = 6.dp) {
            Column(
                modifier =
                    GlanceModifier
                        .fillMaxSize()
                        .cornerRadius(24.dp)
                        .background(glassSurface)
                        .padding(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = GlanceModifier.fillMaxWidth(),
                ) {
                    WidgetArtwork(
                        artPath = state.artPath,
                        context = context,
                        contentDescription = null,
                        targetSize = 44.dp,
                        shape = WidgetArtShape.Rounded,
                        palette = palette,
                        modifier = GlanceModifier.size(44.dp),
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
                        Text(
                            text = state.artist,
                            style =
                                TextStyle(
                                    color = ColorProvider(softBlueText),
                                    fontSize = 11.sp,
                                ),
                            maxLines = 1,
                        )
                    }
                    Spacer(GlanceModifier.width(6.dp))
                    WidgetEqualizer(state.isPlaying, palette, context, size = 16.dp)
                    if (state.isAvailable) {
                        Spacer(GlanceModifier.width(6.dp))
                        WidgetHeroPlayButton(state, palette, context, 38.dp)
                    }
                }

                Spacer(GlanceModifier.height(8.dp))

                Box(
                    modifier =
                        GlanceModifier
                            .fillMaxWidth()
                            .defaultWeight()
                            .cornerRadius(16.dp)
                            .background(lyricContainer)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Column {
                        val headline =
                            currentLyric.ifBlank {
                                if (state.isAvailable) "♫ ${state.title}" else "Kordex Live Lyrics"
                            }
                        Text(
                            text = headline,
                            style =
                                TextStyle(
                                    color = ColorProvider(silverText),
                                    fontSize = if (compact) 13.sp else 15.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                            maxLines = if (compact) 1 else 2,
                        )
                        if (!compact && nextLyric.isNotBlank()) {
                            Spacer(GlanceModifier.height(3.dp))
                            Text(
                                text = nextLyric,
                                style =
                                    TextStyle(
                                        color = ColorProvider(softBlueText.copy(alpha = 0.85f)),
                                        fontSize = 12.sp,
                                    ),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}
