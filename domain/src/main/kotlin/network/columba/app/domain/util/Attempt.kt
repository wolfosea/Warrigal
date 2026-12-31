package network.columba.app.domain.util

import kotlin.coroutines.cancellation.CancellationException

/**
 * `runCatching` for coroutine code: a cancelled coroutine stays cancelled instead of
 * the cancellation being reported as an ordinary failure.
 */
inline fun <T> attemptCatching(block: () -> T): Result<T> =
    runCatching(block).onFailure { if (it is CancellationException) throw it }
