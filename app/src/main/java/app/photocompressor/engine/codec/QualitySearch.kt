package app.photocompressor.engine.codec

/** Generic integer searches used for quality selection. Pure Kotlin/JVM. */
object QualitySearch {
    data class Step<T>(val quality: Int, val value: T)

    /** Lowest q in [lo, hi] that passes (monotone: higher q passes at least as often), or null. */
    suspend fun <T> lowestPassing(lo: Int, hi: Int, evaluate: suspend (Int) -> T, passes: (T) -> Boolean): Step<T>? {
        if (lo > hi) return null
        val memo = HashMap<Int, T>()
        suspend fun at(q: Int): T = memo[q] ?: evaluate(q).also { memo[q] = it }
        val top = at(hi)
        if (!passes(top)) return null
        var best = Step(hi, top)
        var l = lo
        var h = hi - 1
        while (l <= h) {
            val mid = (l + h) ushr 1
            val v = at(mid)
            if (passes(v)) { best = Step(mid, v); h = mid - 1 } else l = mid + 1
        }
        return best
    }

    /** Highest q in [lo, hi] with size <= maxBytes (size non-decreasing in q), or null. */
    suspend fun <T> highestUnderSize(
        lo: Int,
        hi: Int,
        maxBytes: Long,
        evaluate: suspend (Int) -> T,
        sizeOf: (T) -> Long,
        smallestSeen: ((Step<T>) -> Unit)? = null,
    ): Step<T>? {
        if (lo > hi) return null
        val memo = HashMap<Int, T>()
        var smallest: Step<T>? = null
        suspend fun at(q: Int): T = memo[q] ?: evaluate(q).also { v ->
            memo[q] = v
            val s = smallest
            if (s == null || sizeOf(v) < sizeOf(s.value)) smallest = Step(q, v)
        }
        val bottom = at(lo)
        if (sizeOf(bottom) > maxBytes) {
            smallest?.let { smallestSeen?.invoke(it) }
            return null
        }
        var best = Step(lo, bottom)
        var l = lo + 1
        var h = hi
        while (l <= h) {
            val mid = (l + h) ushr 1
            val v = at(mid)
            if (sizeOf(v) <= maxBytes) { best = Step(mid, v); l = mid + 1 } else h = mid - 1
        }
        smallest?.let { smallestSeen?.invoke(it) }
        return best
    }
}
