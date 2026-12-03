/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.kordex.ui.component

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import app.kordex.LocalAnimationsDisabled
import app.kordex.constants.NavigationBarHeight
import app.kordex.constants.NavigationBarMaxWidth
import app.kordex.ui.screens.Screens
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun AppleMusicNavigationToolbar(
    items: List<Screens>,
    pureBlack: Boolean,
    hazeState: HazeState,
    modifier: Modifier,
    isSelected: (Screens) -> Boolean,
    onItemClick: (Screens, Boolean) -> Unit,
    onSearchItemDoubleClick: (() -> Unit)?,
) {
    val groupedItems = remember(items) { items.filterNot { it == Screens.Search } }
    val hasSearch = Screens.Search in items
    val shape = remember { RoundedCornerShape(percent = 50) }
    val selectedIndex = groupedItems.indexOfFirst(isSelected)
    val animationsDisabled = LocalAnimationsDisabled.current
    val motionScheme = MaterialTheme.motionScheme
    val haptic = LocalHapticFeedback.current
    val layoutDirection = LocalLayoutDirection.current

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPosition by remember { mutableFloatStateOf(selectedIndex.coerceAtLeast(0).toFloat()) }
    var lastHapticIndex by remember { mutableIntStateOf(selectedIndex) }

    val targetLensPosition =
        if (isScrubbing && groupedItems.isNotEmpty()) {
            scrubPosition.coerceIn(0f, groupedItems.lastIndex.toFloat())
        } else {
            selectedIndex.coerceAtLeast(0).toFloat()
        }

    val indicatorPosition =
        animateFloatAsState(
            targetValue = targetLensPosition,
            animationSpec =
                if (animationsDisabled || isScrubbing) {
                    snap()
                } else {
                    spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)
                },
            label = "kordexLiquidGlassLensPosition",
        )
    val indicatorAlpha =
        animateFloatAsState(
            targetValue = if (selectedIndex >= 0 || isScrubbing) 1f else 0f,
            animationSpec = if (animationsDisabled) snap() else motionScheme.fastEffectsSpec(),
            label = "kordexLiquidGlassLensAlpha",
        )
    val lensMagnifyScale by animateFloatAsState(
        targetValue = if (isScrubbing) 1.14f else 1.0f,
        animationSpec = if (animationsDisabled) snap() else spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "kordexLiquidGlassLensMagnify",
    )
    val barMagnifyScale by animateFloatAsState(
        targetValue = if (isScrubbing) 1.035f else 1.0f,
        animationSpec = if (animationsDisabled) snap() else spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium),
        label = "kordexLiquidGlassBarMagnify",
    )

    val hoveredIndex =
        if (isScrubbing && groupedItems.isNotEmpty()) {
            targetLensPosition.roundToInt().coerceIn(0, groupedItems.lastIndex)
        } else {
            -1
        }

    val silverTopColor = Color(0xFFF3F8FF)
    val softAzureColor = Color(0xFF7CC6FE)
    val primaryAzureColor = MaterialTheme.colorScheme.primary

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Horizontal)),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier =
                Modifier
                    .widthIn(max = NavigationBarMaxWidth)
                    .fillMaxWidth()
                    .height(NavigationBarHeight)
                    .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (groupedItems.isNotEmpty()) {
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .graphicsLayer {
                                scaleX = barMagnifyScale
                                scaleY = barMagnifyScale
                            }
                            .clip(shape)
                            .pointerInput(groupedItems, layoutDirection, selectedIndex) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val totalWidth = size.width.toFloat().coerceAtLeast(1f)
                                    val itemWidth = totalWidth / groupedItems.size.toFloat()

                                    fun positionToIndexFloat(x: Float): Float {
                                        val normalizedX =
                                            if (layoutDirection == LayoutDirection.Ltr) {
                                                x
                                            } else {
                                                totalWidth - x
                                            }
                                        return ((normalizedX / itemWidth) - 0.5f)
                                            .coerceIn(0f, groupedItems.lastIndex.toFloat())
                                    }

                                    val downX = down.position.x
                                    scrubPosition = positionToIndexFloat(downX)
                                    lastHapticIndex = scrubPosition.roundToInt().coerceIn(0, groupedItems.lastIndex)

                                    var draggedEnough = false
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                            ?: event.changes.firstOrNull()
                                            ?: break

                                        if (!change.pressed) {
                                            if (isScrubbing) {
                                                val targetIdx = scrubPosition.roundToInt().coerceIn(0, groupedItems.lastIndex)
                                                val screen = groupedItems[targetIdx]
                                                onItemClick(screen, isSelected(screen))
                                                isScrubbing = false
                                                change.consume()
                                            }
                                            break
                                        }

                                        val deltaX = abs(change.position.x - downX)
                                        if (!draggedEnough && (deltaX > 10f || (change.uptimeMillis - down.uptimeMillis) > 120L)) {
                                            draggedEnough = true
                                            isScrubbing = true
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        }

                                        if (isScrubbing) {
                                            scrubPosition = positionToIndexFloat(change.position.x)
                                            val snappedIdx = scrubPosition.roundToInt().coerceIn(0, groupedItems.lastIndex)
                                            if (snappedIdx != lastHapticIndex) {
                                                lastHapticIndex = snappedIdx
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                            change.consume()
                                        }
                                    }
                                    isScrubbing = false
                                }
                            },
                ) {
                    FloatingBarGlassBackground(
                        hazeState = hazeState,
                        shape = shape,
                        pureBlack = pureBlack,
                        isMagnified = isScrubbing,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Row(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(5.dp)
                                .drawWithCache {
                                    val itemWidth = size.width / groupedItems.size
                                    val baseHeight = size.height
                                    val glassLensBrush =
                                        Brush.linearGradient(
                                            colors =
                                                listOf(
                                                    silverTopColor.copy(alpha = 0.42f),
                                                    softAzureColor.copy(alpha = 0.26f),
                                                    primaryAzureColor.copy(alpha = 0.34f),
                                                ),
                                        )
                                    val glassLensStroke =
                                        Brush.linearGradient(
                                            colors =
                                                listOf(
                                                    silverTopColor.copy(alpha = 0.85f),
                                                    softAzureColor.copy(alpha = 0.55f),
                                                ),
                                        )
                                    onDrawBehind {
                                        val position = indicatorPosition.value.coerceIn(0f, groupedItems.lastIndex.toFloat())
                                        val lensWidth = itemWidth * lensMagnifyScale
                                        val lensHeight = baseHeight * lensMagnifyScale
                                        val centerX =
                                            if (layoutDirection == LayoutDirection.Ltr) {
                                                (position + 0.5f) * itemWidth
                                            } else {
                                                size.width - (position + 0.5f) * itemWidth
                                            }
                                        val left = (centerX - lensWidth / 2f).coerceIn(-6f, size.width - lensWidth + 6f)
                                        val top = (baseHeight - lensHeight) / 2f
                                        val radius = CornerRadius(lensHeight / 2f)

                                        drawRoundRect(
                                            brush = glassLensBrush,
                                            topLeft = Offset(left, top),
                                            size = Size(lensWidth, lensHeight),
                                            cornerRadius = radius,
                                            alpha = indicatorAlpha.value,
                                        )
                                        drawRoundRect(
                                            brush = glassLensStroke,
                                            topLeft = Offset(left, top),
                                            size = Size(lensWidth, lensHeight),
                                            cornerRadius = radius,
                                            alpha = indicatorAlpha.value * (if (isScrubbing) 0.9f else 0.45f),
                                            style = Stroke(width = if (isScrubbing) 1.5.dp.toPx() else 1.dp.toPx()),
                                        )
                                    }
                                },
                    ) {
                        groupedItems.forEachIndexed { index, screen ->
                            key(screen.route) {
                                AppleMusicNavigationItem(
                                    screen = screen,
                                    selected = isSelected(screen),
                                    isHoveredInScrub = index == hoveredIndex,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                    onItemClick = onItemClick,
                                    onSearchItemDoubleClick = onSearchItemDoubleClick,
                                )
                            }
                        }
                    }
                }
            }
            if (hasSearch) {
                Box(modifier = Modifier.size(NavigationBarHeight).clip(shape)) {
                    FloatingBarGlassBackground(
                        hazeState = hazeState,
                        shape = shape,
                        pureBlack = pureBlack,
                        modifier = Modifier.fillMaxSize(),
                    )
                    AppleMusicNavigationItem(
                        screen = Screens.Search,
                        selected = isSelected(Screens.Search),
                        isHoveredInScrub = false,
                        modifier = Modifier.fillMaxSize(),
                        onItemClick = onItemClick,
                        onSearchItemDoubleClick = onSearchItemDoubleClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppleMusicNavigationItem(
    screen: Screens,
    selected: Boolean,
    isHoveredInScrub: Boolean,
    modifier: Modifier,
    onItemClick: (Screens, Boolean) -> Unit,
    onSearchItemDoubleClick: (() -> Unit)?,
) {
    val animationsDisabled = LocalAnimationsDisabled.current
    val motionScheme = MaterialTheme.motionScheme
    val highlighted = selected || isHoveredInScrub
    val tint =
        animateColorAsState(
            targetValue =
                when {
                    isHoveredInScrub -> Color(0xFF7CC6FE)
                    selected -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurface
                },
            animationSpec = if (animationsDisabled) snap() else motionScheme.fastEffectsSpec(),
            label = "kordexNavItemTint",
        )
    val scale =
        animateFloatAsState(
            targetValue =
                when {
                    isHoveredInScrub -> 1.26f
                    selected -> 1.10f
                    else -> 1f
                },
            animationSpec =
                if (animationsDisabled) {
                    snap()
                } else {
                    spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium)
                },
            label = "kordexNavItemScale",
        )
    val shape = remember { RoundedCornerShape(percent = 50) }
    val onClick = rememberNavigationItemClick(screen, selected, onItemClick, onSearchItemDoubleClick)
    val title = stringResource(screen.titleId)
    Box(
        modifier =
            modifier
                .clip(shape)
                .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                .semantics { contentDescription = title },
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(
            targetState = highlighted,
            animationSpec = if (animationsDisabled) snap() else motionScheme.fastEffectsSpec(),
            label = "kordexNavItemIcon",
        ) { active ->
            Icon(
                painter = painterResource(if (active) screen.iconIdActive else screen.iconIdInactive),
                contentDescription = null,
                tint = tint.value,
                modifier =
                    Modifier
                        .size(30.dp)
                        .graphicsLayer {
                            scaleX = scale.value
                            scaleY = scale.value
                        },
            )
        }
    }
}
