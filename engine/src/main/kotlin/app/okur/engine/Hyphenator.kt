package app.okur.engine

/** Turkish syllabification is regular, so soft hyphens can be placed without a dictionary. */
object Hyphenator {
    private const val VOWELS = "aeıioöuüâîûAEIİOÖUÜÂÎÛ"
    const val SOFT = '­'

    fun word(w: String): String {
        if (w.length < 5) return w
        val vowels = w.indices.filter { w[it] in VOWELS }
        if (vowels.size < 2) return w
        val cuts = HashSet<Int>()
        for (i in 1 until vowels.size) {
            val a = vowels[i - 1]
            val b = vowels[i]
            // V.V when adjacent, otherwise the last consonant starts the next syllable
            val cut = if (b - a == 1) b else b - 1
            if (cut >= 2 && w.length - cut >= 2) cuts += cut
        }
        if (cuts.isEmpty()) return w
        return buildString { w.forEachIndexed { i, c -> if (i in cuts) append(SOFT); append(c) } }
    }

    fun text(t: String): String = WORD.replace(t) { word(it.value) }
    private val WORD = Regex("\\p{L}{5,}")
}
