package io.premiumspread.domain.premium.backfill

import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/** 앞뒤 모두 분봉이 있는 결측 구간 `[from, to)`. 분 단위로 정렬돼 있다. */
data class MinuteGap(val from: Instant, val to: Instant) {
    init {
        require(from < to) { "gap from must be before to: $from >= $to" }
        require(from == from.truncatedTo(ChronoUnit.MINUTES) && to == to.truncatedTo(ChronoUnit.MINUTES)) {
            "gap bounds must be minute aligned: [$from, $to)"
        }
    }

    val minutes: Long
        get() = Duration.between(from, to).toMinutes()
}

object MinuteGaps {
    /**
     * `[scanFrom, scanTo)` 안에서 관측된 분 사이의 결측을 찾는다.
     * 첫 관측 앞과 마지막 관측 뒤는 공백이 아니다(앞뒤가 막혀야 공백이다).
     */
    fun find(observed: Collection<Instant>, scanFrom: Instant, scanTo: Instant): List<MinuteGap> {
        val minutes = observed.asSequence()
            .map { it.truncatedTo(ChronoUnit.MINUTES) }
            .filter { it >= scanFrom && it < scanTo }
            .distinct()
            .sorted()
            .toList()
        return minutes.zipWithNext()
            .filter { (prev, next) -> next > prev.plus(ONE_MINUTE) }
            .map { (prev, next) -> MinuteGap(prev.plus(ONE_MINUTE), next) }
    }

    private val ONE_MINUTE: Duration = Duration.ofMinutes(1)
}
