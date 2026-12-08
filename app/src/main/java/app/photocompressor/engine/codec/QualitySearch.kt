package app.photocompressor.engine.codec

/**
 * Generic integer searches used by the engine for quality selection. Pure Kotlin/JVM. CONTRACT: keep signatures.
 * Evaluations are suspend so the caller can encode/measure and be cancelled between steps.
 */
object QualitySearch {
    data class Step<T>(val quality: Int, val value: T)

    /**
     * Finds the LOWEST quality q in [lo, hi] for which [passes] holds, assuming monotonicity
     * (higher quality passes at least as often). Binary search with at most ceil(log2(hi-lo+1))+1 evaluations;
     * results are memoised per q. Returns null if even [hi] fails. [evaluate] is never called outside [lo, hi].
     */
    suspend fun <T> lowestPassing(lo: Int, hi: Int, evaluate: suspend (Int) -> T, passes: (T) -> Boolean): Step<T>? = TODO()

    /**
     * Finds the HIGHEST quality q in [lo, hi] whose measured size (from [sizeOf] of [evaluate]'s value) is
     * <= [maxBytes], assuming size is non-decreasing in q. Returns null if even [lo] exceeds the target, in which
     * case [smallestSeen] (if non-null) receives the smallest evaluated step so callers can offer "closest".
     */
    suspend fun <T> highestUnderSize(
        lo: Int,
        hi: Int,
        maxBytes: Long,
        evaluate: suspend (Int) -> T,
        sizeOf: (T) -> Long,
        smallestSeen: ((Step<T>) -> Unit)? = null,
    ): Step<T>? = TODO()
}
