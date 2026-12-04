/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package app.kordex.streak

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kordex.R
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * Home card for the listening streak: fire mascot, current streak, the
 * current week's (Monday-start) listen dots and the all-time best streak.
 * Rendered directly above the Quick Picks section on Home.
 *
 * Mascot treatment is Compose transforms / colour filters only:
 * - BURNING: full colour, gentle bob + slight scale flicker.
 * - DIM: saturation ~0.4 + alpha ~0.75, slower and smaller bob.
 * - CELEBRATING: BURNING + a one-shot scale pop and a Canvas starburst.
 * - OUT: grayscale (saturation 0) + alpha ~0.5, no motion.
 */
@Composable
fun StreakCard(
    modifier: Modifier = Modifier,
    viewModel: StreakViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    StreakCardContent(state = state, modifier = modifier)
}

@Composable
private fun StreakCardContent(
    state: StreakState,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.extraLarge,
        modifier =
            modifier
                .padding(horizontal = 12.dp)
                .fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            StreakMascot(mascotState = state.mascotState)

            Spacer(Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = state.currentStreak.toString(),
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "hari beruntun",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }

                Spacer(Modifier.height(8.dp))

                StreakWeekRow(week = state.week)

                Spacer(Modifier.height(8.dp))

                Text(
                    text = "Terbaik: ${state.bestStreak} hari",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text =
                        when (state.mascotState) {
                            StreakMascotState.CELEBRATING -> "Milestone baru tercapai. Pertahankan!"
                            StreakMascotState.BURNING -> "Streak aman hari ini."
                            StreakMascotState.DIM -> "Putar lagu hari ini biar streak nggak putus."
                            StreakMascotState.OUT -> "Putar lagu untuk memulai streak baru."
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun StreakMascot(
    mascotState: StreakMascotState,
    modifier: Modifier = Modifier,
) {
    val saturation =
        when (mascotState) {
            StreakMascotState.BURNING, StreakMascotState.CELEBRATING -> 1f
            StreakMascotState.DIM -> 0.4f
            StreakMascotState.OUT -> 0f
        }
    val mascotAlpha =
        when (mascotState) {
            StreakMascotState.BURNING, StreakMascotState.CELEBRATING -> 1f
            StreakMascotState.DIM -> 0.75f
            StreakMascotState.OUT -> 0.5f
        }
    val colorFilter =
        remember(saturation) {
            if (saturation >= 1f) {
                null
            } else {
                ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(saturation) })
            }
        }

    // Idle bob + flicker. OUT stays perfectly still.
    val bobAmplitudeDp =
        when (mascotState) {
            StreakMascotState.BURNING, StreakMascotState.CELEBRATING -> 4f
            StreakMascotState.DIM -> 2f
            StreakMascotState.OUT -> 0f
        }
    val bobDurationMs =
        when (mascotState) {
            StreakMascotState.DIM -> 2_400
            else -> 1_400
        }
    val transition = rememberInfiniteTransition(label = "streakMascotIdle")
    val bob by transition.animateFloat(
        initialValue = -bobAmplitudeDp,
        targetValue = bobAmplitudeDp,
        animationSpec =
            infiniteRepeatable(
                animation = tween(durationMillis = bobDurationMs, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
        label = "streakMascotBob",
    )
    val flicker by transition.animateFloat(
        initialValue = if (mascotState == StreakMascotState.OUT) 1f else 0.97f,
        targetValue = if (mascotState == StreakMascotState.OUT) 1f else 1.03f,
        animationSpec =
            infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
        label = "streakMascotFlicker",
    )

    // One-shot scale pop when the card first composes in the CELEBRATING state.
    val popScale = remember { Animatable(1f) }
    LaunchedEffect(mascotState) {
        if (mascotState == StreakMascotState.CELEBRATING) {
            popScale.snapTo(0.6f)
            popScale.animateTo(
                targetValue = 1f,
                animationSpec =
                    spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessLow,
                    ),
            )
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(88.dp),
    ) {
        if (mascotState == StreakMascotState.CELEBRATING) {
            StreakStarburst(modifier = Modifier.size(88.dp))
        }
        Image(
            painter = painterResource(R.drawable.streak_mascot),
            contentDescription = null,
            colorFilter = colorFilter,
            modifier =
                Modifier
                    .size(76.dp)
                    .graphicsLayer {
                        translationY = bob.dp.toPx()
                        val scale = flicker * popScale.value
                        scaleX = scale
                        scaleY = scale
                        alpha = mascotAlpha
                    },
        )
    }
}

/**
 * Simple hand-drawn sparkle burst (rays + dots) behind the mascot for the
 * CELEBRATING state. Drawn with Canvas only — no emoji, no extra assets.
 */
@Composable
private fun StreakStarburst(modifier: Modifier = Modifier) {
    val rayColor = MaterialTheme.colorScheme.primary
    val dotColor = MaterialTheme.colorScheme.tertiary
    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val innerRadius = size.minDimension * 0.36f
        val outerRadius = size.minDimension * 0.48f
        val rayCount = 8
        for (index in 0 until rayCount) {
            val angle = (2.0 * Math.PI * index / rayCount) - Math.PI / 2.0
            val start =
                Offset(
                    x = center.x + (innerRadius * cos(angle)).toFloat(),
                    y = center.y + (innerRadius * sin(angle)).toFloat(),
                )
            val end =
                Offset(
                    x = center.x + (outerRadius * cos(angle)).toFloat(),
                    y = center.y + (outerRadius * sin(angle)).toFloat(),
                )
            drawLine(
                color = rayColor,
                start = start,
                end = end,
                strokeWidth = 3.dp.toPx(),
            )
            drawCircle(
                color = dotColor,
                radius = 2.5.dp.toPx(),
                center = end,
            )
        }
    }
}

@Composable
private fun StreakWeekRow(
    week: List<StreakDay>,
    modifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier,
    ) {
        week.forEach { day ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier =
                        Modifier
                            .size(12.dp)
                            .background(
                                color =
                                    if (day.listened) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    },
                                shape = CircleShape,
                            )
                            .then(
                                if (day.isToday) {
                                    Modifier.border(
                                        width = 2.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                        shape = CircleShape,
                                    )
                                } else {
                                    Modifier
                                },
                            ),
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = day.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()),
                    style = MaterialTheme.typography.labelSmall,
                    color =
                        if (day.isToday) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
            }
        }
    }
}
