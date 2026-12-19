package com.pocketllm.api.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketllm.api.R
import com.pocketllm.api.system.QrMatrix
import com.pocketllm.api.ui.theme.PocketMonoStyle
import com.pocketllm.api.ui.theme.PocketMetricStyle
import kotlinx.coroutines.delay
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * PocketLLM's Material 3 Expressive (M3E) building blocks.
 *
 * These components assume they are rendered inside `PocketLlmTheme` from
 * `com.pocketllm.api.ui.theme`: they read [MaterialTheme] color roles, the 10→36 dp expressive
 * shape scale, the 2026 type scale and [PocketMonoStyle] for technical text. Where a richer
 * moment is warranted they also pull expressive M3E shapes (cookie / pill), motion primitives and
 * the loading / wavy-progress indicators from `androidx.compose.material3:1.5.0`.
 *
 * All composables are stateless (or own nothing beyond transient UI state such as the copy
 * confirmation), so screens can drive them directly from their ViewModel-backed state.
 */

// ---------------------------------------------------------------------------------------------
// Status badge
// ---------------------------------------------------------------------------------------------

/**
 * A compact status pill that springs between an "off" chip and an "on" pill.
 *
 * When [isActive] flips, the container and content colors animate with a calm spring, the corner
 * radius morphs from a 29 % rounded chip to a 50 % pill with a light bouncy spring, and the leading
 * dot starts a soft breathing pulse. The content color is chosen from [activeColor]'s luminance so
 * any accent (cyan, emerald, error red…) stays legible on the badge.
 *
 * @param label short human-readable state, e.g. "Running", "Listening", "Idle".
 * @param isActive whether the state is live. Drives colors, shape and dot animation.
 * @param activeColor accent used when active; typically a brand accent or `colorScheme.primary`.
 */
@Composable
fun ExpressiveStatusBadge(
    label: String,
    isActive: Boolean,
    activeColor: Color,
    modifier: Modifier = Modifier,
) {
    val inactiveContainer = MaterialTheme.colorScheme.surfaceContainerHigh
    val inactiveContent = MaterialTheme.colorScheme.onSurfaceVariant
    val activeContent = if (activeColor.luminance() > 0.45f) Color(0xFF07101C) else Color.White

    val containerColor by animateColorAsState(
        targetValue = if (isActive) activeColor else inactiveContainer,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "badgeContainerColor",
    )
    val contentColor by animateColorAsState(
        targetValue = if (isActive) activeContent else inactiveContent,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "badgeContentColor",
    )
    val outlineColor by animateColorAsState(
        targetValue = if (isActive) activeColor else MaterialTheme.colorScheme.outlineVariant,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "badgeOutlineColor",
    )

    // Shape morph: 29 % (soft chip) → 50 % (full pill) with a light overshoot.
    val shapeProgress by animateFloatAsState(
        targetValue = if (isActive) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "badgeShapeMorph",
    )
    val badgeShape = RoundedCornerShape(
        percent = (29f + 21f * shapeProgress.coerceIn(0f, 1f)).roundToInt(),
    )

    // The breathing dot only ticks while the badge is live.
    val dotAlpha = if (isActive) {
        val transition = rememberInfiniteTransition(label = "badgePulse")
        val pulse by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "badgePulseAlpha",
        )
        pulse
    } else {
        0.55f
    }
    val stateDesc = stringResource(if (isActive) R.string.state_active else R.string.state_inactive)

    Row(
        modifier = modifier
            .clip(badgeShape)
            .background(containerColor)
            .border(BorderStroke(1.dp, outlineColor), badgeShape)
            .semantics { stateDescription = stateDesc }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(contentColor.copy(alpha = dotAlpha)),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = contentColor,
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Metric tile
// ---------------------------------------------------------------------------------------------

/**
 * A hero metric card: title + live value + optional supporting line, with an M3E cookie-shaped
 * icon medallion.
 *
 * The tile is intentionally flat and saturated (no shadow) so it reads as a colored surface on
 * the carbon / porcelain background. Colors are caller-supplied so a dashboard can assign one
 * distinct tonal container per metric (cyan for throughput, ultraviolet for context, emerald for
 * memory, …) while keeping text contrast under the caller's control.
 *
 * @param title what the number measures, e.g. "Generation speed".
 * @param value the metric itself, e.g. "38.4 tok/s". Rendered with tabular figures.
 * @param subtitle optional context, e.g. "last 60 s average".
 * @param icon leading icon placed inside the expressive shape medallion.
 * @param containerColor card fill; pass a M3E tonal container or a brand accent.
 * @param contentColor text and icon color on [containerColor].
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExpressiveMetricTile(
    title: String,
    value: String,
    subtitle: String? = null,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    // A nine-sided "cookie" gives each tile a playful M3E silhouette within the 28 dp card.
    val medallionShape = MaterialShapes.Cookie9Sided.toShape()

    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, contentColor.copy(alpha = 0.10f)),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(medallionShape)
                        .background(contentColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = contentColor.copy(alpha = 0.82f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = value,
                style = PocketMetricStyle,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = 11.sp,
                    maxFontSize = 22.sp,
                    stepSize = 0.5.sp,
                ),
                overflow = TextOverflow.Ellipsis,
            )

            if (subtitle != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.72f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Section header
// ---------------------------------------------------------------------------------------------

/**
 * Expressive section header with a primary-colored "pill" tick, a bold title, an optional
 * supporting subtitle and an arbitrary trailing slot (a TextButton, filter chip, count badge…).
 *
 * The subtitle is indented to align with the title text rather than with the accent tick, so the
 * two lines form a clean optical edge.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExpressiveSectionHeader(
    title: String,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val tickShape = MaterialShapes.Pill.toShape()

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .width(5.dp)
                        .height(21.dp)
                        .clip(tickShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 15.dp),
                )
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(12.dp))
            trailing()
        }
    }
}

// ---------------------------------------------------------------------------------------------
// QR code canvas
// ---------------------------------------------------------------------------------------------

/** Fixed QR palette: always dark modules on a light, slightly cool "paper" for reliably scannable codes. */
private object QrPalette {
    val Paper: Color = Color(0xFFF7FBFF)
    val Module: Color = Color(0xFF050B14)
}

private data class FinderOrigin(val x: Int, val y: Int)

private fun isFinderPattern(matrix: QrMatrix, originX: Int, originY: Int): Boolean {
    val n = matrix.size
    if (originX < 0 || originY < 0 || originX + 7 > n || originY + 7 > n) return false
    for (dy in 0 until 7) {
        for (dx in 0 until 7) {
            val isOuterRing = dx == 0 || dx == 6 || dy == 0 || dy == 6
            val isCenter = dx in 2..4 && dy in 2..4
            val expectedDark = isOuterRing || isCenter
            if (matrix.isDark(originX + dx, originY + dy) != expectedDark) return false
        }
    }
    return true
}

/**
 * Renders a [QrMatrix] as a crisp, dark-on-light QR code inside a 28 dp M3E card.
 *
 * The generator's matrix already includes its quiet zone, so the whole matrix is drawn and the
 * card only adds a small 10 dp breathing margin around it. Modules are drawn as subtly rounded
 * squares on a pixel-aligned grid, and the three 7×7 finder patterns are rendered as rounded
 * "eyes" (outer ring, light ring, rounded center) when they are detected in the layout — a
 * stylized touch that keeps the code scannable. If detection fails the code falls back to plain
 * square modules, so it always remains a faithful QR rendering.
 *
 * The card is always light (even in dark theme) because scanners need the high-contrast
 * dark-on-light polarity; it complements the carbon dark surfaces as a bright "physical" tile.
 *
 * @param matrix module grid from `com.pocketllm.api.system.QrGenerator`; must be square.
 * @param modifier applied to the square card. An `aspectRatio(1f)` constraint is appended so the
 * card stays square, then the QR is centered inside it.
 */
@Composable
fun QrCodeCanvas(
    matrix: QrMatrix,
    modifier: Modifier = Modifier,
) {
    val qrCd = stringResource(R.string.cd_qr_code)
    Surface(
        modifier = modifier.aspectRatio(1f),
        shape = MaterialTheme.shapes.large,
        color = QrPalette.Paper,
        contentColor = QrPalette.Module,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.60f)),
        shadowElevation = 2.dp,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp)
                .semantics { contentDescription = qrCd },
        ) {
            drawRect(color = QrPalette.Paper, size = size)

            val matrixSize = matrix.size
            if (matrixSize <= 0) return@Canvas

            // Pixel-snap the module grid so every module edge lands on whole pixels.
            val cell = floor(size.minDimension / matrixSize)
            if (cell <= 0f) return@Canvas
            val grid = cell * matrixSize
            val originX = floor((size.width - grid) / 2f)
            val originY = floor((size.height - grid) / 2f)

            fun cellLeft(index: Int): Float = originX + index * cell
            fun cellTop(index: Int): Float = originY + index * cell

            // Locate the three finder patterns from the dark-module bounding box. Using the
            // bounds (rather than hard-coded corner offsets) keeps this correct whatever quiet
            // zone size the matrix includes.
            var minX = matrixSize
            var maxX = -1
            var minY = matrixSize
            var maxY = -1
            for (y in 0 until matrixSize) {
                for (x in 0 until matrixSize) {
                    if (matrix.isDark(x, y)) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }

            val finderOrigins = if (maxX >= 0) {
                listOfNotNull(
                    FinderOrigin(minX, minY).takeIf { isFinderPattern(matrix, it.x, it.y) },
                    FinderOrigin(maxX - 6, minY).takeIf { isFinderPattern(matrix, it.x, it.y) },
                    FinderOrigin(minX, maxY - 6).takeIf { isFinderPattern(matrix, it.x, it.y) },
                ).distinct()
            } else {
                emptyList()
            }
            val useStylizedFinders = finderOrigins.size == 3

            // Base layer: every dark module outside the three finder eyes, as softly rounded cells.
            val moduleCorner = CornerRadius(cell * 0.24f, cell * 0.24f)
            for (y in 0 until matrixSize) {
                for (x in 0 until matrixSize) {
                    if (!matrix.isDark(x, y)) continue
                    val insideFinderEye = useStylizedFinders && finderOrigins.any { origin ->
                        x in origin.x until origin.x + 7 && y in origin.y until origin.y + 7
                    }
                    if (insideFinderEye) continue
                    drawRoundRect(
                        color = QrPalette.Module,
                        topLeft = Offset(cellLeft(x), cellTop(y)),
                        size = Size(cell, cell),
                        cornerRadius = moduleCorner,
                    )
                }
            }

            if (useStylizedFinders) {
                finderOrigins.forEach { origin ->
                    // Outer 7×7 ring with generously rounded corners.
                    drawRoundRect(
                        color = QrPalette.Module,
                        topLeft = Offset(cellLeft(origin.x), cellTop(origin.y)),
                        size = Size(cell * 7f, cell * 7f),
                        cornerRadius = CornerRadius(cell * 1.9f, cell * 1.9f),
                    )
                    // 5×5 quiet ring (cut-out back to paper).
                    drawRoundRect(
                        color = QrPalette.Paper,
                        topLeft = Offset(cellLeft(origin.x + 1), cellTop(origin.y + 1)),
                        size = Size(cell * 5f, cell * 5f),
                        cornerRadius = CornerRadius(cell * 1.25f, cell * 1.25f),
                    )
                    // 3×3 pupil.
                    drawRoundRect(
                        color = QrPalette.Module,
                        topLeft = Offset(cellLeft(origin.x + 2), cellTop(origin.y + 2)),
                        size = Size(cell * 3f, cell * 3f),
                        cornerRadius = CornerRadius(cell * 0.95f, cell * 0.95f),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Copyable snippet card
// ---------------------------------------------------------------------------------------------

/** Fixed "code well" palette so snippets stay editor-like in both light and dark themes. */
private object SnippetPalette {
    val Well: Color = Color(0xFF060D18)
    val WellBorder: Color = Color(0xFF1C2E47)
    val Text: Color = Color(0xFFE3F1FF)
}

/**
 * A card for a URL, curl command, endpoint or code snippet with a horizontally scrollable
 * monospace well and an M3E pill "Copy" button.
 *
 * The button swaps its icon and label to a check mark for 1.6 s after a tap, giving immediate
 * confirmation even when the callback is fire-and-forget. The code well never wraps lines, so
 * long commands remain copy-accurate and scroll horizontally with a fingertip.
 *
 * @param title label above the code well, e.g. "Base URL" or "curl example".
 * @param code exact text to display and hand to [onCopy].
 * @param onCopy invoked with [code] when the pill button is tapped.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CopyableSnippetCard(
    title: String,
    code: String,
    onCopy: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var copied by remember(code) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_600)
            copied = false
        }
    }

    val cardShape = MaterialTheme.shapes.large
    val wellShape = RoundedCornerShape(16.dp)
    val codeWellScroll = rememberScrollState()

    Surface(
        modifier = modifier,
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                FilledTonalButton(
                    onClick = {
                        onCopy(code)
                        copied = true
                    },
                    shape = MaterialShapes.Pill.toShape(),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                ) {
                    Crossfade(
                        targetState = copied,
                        animationSpec = tween(durationMillis = 180),
                        label = "copyButtonState",
                    ) { isCopied ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = if (isCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(if (isCopied) R.string.action_copied else R.string.action_copy),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Editor-like code well. `softWrap = false` + horizontalScroll keeps long lines intact.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(wellShape)
                    .background(SnippetPalette.Well)
                    .border(BorderStroke(1.dp, SnippetPalette.WellBorder), wellShape),
            ) {
                Box(
                    modifier = Modifier
                        .horizontalScroll(codeWellScroll)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = code,
                        style = PocketMonoStyle,
                        color = SnippetPalette.Text,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Wavy download / progress bar
// ---------------------------------------------------------------------------------------------

/**
 * A labelled M3E wavy progress bar. Pass a `0f..1f` [progress] for a determinate bar, or `null`
 * for the living indeterminate wave while a download size is being resolved.
 *
 * A percentage readout in [PocketMonoStyle] appears on the right for determinate progress; the
 * bar itself animates progress changes using M3E's built-in wave animation.
 *
 * @param progress download completion in `0f..1f`, or `null` for indeterminate.
 * @param label human-readable task label shown above the wave.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExpressiveWavyDownloadBar(
    progress: Float?,
    label: String,
    modifier: Modifier = Modifier,
) {
    val clampedProgress = progress?.coerceIn(0f, 1f)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (clampedProgress != null) {
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = "${(clampedProgress * 100f).roundToInt()}%",
                    style = PocketMonoStyle,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (clampedProgress != null) {
            LinearWavyProgressIndicator(
                progress = { clampedProgress },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            )
        } else {
            LinearWavyProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Morphing loader
// ---------------------------------------------------------------------------------------------

/**
 * An M3E "contained" loading indicator: a tonal rounded container inside which the active shape
 * continuously morphs, paired with a short label. Use it for first-load states, model warm-up
 * banners and blocking operations where a spinner would feel out of date.
 *
 * The indicator owns its animation; this composable simply places it in a row with the label and
 * tints it from the current theme's primary container roles.
 *
 * @param label short description of what is happening, e.g. "Loading models…".
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExpressiveMorphingLoader(
    label: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ContainedLoadingIndicator(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            indicatorColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}
