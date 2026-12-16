package io.premiumspread.domain.job

import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.CancellationException

/**
 * 원인 체인(자기 자신 포함)에 [InterruptedException]·[CancellationException] 이 있으면 true.
 *
 * 이미 지난 원소로 돌아오는 순환(객체 identity 기준)은 거기서 끊고, 체인은 앞에서부터 [MAX_CAUSE_DEPTH] 개만 본다.
 * 취소를 실패로 삼켜 재시도·알림으로 돌리지 않도록 Job 과 adapter 가 같은 규칙을 쓴다.
 */
fun Throwable.isCancellation(): Boolean {
    val seen: MutableSet<Throwable> = Collections.newSetFromMap(IdentityHashMap())
    var current: Throwable? = this
    while (current != null && seen.size < MAX_CAUSE_DEPTH && seen.add(current)) {
        if (current is InterruptedException || current is CancellationException) return true
        current = current.cause
    }
    return false
}

private const val MAX_CAUSE_DEPTH = 16
