package io.premiumspread.application.job.aggregation

import io.premiumspread.application.common.JobResult

/**
 * 집계 대상(거래소, summary period)을 하나씩 처리한다. 한 대상이 실패해도 나머지를 계속 처리한다(#215).
 *
 * - 하나라도 실패하면 [JobResult.Failure]. 원인은 첫 예외이고 나머지 예외는 suppressed 로 붙는다.
 * - 실패 없이 모든 대상에 데이터가 없으면 `Skipped("no_data")`, 하나라도 저장했으면 [JobResult.Success].
 *
 * [process] 는 저장했으면 true, 데이터가 없으면 false 를 반환한다.
 */
internal inline fun <T> aggregateEachTarget(
    targets: Iterable<T>,
    onFailure: (T, Exception) -> Unit,
    process: (T) -> Boolean,
): JobResult {
    var failure: Exception? = null
    var anySaved = false
    for (target in targets) {
        try {
            anySaved = process(target) || anySaved
        } catch (exception: Exception) {
            onFailure(target, exception)
            val first = failure
            if (first == null) failure = exception else first.addSuppressed(exception)
        }
    }
    val cause = failure
    return when {
        cause != null -> JobResult.Failure(cause)
        anySaved -> JobResult.Success
        else -> JobResult.Skipped(NO_DATA)
    }
}

internal const val NO_DATA = "no_data"
