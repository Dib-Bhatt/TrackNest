package com.tracknest.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UndoStackTest {
    @Test fun undoRedoRoundTrip() {
        val s = UndoStack<Int>()
        assertFalse(s.canUndo)
        assertNull(s.undo(0))
        s.push(1) // state was 1, edited to 2
        s.push(2) // edited to 3
        assertTrue(s.canUndo)
        assertEquals(2, s.undo(3))
        assertEquals(1, s.undo(2))
        assertNull(s.undo(1))
        assertTrue(s.canRedo)
        assertEquals(2, s.redo(1))
        assertEquals(3, s.redo(2))
        assertNull(s.redo(3))
        assertFalse(s.canRedo)
    }

    @Test fun newEditClearsRedo() {
        val s = UndoStack<Int>()
        s.push(1)
        s.undo(2)
        assertTrue(s.canRedo)
        s.push(1)
        assertFalse(s.canRedo)
    }

    @Test fun capDropsOldest() {
        val s = UndoStack<Int>(cap = 3)
        for (i in 1..5) s.push(i)
        assertEquals(5, s.undo(6))
        assertEquals(4, s.undo(5))
        assertEquals(3, s.undo(4))
        assertNull(s.undo(3)) // 1 and 2 were dropped
    }

    @Test fun clearEmptiesBoth() {
        val s = UndoStack<Int>()
        s.push(1)
        s.undo(2)
        s.clear()
        assertFalse(s.canUndo)
        assertFalse(s.canRedo)
    }
}
