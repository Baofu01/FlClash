package com.follow.clash.wrt

/**
 * Serializes QS tile work so background status refresh never swallows a tap.
 * Toggle always preempts refresh; a second toggle while one runs is rejected.
 */
class WrtTileGate {
    enum class Phase { Idle, Refreshing, Toggling }

    @Volatile
    var phase: Phase = Phase.Idle
        private set

    /** @return true if this call owns the toggle slot. */
    @Synchronized
    fun tryBeginToggle(): Boolean {
        if (phase == Phase.Toggling) return false
        phase = Phase.Toggling
        return true
    }

    /** @return true if this call owns the refresh slot. */
    @Synchronized
    fun tryBeginRefresh(): Boolean {
        if (phase != Phase.Idle) return false
        phase = Phase.Refreshing
        return true
    }

    @Synchronized
    fun endToggle() {
        if (phase == Phase.Toggling) phase = Phase.Idle
    }

    @Synchronized
    fun endRefresh() {
        if (phase == Phase.Refreshing) phase = Phase.Idle
    }

    val isToggling: Boolean
        get() = phase == Phase.Toggling
}
