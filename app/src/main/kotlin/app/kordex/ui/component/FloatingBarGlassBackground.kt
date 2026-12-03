/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package app.kordex.ui.component

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.hazeGlass

val isGlassBackgroundSupported: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

private val isShaderGlassSupported: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

private val SilverSpecularRim = Color(0xFFF0F7FF)
private val SoftAzureTint = Color(0xFF7CC6FE)
private val DeepAzureTint = Color(0xFF2F7CF6)

@OptIn(ExperimentalHazeApi::class)
@Composable
fun FloatingBarGlassBackground(
    hazeState: HazeState,
    shape: RoundedCornerShape,
    pureBlack: Boolean,
    modifier: Modifier = Modifier,
    isMagnified: Boolean = false,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDarkSurface = pureBlack || colorScheme.surface.luminance() < colorScheme.onSurface.luminance()
    val silverAzureBase =
        remember(isDarkSurface, pureBlack) {
            when {
                pureBlack -> Color(0xFF0A1426)
                isDarkSurface -> Color(0xFF12213A)
                else -> Color(0xFFE7F1FD)
            }
        }
    val rimBrush =
        remember(isDarkSurface, isMagnified) {
            val topAlpha = if (isMagnified) 0.72f else if (isDarkSurface) 0.44f else 0.78f
            val midAlpha = if (isMagnified) 0.28f else 0.14f
            val bottomAlpha = if (isMagnified) 0.56f else 0.34f
            Brush.linearGradient(
                colors =
                    listOf(
                        SilverSpecularRim.copy(alpha = topAlpha),
                        SoftAzureTint.copy(alpha = midAlpha),
                        DeepAzureTint.copy(alpha = bottomAlpha),
                    ),
            )
        }

    if (!isGlassBackgroundSupported) {
        val fallbackTint =
            silverAzureBase.copy(alpha = if (isDarkSurface) 0.88f else 0.90f)
        Box(
            modifier =
                modifier
                    .background(fallbackTint, shape)
                    .border(width = 1.dp, brush = rimBrush, shape = shape),
        )
        return
    }
    if (!isShaderGlassSupported) {
        FrostedGlassBackground(
            hazeState = hazeState,
            shape = shape,
            surfaceColor = silverAzureBase,
            isDarkSurface = isDarkSurface,
            rimBrush = rimBrush,
            modifier = modifier,
        )
        return
    }
    val hazeInput = remember(hazeState) { HazeInput.Sources(hazeState) }
    val glassStyle =
        remember(shape, silverAzureBase, isDarkSurface, isMagnified) {
            GlassStyle.clear.then {
                shape(shape)
                backgroundColor(silverAzureBase)
                tint(
                    if (isDarkSurface) {
                        Color(0xFF1A3154).copy(alpha = if (isMagnified) 0.34f else 0.24f)
                    } else {
                        Color(0xFFDCEBFF).copy(alpha = if (isMagnified) 0.34f else 0.24f)
                    },
                )
                whitePoint(if (isDarkSurface) -0.04f else 0.12f)
                contrast(if (isMagnified) 0.08f else 0.02f)
                chromaMultiplier(1.08f)
                specularIntensity(if (isMagnified) 0.55f else 0.42f)
                edgeShadow(Color(0xFF0A1B38).copy(alpha = 0.14f))
                ambientResponse(if (isMagnified) 0.22f else 0.16f)
            }
        }
    Box(
        modifier =
            modifier
                .hazeGlass(
                    input = hazeInput,
                    style = glassStyle,
                    performanceMode = HazePerformanceMode.Default,
                    expandLayerBounds = true,
                ).border(width = if (isMagnified) 1.3.dp else 1.dp, brush = rimBrush, shape = shape),
    )
}

@Composable
private fun FrostedGlassBackground(
    hazeState: HazeState,
    shape: RoundedCornerShape,
    surfaceColor: Color,
    isDarkSurface: Boolean,
    rimBrush: Brush,
    modifier: Modifier,
) {
    val hazeInput = remember(hazeState) { HazeInput.Sources(hazeState) }
    val blurStyle =
        remember(surfaceColor, isDarkSurface) {
            HazeBlurStyle {
                backgroundColor(surfaceColor)
                blurRadius(22.dp)
                noiseFactor(0.02f)
                colorEffects(
                    listOf(
                        HazeColorEffect.tint(surfaceColor.copy(alpha = if (isDarkSurface) 0.46f else 0.40f)),
                    ),
                )
                fallbackColorEffect(HazeColorEffect.tint(surfaceColor))
            }
        }
    Box(
        modifier =
            modifier
                .hazeBlur(
                    input = hazeInput,
                    style = blurStyle,
                    expandLayerBounds = true,
                ).border(width = 1.dp, brush = rimBrush, shape = shape),
    )
}
