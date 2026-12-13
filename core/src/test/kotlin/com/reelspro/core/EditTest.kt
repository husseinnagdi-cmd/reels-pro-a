package com.reelspro.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditTest {
    @Test fun trimClampKeepsInsideDuration() {
        assertEquals(0L to 10_000L, Trim.clamp(-500, 12_000, 10_000, movedStart = true))
    }

    @Test fun trimClampEnforcesMinLengthMovingStart() {
        assertEquals(4_500L to 5_000L, Trim.clamp(4_900, 5_000, 10_000, movedStart = true))
    }

    @Test fun trimClampEnforcesMinLengthMovingEnd() {
        assertEquals(4_000L to 4_500L, Trim.clamp(4_000, 4_100, 10_000, movedStart = false))
        // End pushed against the clip end: start yields instead.
        assertEquals(9_500L to 10_000L, Trim.clamp(9_900, 10_000, 10_000, movedStart = false))
    }

    @Test fun trimClampShortClip() {
        assertEquals(0L to 300L, Trim.clamp(0, 100, 300, movedStart = false))
    }

    @Test fun historyUndoRedo() {
        val h = EditHistory(EditState.initial(10_000))
        assertFalse(h.canUndo)
        val a = h.current.copy(trimStartMs = 1_000)
        val b = a.copy(aspect = AspectPreset.SQUARE_1_1)
        assertTrue(h.push(a))
        assertTrue(h.push(b))
        assertFalse(h.push(b)) // no-op on same state
        assertEquals(a, h.undo())
        assertEquals(EditState.initial(10_000), h.undo())
        assertNull(h.undo())
        assertEquals(a, h.redo())
        // A new push drops the redo branch.
        h.push(a.copy(pan = 0.2f))
        assertFalse(h.canRedo)
    }

    @Test fun historyCapacity() {
        val h = EditHistory(0, capacity = 3)
        (1..10).forEach { h.push(it) }
        var undos = 0
        while (h.undo() != null) undos++
        assertEquals(3, undos)
        assertEquals(7, h.current)
    }
}
