package com.follow.clash.wrt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WrtTileGateTest {
    @Test
    fun clickAcceptedWhileRefreshing() {
        val gate = WrtTileGate()
        assertTrue(gate.tryBeginRefresh())
        assertEquals(WrtTileGate.Phase.Refreshing, gate.phase)
        // Tap must not be swallowed by an in-flight status poll.
        assertTrue(gate.tryBeginToggle())
        assertEquals(WrtTileGate.Phase.Toggling, gate.phase)
        assertFalse(gate.tryBeginRefresh())
        gate.endToggle()
        assertEquals(WrtTileGate.Phase.Idle, gate.phase)
    }

    @Test
    fun secondClickRejectedWhileToggling() {
        val gate = WrtTileGate()
        assertTrue(gate.tryBeginToggle())
        assertFalse(gate.tryBeginToggle())
        assertFalse(gate.tryBeginRefresh())
        gate.endToggle()
        assertTrue(gate.tryBeginToggle())
    }

    @Test
    fun refreshOnlyWhenIdle() {
        val gate = WrtTileGate()
        assertTrue(gate.tryBeginRefresh())
        assertFalse(gate.tryBeginRefresh())
        gate.endRefresh()
        assertTrue(gate.tryBeginRefresh())
    }

    @Test
    fun endRefreshDoesNotClearToggle() {
        val gate = WrtTileGate()
        assertTrue(gate.tryBeginRefresh())
        assertTrue(gate.tryBeginToggle())
        gate.endRefresh()
        assertEquals(WrtTileGate.Phase.Toggling, gate.phase)
        gate.endToggle()
        assertEquals(WrtTileGate.Phase.Idle, gate.phase)
    }
}
