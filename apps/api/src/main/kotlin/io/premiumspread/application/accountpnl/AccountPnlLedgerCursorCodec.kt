package io.premiumspread.application.accountpnl

import io.premiumspread.domain.accountpnl.LedgerCursor
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Base64

/**
 * 건 목록 keyset 커서의 불투명 문자열 표현 (#183 design D3): `base64url("{openedAtEpochMicros}:{id}")`, 패딩 없음.
 * `opened_at` 은 `DATETIME(6)` 이라 마이크로초면 손실이 없다.
 */
internal object AccountPnlLedgerCursorCodec {

    private const val MICROS_PER_SECOND = 1_000_000L
    private const val NANOS_PER_MICRO = 1_000L

    fun encode(cursor: LedgerCursor): String {
        val micros = Math.addExact(
            Math.multiplyExact(cursor.openedAt.epochSecond, MICROS_PER_SECOND),
            cursor.openedAt.nano / NANOS_PER_MICRO,
        )
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString("$micros:${cursor.id}".toByteArray(StandardCharsets.UTF_8))
    }

    /** 디코딩할 수 없으면 null. */
    fun decode(value: String): LedgerCursor? = base64UrlDecode(value)?.let(::parse)

    private fun base64UrlDecode(value: String): String? = try {
        String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun parse(raw: String): LedgerCursor? {
        val parts = raw.split(':')
        if (parts.size != 2) return null
        val micros = parts[0].toLongOrNull() ?: return null
        val id = parts[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
        val openedAt = Instant.ofEpochSecond(
            Math.floorDiv(micros, MICROS_PER_SECOND),
            Math.floorMod(micros, MICROS_PER_SECOND) * NANOS_PER_MICRO,
        )
        return LedgerCursor(openedAt, id)
    }
}
