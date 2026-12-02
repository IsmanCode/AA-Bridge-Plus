package dev.caraalink.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for SplitLayout's layout math and drag simulation.
 * No Android context needed — all tested functions live in SplitLayout.Companion.
 *
 * These cover the three things that must be correct for the feature to work:
 *   1. Panel sizing — both panels together = total minus divider
 *   2. Clamp — ratio never goes outside [0.2, 0.8]
 *   3. Drag — moving the divider updates the ratio by the right amount
 */
class SplitLayoutTest {

    private val DIVIDER = 20

    // ── panel sizing ─────────────────────────────────────────────────────────

    @Test
    fun `left panel is 60 percent of usable width by default`() {
        // (1920 - 20) * 0.6 = 1900 * 0.6 = 1140
        assertEquals(1140, SplitLayout.leftWidth(1920, DIVIDER, 0.6f))
    }

    @Test
    fun `right panel gets remaining width`() {
        // 1920 - 20 - 1140 = 760
        assertEquals(760, SplitLayout.rightWidth(1920, DIVIDER, 0.6f))
    }

    @Test
    fun `left plus right equals total minus divider for any ratio`() {
        val total = 1920
        for (ratioTenths in 2..8) {
            val ratio = ratioTenths / 10f
            val lw = SplitLayout.leftWidth(total, DIVIDER, ratio)
            val rw = SplitLayout.rightWidth(total, DIVIDER, ratio)
            assertEquals("ratio=$ratio: lw+rw should equal total-divider", total - DIVIDER, lw + rw)
        }
    }

    @Test
    fun `portrait screen (720x1280) also sizes correctly`() {
        // (720 - 20) * 0.5 = 350
        assertEquals(350, SplitLayout.leftWidth(720, DIVIDER, 0.5f))
        assertEquals(350, SplitLayout.rightWidth(720, DIVIDER, 0.5f))
    }

    // ── clamp ────────────────────────────────────────────────────────────────

    @Test
    fun `ratio below 0_1 is display-clamped to 0_1`() {
        // (1920 - 20) * 0.1 = 190
        assertEquals(190, SplitLayout.leftWidth(1920, DIVIDER, 0.0f))
        assertEquals(190, SplitLayout.leftWidth(1920, DIVIDER, -1.0f))
    }

    @Test
    fun `ratio above 0_9 is display-clamped to 0_9`() {
        // (1920 - 20) * 0.9 = 1710
        assertEquals(1710, SplitLayout.leftWidth(1920, DIVIDER, 1.0f))
        assertEquals(1710, SplitLayout.leftWidth(1920, DIVIDER, 99f))
    }

    @Test
    fun `clamp leaves minimum panel widths viable on 800px screen`() {
        val total = 800
        // At the minimum ratio (clamped 0.0 → 0.1): left=10%, right=90%
        val lwMin = SplitLayout.leftWidth(total, DIVIDER, 0.0f)
        val rwMin = SplitLayout.rightWidth(total, DIVIDER, 0.0f)
        assertTrue("left panel must be positive at min ratio", lwMin > 0)
        assertTrue("right panel must be positive at min ratio", rwMin > 0)
        assertEquals(total - DIVIDER, lwMin + rwMin)

        // At the maximum ratio (clamped 1.0 → 0.9): left=90%, right=10%
        val lwMax = SplitLayout.leftWidth(total, DIVIDER, 1.0f)
        val rwMax = SplitLayout.rightWidth(total, DIVIDER, 1.0f)
        assertTrue("left panel must be positive at max ratio", lwMax > 0)
        assertTrue("right panel must be positive at max ratio", rwMax > 0)
        assertEquals(total - DIVIDER, lwMax + rwMax)
    }

    // ── collapse detection ───────────────────────────────────────────────────

    @Test
    fun `isCollapsing returns true when ratio below threshold`() {
        assertTrue(SplitLayout.isCollapsing(0.05f))
        assertTrue(SplitLayout.isCollapsing(0.0f))
        assertTrue(SplitLayout.isCollapsing(0.09f))
    }

    @Test
    fun `isCollapsing returns true when right side below threshold`() {
        assertTrue(SplitLayout.isCollapsing(0.91f))
        assertTrue(SplitLayout.isCollapsing(1.0f))
        assertTrue(SplitLayout.isCollapsing(0.95f))
    }

    @Test
    fun `isCollapsing returns false for normal ratios`() {
        assertFalse(SplitLayout.isCollapsing(0.1f))
        assertFalse(SplitLayout.isCollapsing(0.5f))
        assertFalse(SplitLayout.isCollapsing(0.9f))
        assertFalse(SplitLayout.isCollapsing(0.6f))
    }

    // ── drag simulation ──────────────────────────────────────────────────────

    @Test
    fun `dragging 190px right on 1920px screen increases ratio by ~0_1`() {
        val start = 0.6f
        // usable = 1920 - 20 = 1900; delta/usable = 190/1900 = 0.1
        val result = SplitLayout.applyDrag(start, 190f, 1920, DIVIDER)
        assertEquals(0.70f, result, 0.001f)
    }

    @Test
    fun `dragging left decreases ratio`() {
        val result = SplitLayout.applyDrag(0.6f, -190f, 1920, DIVIDER)
        assertEquals(0.50f, result, 0.001f)
    }

    @Test
    fun `drag is clamped at 1_0 when it would exceed total width`() {
        val result = SplitLayout.applyDrag(0.75f, 10_000f, 1920, DIVIDER)
        assertEquals(1.0f, result, 0.001f)
    }

    @Test
    fun `drag is clamped at 0_0 when it would go below zero`() {
        val result = SplitLayout.applyDrag(0.25f, -10_000f, 1920, DIVIDER)
        assertEquals(0.0f, result, 0.001f)
    }

    @Test
    fun `drag into collapse zone triggers isCollapsing`() {
        // 0.6 - 1000/1900 ≈ 0.6 - 0.526 = 0.074 — clearly below the 0.1 threshold
        val result = SplitLayout.applyDrag(0.6f, -1000f, 1920, DIVIDER)
        assertTrue("ratio in collapse zone should trigger isCollapsing", SplitLayout.isCollapsing(result))
    }

    @Test
    fun `zero drag leaves ratio unchanged`() {
        val start = 0.65f
        assertEquals(start, SplitLayout.applyDrag(start, 0f, 1920, DIVIDER), 0.001f)
    }

    @Test
    fun `panel widths update consistently after drag`() {
        val total = 1920
        val start = 0.6f
        val newRatio = SplitLayout.applyDrag(start, 190f, total, DIVIDER)   // → ~0.70
        val lw = SplitLayout.leftWidth(total, DIVIDER, newRatio)
        val rw = SplitLayout.rightWidth(total, DIVIDER, newRatio)
        assertEquals(total - DIVIDER, lw + rw)
        assertTrue("left panel should be wider after dragging right", lw > SplitLayout.leftWidth(total, DIVIDER, start))
        assertTrue("right panel should be narrower after dragging right", rw < SplitLayout.rightWidth(total, DIVIDER, start))
    }
}
