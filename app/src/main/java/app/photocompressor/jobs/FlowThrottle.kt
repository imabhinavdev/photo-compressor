package app.photocompressor.jobs

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transform

/**
 * Emits the first value immediately, then at most one value per [periodMillis], always the latest one
 * (intermediate values are dropped while waiting). The final value is never lost.
 */
internal fun <T> Flow<T>.throttleLatest(periodMillis: Long): Flow<T> =
    conflate().transform { value ->
        emit(value)
        delay(periodMillis)
    }
