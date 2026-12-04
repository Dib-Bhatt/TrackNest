package com.tracknest.app

/** Snapshot undo/redo: push the state *before* an edit; undo/redo swap [current] with the stored one. */
class UndoStack<T>(private val cap: Int = 50) {
    private val undoList = ArrayDeque<T>()
    private val redoList = ArrayDeque<T>()

    val canUndo get() = undoList.isNotEmpty()
    val canRedo get() = redoList.isNotEmpty()

    fun push(before: T) {
        undoList.addLast(before)
        if (undoList.size > cap) undoList.removeFirst()
        redoList.clear()
    }

    fun undo(current: T): T? {
        val prev = undoList.removeLastOrNull() ?: return null
        redoList.addLast(current)
        return prev
    }

    fun redo(current: T): T? {
        val next = redoList.removeLastOrNull() ?: return null
        undoList.addLast(current)
        return next
    }

    fun clear() { undoList.clear(); redoList.clear() }
}
