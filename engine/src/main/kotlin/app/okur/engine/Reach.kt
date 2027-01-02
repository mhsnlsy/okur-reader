package app.okur.engine

/** How far a book has been read. */
object Reach {
    private fun abs(starts: IntArray, location: String): Int {
        val p = location.split(':')
        val c = (p.getOrNull(0)?.toIntOrNull() ?: return -1).coerceIn(0, starts.size - 2)
        return starts[c] + (p.getOrNull(1)?.toIntOrNull() ?: 0)
    }
    /** Pages to turn after a jump ahead before it counts as reading on from there. */
    const val TURNS = 5

    /** The new end of what has been read, on a page from [from] to [to]. A jump ahead (contents, search, the map) reveals nothing by itself. */
    fun next(starts: IntArray, reach: String, from: String, to: String, turnsSinceJump: Int): String = when {
        reach.isEmpty() -> to
        abs(starts, to) <= abs(starts, reach) -> reach
        abs(starts, from) <= abs(starts, reach) + 5 || turnsSinceJump >= TURNS -> to
        else -> reach
    }
    fun covers(starts: IntArray, reach: String, chapter: Int, offset: Int) = reach.isNotEmpty() && starts[chapter.coerceIn(0, starts.size - 2)] + offset < abs(starts, reach)
}
