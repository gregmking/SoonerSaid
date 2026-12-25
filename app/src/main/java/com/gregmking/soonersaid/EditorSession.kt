package com.gregmking.soonersaid

/** Never infer identity from a package, a reusable view ID, or equal text. */
internal class EditorSession {
    var epoch = 0L
        private set
    var revision = 0L
        private set
    var composing = false
        private set

    fun invalidate() {
        epoch++
        revision++
        composing = false
    }

    fun update(moved: Boolean, hasComposition: Boolean) {
        if (moved || composing != hasComposition || hasComposition) revision++
        composing = hasComposition
    }

    fun unchanged(start: Long, original: Around?, now: Around?) =
        !composing && revision == start && original != null && original == now

    fun confirms(before: Around, inserted: String, after: Around?): Boolean {
        if (after == null || after.selected.isNotEmpty() || after.after != before.after) return false
        if (before.offset >= 0 && after.offset != before.offset + inserted.length) return false
        return after.before.endsWith(inserted) && (before.before + inserted).endsWith(after.before) &&
            (before != after || before.selected.isNotEmpty())
    }
}
