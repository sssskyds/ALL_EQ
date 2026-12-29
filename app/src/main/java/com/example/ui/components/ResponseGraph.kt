package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.example.audio.dsp.ToneCurve
import com.example.model.EqBands
import com.example.model.formatFrequencyShort
import com.example.ui.theme.ViperAmber
import com.example.ui.theme.ViperCyan
import com.example.ui.theme.ViperEmerald
import com.example.ui.theme.ViperHairline
import com.example.ui.theme.ViperInkMuted
import com.example.ui.theme.ViperInkPrimary
import com.example.ui.theme.ViperInkSecondary
import com.example.ui.theme.ViperSlot
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** A slider or a filter, shown as a dot [db] above [zeroDb]. */
data class GraphNode(val hz: Float, val db: Float, val enabled: Boolean = true, val zeroDb: Float = 0f)

/** Converts between the screen and frequency and gain. The frequency axis runs from 20 Hz to 20 kHz, in octaves. */
internal class GraphScale(val area: Rect, val rangeDb: Float) {
    fun x(hz: Float): Float = area.left + (ln(hz.coerceIn(MIN_HZ, MAX_HZ) / MIN_HZ) / SPAN) * area.width
    fun y(db: Float): Float = area.top + area.height / 2f * (1f - (db / rangeDb).coerceIn(-1f, 1f))
    fun hz(x: Float): Float = MIN_HZ * (MAX_HZ / MIN_HZ).pow(((x - area.left) / area.width).coerceIn(0f, 1f))
    fun db(y: Float): Float = rangeDb * (1f - 2f * ((y - area.top) / area.height).coerceIn(0f, 1f))
    fun at(node: GraphNode) = Offset(x(node.hz), y(node.zeroDb + node.db))

    companion object {
        const val MIN_HZ = 20f
        const val MAX_HZ = 20_000f
        private val SPAN = ln(MAX_HZ / MIN_HZ)
        private val RANGES = floatArrayOf(12f, 18f, 24f, 36f, 48f)

        /** The smallest range that shows everything. */
        fun rangeFor(highest: Float): Float = RANGES.firstOrNull { highest <= it } ?: RANGES.last()
    }
}

/** The curve inside its frame. The space for the numbers around it grows with the text size of the phone. */
internal fun Density.plotArea(size: Size) = Rect(
    left = 14.dp.toPx() + 21.sp.toPx(),
    top = 4.dp.toPx() + 8.sp.toPx(),
    right = size.width - 12.dp.toPx(),
    bottom = size.height - 6.dp.toPx() - 16.sp.toPx()
)

/**
 * What a stroke of the finger does to the sliders. Those it passes take the height where the stroke crosses them, so
 * none is skipped however fast the finger moves. The nearest one ahead follows the finger until it is crossed.
 */
internal fun strokeChanges(from: Offset, to: Offset, bandsHz: List<Float>, scale: GraphScale): Map<Int, Float> {
    val changes = LinkedHashMap<Int, Float>()
    fun set(band: Int, y: Float) {
        changes[band] = scale.db(y).coerceIn(EqBands.MIN_DB, EqBands.MAX_DB)
    }
    val left = min(from.x, to.x)
    val right = max(from.x, to.x)
    var nearest = 0
    bandsHz.forEachIndexed { i, hz ->
        val x = scale.x(hz)
        if (right > left && x in left..right) set(i, from.y + (to.y - from.y) * (x - from.x) / (to.x - from.x))
        if (abs(x - to.x) < abs(scale.x(bandsHz[nearest]) - to.x)) nearest = i
    }
    val x = scale.x(bandsHz[nearest])
    val isAhead = abs(x - to.x) <= abs(x - from.x)
    val movesVertically = abs(to.y - from.y) > abs(to.x - from.x)
    if (isAhead || movesVertically) set(nearest, to.y)
    return changes
}

/**
 * Shows what the sound goes through: the bright line is the equalizer together with all effects, the thin one the
 * equalizer alone.
 *
 * Swiping sideways draws the curve; up and down scrolls the screen as everywhere else. With [onMoveNode] the dots are
 * free filters instead: the selected one can be moved in any direction.
 */
@Composable
fun ResponseGraph(
    curve: ToneCurve,
    nodes: List<GraphNode>,
    active: Boolean,
    /** Read while drawing only, so that new values do not rebuild the screen. */
    spectrum: () -> List<Float>,
    modifier: Modifier = Modifier,
    selectedNode: Int = -1,
    onDraw: (Map<Int, Float>) -> Unit = {},
    onSelectNode: (Int) -> Unit = {},
    onMoveNode: ((index: Int, hz: Float, db: Float) -> Unit)? = null
) {
    val total = remember(curve) { FloatArray(ToneCurve.GRID.size) { curve.db(ToneCurve.GRID[it]).toFloat() } }
    val highest = max(total.maxOf { abs(it) }, nodes.maxOfOrNull { abs(it.zeroDb + it.db) } ?: 0f)
    // The scale must not change under the finger.
    var heldRange by remember { mutableStateOf<Float?>(null) }
    val range = heldRange ?: GraphScale.rangeFor(highest)
    val free = onMoveNode != null

    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = ViperInkMuted)
    val currentNodes by rememberUpdatedState(nodes)
    val currentSelected by rememberUpdatedState(selectedNode)
    val currentRange by rememberUpdatedState(range)
    val draw by rememberUpdatedState(onDraw)
    val select by rememberUpdatedState(onSelectNode)
    val move by rememberUpdatedState(onMoveNode)

    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(190.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.verticalGradient(listOf(ViperSlot, Color(0xFF10151C))))
            .border(1.dp, ViperHairline, RoundedCornerShape(16.dp))
            .testTag("eq_curve_canvas")
            .semantics { contentDescription = describe(curve) }
            .pointerInput(free) {
                awaitEachGesture {
                    // A touch that stops the scrolling screen is taken already and is not meant for the curve.
                    val down = awaitFirstDown()
                    val scale = GraphScale(plotArea(size.toSize()), currentRange)
                    try {
                        if (free) moveNodes(down, scale, { currentNodes }, currentSelected, { heldRange = it }, select) { i, hz, db -> move?.invoke(i, hz, db) }
                        else {
                            val bands = currentNodes.map { it.hz }
                            stroke(down, onStart = { heldRange = scale.rangeDb }) { from, to -> draw(strokeChanges(from, to, bands, scale)) }
                        }
                    } finally {
                        heldRange = null
                    }
                }
            }
            .drawWithCache {
                val area = plotArea(size)
                val scale = GraphScale(area, range)
                val totalPath = Path().apply {
                    total.forEachIndexed { i, db ->
                        val x = scale.x(ToneCurve.GRID[i].toFloat())
                        if (i == 0) moveTo(x, scale.y(db)) else lineTo(x, scale.y(db))
                    }
                }
                val fill = Path().apply {
                    addPath(totalPath)
                    lineTo(area.right, scale.y(0f))
                    lineTo(area.left, scale.y(0f))
                    close()
                }
                val nodePath = if (free || nodes.isEmpty()) null else Path().apply {
                    nodes.forEachIndexed { i, n -> scale.at(n).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
                }
                val line = Brush.horizontalGradient(if (active) listOf(ViperAmber, ViperEmerald, ViperCyan) else listOf(ViperInkMuted, ViperInkMuted))
                val shade = Brush.verticalGradient(
                    listOf(ViperEmerald.copy(alpha = if (active) 0.26f else 0.05f), Color.Transparent, ViperCyan.copy(alpha = if (active) 0.18f else 0.04f))
                )
                val dashes = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                val step = range / 2f
                val gridDb = listOf(range, step, 0f, -step, -range)
                val dbLabels = gridDb.map { measurer.measure(String.format(Locale.US, if (it > 0) "+%.0f" else "%.0f", it), labelStyle) }
                val hzLabels = LABELS_HZ.map { it to measurer.measure(formatFrequencyShort(it), labelStyle) }
                val gridHz = listOf(50, 100, 200, 500, 1000, 2000, 5000, 10_000)
                val small = nodes.size > 15
                val dot = (if (small) 3.5.dp else 5.dp).toPx()

                onDrawBehind {
                    gridDb.forEachIndexed { i, db ->
                        val y = scale.y(db)
                        val text = dbLabels[i]
                        drawText(text, topLeft = Offset(area.left - 6.dp.toPx() - text.size.width, y - text.size.height / 2f))
                        val from = Offset(area.left, y)
                        if (db == 0f) drawLine(ViperInkMuted.copy(alpha = 0.6f), from, Offset(area.right, y), 1.4f)
                        else drawLine(ViperHairline, from, Offset(area.right, y), 1f, pathEffect = dashes)
                    }
                    gridHz.forEach { hz ->
                        val x = scale.x(hz.toFloat())
                        drawLine(ViperHairline.copy(alpha = 0.55f), Offset(x, area.top), Offset(x, area.bottom), 1f)
                    }
                    hzLabels.forEach { (hz, text) ->
                        drawText(text, topLeft = Offset(scale.x(hz.toFloat()) - text.size.width / 2f, area.bottom + 4.dp.toPx()))
                    }

                    val bars = spectrum()
                    if (bars.isNotEmpty()) {
                        val slot = area.width / bars.size
                        val barWidth = max(3f, slot * 0.62f)
                        val barBrush = Brush.verticalGradient(listOf(ViperAmber.copy(alpha = 0.34f), ViperEmerald.copy(alpha = 0.10f)))
                        bars.forEachIndexed { i, level ->
                            if (level > 0.02f) {
                                val h = (area.height * 0.9f * level).coerceIn(3f, area.height)
                                drawRoundRect(barBrush, Offset(area.left + i * slot + (slot - barWidth) / 2f, area.bottom - h), Size(barWidth, h), CornerRadius(3f, 3f))
                            }
                        }
                    }

                    drawPath(fill, shade)
                    if (nodePath != null) drawPath(nodePath, ViperInkSecondary.copy(alpha = 0.55f), style = Stroke(1.2.dp.toPx(), pathEffect = dashes))
                    drawPath(totalPath, line, style = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

                    nodes.forEachIndexed { i, n ->
                        val at = scale.at(n)
                        val color = when {
                            !active || !n.enabled -> ViperInkMuted
                            n.db > 0.25f -> ViperEmerald
                            n.db < -0.25f -> ViperCyan
                            else -> ViperInkSecondary
                        }
                        if (i == selectedNode) {
                            drawCircle(color.copy(alpha = 0.22f), dot * 2.6f, at)
                            drawCircle(ViperInkPrimary, dot * 1.5f, at)
                        } else drawCircle(color.copy(alpha = 0.25f), dot * 1.7f, at)
                        drawCircle(color, dot, at)
                    }
                }
            }
    )
}

private val LABELS_HZ = listOf(50, 200, 1000, 5000)

/** Follows the finger if it starts sideways. Otherwise the screen scrolls. */
@OptIn(ExperimentalComposeUiApi::class)
private suspend fun AwaitPointerEventScope.stroke(down: PointerInputChange, onStart: () -> Unit, onStroke: (from: Offset, to: Offset) -> Unit) {
    val start = awaitTouchSlopOrCancellation(down.id) { change, over -> if (abs(over.x) > abs(over.y)) change.consume() } ?: return
    onStart()
    var last = down.position
    fun follow(to: Offset) {
        onStroke(last, to)
        last = to
    }
    follow(start.position)
    drag(start.id) { change ->
        // Android combines quick movements into one event and keeps the places in between.
        change.historical.forEach { follow(it.position) }
        follow(change.position)
        change.consume()
    }
}

/** A tap selects a filter. The selected one, or any one that is pulled sideways, follows the finger. */
private suspend fun AwaitPointerEventScope.moveNodes(
    down: PointerInputChange,
    scale: GraphScale,
    nodes: () -> List<GraphNode>,
    selected: Int,
    onHold: (rangeDb: Float) -> Unit,
    onSelect: (Int) -> Unit,
    onMove: (index: Int, hz: Float, db: Float) -> Unit
) {
    val reach = 28.dp.toPx()
    fun distance(node: GraphNode) = (scale.at(node) - down.position).getDistance()
    val near = nodes().withIndex().filter { distance(it.value) < reach }
    val hit = near.firstOrNull { it.index == selected } ?: near.minByOrNull { distance(it.value) } ?: return
    val index = hit.index
    val pointer = if (index == selected) down.id else {
        val start = awaitTouchSlopOrCancellation(down.id) { change, over -> if (abs(over.x) > abs(over.y)) change.consume() }
        if (start == null) {
            // Lifted without moving. If the screen has scrolled instead, the touch was not meant for the filter.
            val last = currentEvent.changes.firstOrNull { it.id == down.id }
            if (last != null && !last.pressed && !last.isConsumed && (last.position - down.position).getDistance() < viewConfiguration.touchSlop) onSelect(index)
            return
        }
        onSelect(index)
        start.id
    }
    onHold(scale.rangeDb)
    // The filter keeps its distance to the finger, so that touching it does not move it.
    val offset = scale.at(hit.value) - down.position
    drag(pointer) { change ->
        val to = change.position + offset
        onMove(index, scale.hz(to.x), scale.db(to.y) - hit.value.zeroDb)
        change.consume()
    }
}

/** For people who cannot see the graph. */
private fun describe(curve: ToneCurve): String = "Frequency response with all effects. " +
    listOf(60, 250, 1000, 4000, 12_000).joinToString { hz ->
        val name = if (hz < 1000) "$hz hertz" else "${hz / 1000} kilohertz"
        "$name ${String.format(Locale.US, "%+.0f", curve.db(hz.toDouble())).replace("-0", "0").replace("+0", "0")} decibels"
    }
