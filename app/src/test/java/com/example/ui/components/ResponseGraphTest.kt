package com.example.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.example.model.EqMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResponseGraphTest {
    private val scale = GraphScale(Rect(40f, 10f, 640f, 210f), 12f)
    private val bands = EqMode.ISO_31.frequenciesHz.map { it.toFloat() }

    @Test
    fun `positions and values belong together`() {
        assertEquals(40f, scale.x(20f), 0.01f)
        assertEquals(640f, scale.x(20_000f), 0.1f)
        assertEquals(110f, scale.y(0f), 0.01f)
        assertEquals(10f, scale.y(12f), 0.01f)
        for (hz in listOf(20f, 63f, 440f, 5000f, 20_000f)) assertEquals(hz, scale.hz(scale.x(hz)), hz * 0.001f)
        for (db in listOf(-12f, -3.5f, 0f, 9f, 12f)) assertEquals(db, scale.db(scale.y(db)), 0.001f)
        assertEquals("a dot is shown on top of its zero", Offset(scale.x(1000f), scale.y(-2f)), scale.at(GraphNode(1000f, 4f, zeroDb = -6f)))
    }

    @Test
    fun `outside of the graph the values stay at its end`() {
        assertEquals(20f, scale.hz(-50f), 0.01f)
        assertEquals(20_000f, scale.hz(5000f), 1f)
        assertEquals(12f, scale.db(-50f), 0.01f)
        assertEquals(-12f, scale.db(900f), 0.01f)
    }

    @Test
    fun `the range fits what is shown`() {
        assertEquals(12f, GraphScale.rangeFor(3f))
        assertEquals(12f, GraphScale.rangeFor(12f))
        assertEquals(18f, GraphScale.rangeFor(12.5f))
        assertEquals(48f, GraphScale.rangeFor(90f))
    }

    @Test
    fun `one long step sets every band it crosses, on a straight line`() {
        val from = Offset(scale.x(20f) - 5f, scale.y(-12f))
        val to = Offset(scale.x(20_000f) + 5f, scale.y(12f))
        val changes = strokeChanges(from, to, bands, scale)
        assertEquals(bands.indices.toSet(), changes.keys)
        val values = bands.indices.map(changes::getValue)
        assertTrue("$values", values.zipWithNext().all { (a, b) -> b > a })
        val back = strokeChanges(to, from, bands, scale)
        // The band at the end of a stroke takes the height of the finger.
        for (i in bands.indices) assertEquals("the same in the other direction", values[i], back.getValue(i), 0.25f)
    }

    @Test
    fun `small steps set the same as a long one`() {
        val points = (0..60).map { Offset(scale.x(bands[5]) - 3f + it * 3f, 60f) }
        val small = points.zipWithNext().fold(mutableMapOf<Int, Float>()) { all, (a, b) -> all.apply { putAll(strokeChanges(a, b, bands, scale)) } }
        val long = strokeChanges(points.first(), points.last(), bands, scale)
        assertTrue(long.keys.size > 5 && small.keys.containsAll(long.keys))
        long.forEach { (band, db) -> assertEquals(db, small.getValue(band), 0.01f) }
    }

    @Test
    fun `bands behind the finger keep their value`() {
        val at = scale.x(bands[10])
        // Just past the band and moving away from it.
        val changes = strokeChanges(Offset(at + 2f, 50f), Offset(at + 5f, 150f / 3f), bands, scale)
        assertTrue("$changes", 10 !in changes)
        // Moving up and down there means this band.
        assertEquals(setOf(10), strokeChanges(Offset(at + 2f, 50f), Offset(at + 3f, 150f), bands, scale).keys)
    }
}
