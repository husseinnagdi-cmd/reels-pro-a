package com.reelspro.core

/** Simple undo / redo stack. Push committed states only (e.g. at the end of a drag). */
class EditHistory<T>(initial: T, private val capacity: Int = 100) {
    private val undoStack = ArrayDeque<T>()
    private val redoStack = ArrayDeque<T>()

    var current: T = initial
        private set

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** Records [state] as the new current state. Returns false when nothing changed. */
    fun push(state: T): Boolean {
        if (state == current) return false
        undoStack.addLast(current)
        while (undoStack.size > capacity) undoStack.removeFirst()
        current = state
        redoStack.clear()
        return true
    }

    fun undo(): T? {
        val previous = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(current)
        current = previous
        return previous
    }

    fun redo(): T? {
        val next = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(current)
        current = next
        return next
    }

    /** Replaces everything, e.g. after loading a project. */
    fun reset(state: T) {
        undoStack.clear()
        redoStack.clear()
        current = state
    }
}
