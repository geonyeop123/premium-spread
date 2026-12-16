package io.premiumspread.domain.job

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.CancellationException

class CancellationTest {

    @Test
    fun `취소 예외 자체는 취소다`() {
        assertThat(InterruptedException().isCancellation()).isTrue()
        assertThat(CancellationException().isCancellation()).isTrue()
    }

    @Test
    fun `cause 체인 안의 취소 예외도 취소다`() {
        assertThat(RuntimeException(InterruptedException()).isCancellation()).isTrue()
        assertThat(IllegalStateException(RuntimeException(CancellationException())).isCancellation()).isTrue()
    }

    @Test
    fun `체인에 취소 예외가 없으면 취소가 아니다`() {
        assertThat(IOException().isCancellation()).isFalse()
        assertThat(RuntimeException(IOException()).isCancellation()).isFalse()
    }

    @Test
    fun `자기 자신을 가리키는 cause 는 순환으로 끊는다`() {
        val self = RuntimeException()
        assertThat(self.cause).isNull()
        assertThat(self.isCancellation()).isFalse()
    }

    @Test
    fun `두 원소 이상의 cause 순환에서 끝나고 취소가 아니다`() {
        val a = RuntimeException("a")
        val b = RuntimeException("b", a)
        a.initCause(b)

        assertThat(a.isCancellation()).isFalse()
        assertThat(b.isCancellation()).isFalse()
    }

    @Test
    fun `깊이 16 안의 취소 예외는 찾고 그 밖은 보지 않는다`() {
        assertThat(wrap(InterruptedException(), wrappers = 15).isCancellation()).isTrue()
        assertThat(wrap(InterruptedException(), wrappers = 16).isCancellation()).isFalse()
    }

    /** [wrappers] 개의 RuntimeException 으로 감싼다. 취소 예외는 체인의 (wrappers + 1) 번째 원소가 된다. */
    private fun wrap(root: Throwable, wrappers: Int): Throwable =
        (1..wrappers).fold(root) { cause, _ -> RuntimeException(cause) }
}
