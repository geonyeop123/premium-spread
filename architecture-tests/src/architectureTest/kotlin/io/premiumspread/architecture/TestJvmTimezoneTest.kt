package io.premiumspread.architecture

import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone
import kotlin.test.assertEquals

/**
 * 테스트 JVM 기본 zone은 업무 zone(Asia/Seoul)과 다른 UTC다.
 * 업무 zone을 기본 zone에 기대는 코드는 이 JVM에서 드러난다.
 */
class TestJvmTimezoneTest {
    @Test
    fun `test JVM default zone is UTC`() {
        assertEquals(ZoneOffset.UTC.normalized(), ZoneId.systemDefault().normalized())
        assertEquals("UTC", TimeZone.getDefault().id)
    }
}
