package io.premiumspread.interfaces.api

import io.premiumspread.application.common.ApplicationError
import io.premiumspread.application.common.ApplicationException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.core.MethodParameter
import org.springframework.http.HttpStatus
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.mock.http.MockHttpInputMessage
import org.springframework.web.HttpMediaTypeNotAcceptableException
import org.springframework.web.HttpMediaTypeNotSupportedException
import org.springframework.web.bind.MissingPathVariableException
import org.springframework.web.bind.MissingRequestHeaderException
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.servlet.resource.NoResourceFoundException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class GlobalExceptionHandlerTest {
    private lateinit var handler: GlobalExceptionHandler
    private val fixedNow = Instant.parse("2026-07-14T03:00:00Z")

    @BeforeEach
    fun setUp() {
        handler = GlobalExceptionHandler(Clock.fixed(fixedNow, ZoneOffset.UTC))
    }

    @Test
    fun `중복 이메일 Application 오류는 409와 안정된 메시지를 반환한다`() {
        val response = handler.handleApplicationException(
            ApplicationException(ApplicationError.DUPLICATE_EMAIL, IllegalStateException("test@example.com")),
        )

        assertThat(response.statusCode).isEqualTo(HttpStatus.CONFLICT)
        assertThat(response.body!!.code).isEqualTo("DUPLICATE_EMAIL")
        assertThat(response.body!!.message).isEqualTo("이미 사용 중인 이메일입니다.")
        assertThat(response.body!!.message).doesNotContain("test@example.com")
        assertThat(response.body!!.timestamp).isEqualTo(fixedNow)
    }

    @Test
    fun `도메인 유효성 Application 오류는 422를 반환한다`() {
        val response = handler.handleApplicationException(ApplicationException(ApplicationError.INVALID_PREMIUM_INPUT))

        assertThat(response.statusCode).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY)
        assertThat(response.body!!.code).isEqualTo("INVALID_PREMIUM_INPUT")
    }

    @Test
    fun `범위 계약 위반 Application 오류는 400 INVALID_ARGUMENT를 반환한다`() {
        val response = handler.handleApplicationException(ApplicationException(ApplicationError.INVALID_ARGUMENT))

        assertThat(response.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(response.body!!.code).isEqualTo("INVALID_ARGUMENT")
    }

    @Test
    fun `미발견 Application 오류는 404를 반환한다`() {
        val response = handler.handleApplicationException(ApplicationException(ApplicationError.PREMIUM_NOT_FOUND))

        assertThat(response.statusCode).isEqualTo(HttpStatus.NOT_FOUND)
        assertThat(response.body!!.message).isEqualTo("프리미엄 정보를 찾을 수 없습니다.")
    }

    @Test
    fun `쓰는 곳이 없는 Application 오류 코드는 남아 있지 않다`() {
        assertThat(ApplicationError.entries.map { it.name })
            .doesNotContain("INVALID_TICKER", "INVALID_QUOTE", "TICKER_NOT_FOUND", "STALE_PREMIUM_SNAPSHOT")
    }

    @Test
    fun `모든 Application 오류 코드는 status와 비어 있지 않은 메시지로 응답한다`() {
        ApplicationError.entries.forEach { error ->
            val response = handler.handleApplicationException(ApplicationException(error))

            assertThat(response.statusCode.is4xxClientError).describedAs(error.name).isTrue()
            assertThat(response.body!!.code).isEqualTo(error.name)
            assertThat(response.body!!.message).describedAs(error.name).isNotBlank()
        }
    }

    @Test
    fun `없는 정적 경로는 500이 아닌 404를 반환한다`() {
        val response = handler.handleNoResourceFound(NoResourceFoundException(HttpMethod.GET, "/missing"))

        assertThat(response.statusCode).isEqualTo(HttpStatus.NOT_FOUND)
        assertThat(response.body!!.code).isEqualTo("NOT_FOUND")
    }

    @Test
    fun `인증 Application 오류는 401을 반환한다`() {
        val response = handler.handleApplicationException(ApplicationException(ApplicationError.INVALID_REFRESH_TOKEN))

        assertThat(response.statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun `JSON transport 오류는 400을 반환한다`() {
        val response = handler.handleHttpMessageNotReadable(
            HttpMessageNotReadableException("bad json", MockHttpInputMessage(byteArrayOf())),
        )

        assertThat(response.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(response.body!!.code).isEqualTo("INVALID_ARGUMENT")
    }

    @Test
    fun `예상치 못한 예외는 내부 정보를 숨긴 500을 반환한다`() {
        val response = handler.handleUnexpected(RuntimeException("SELECT secret"))

        assertThat(response.statusCode).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR)
        assertThat(response.body!!.code).isEqualTo("INTERNAL_ERROR")
        assertThat(response.body!!.message).doesNotContain("SELECT")
    }

    @Test
    fun `지원하지 않는 Content-Type은 415 UNSUPPORTED_MEDIA_TYPE을 반환한다`() {
        val response = handler.handleMediaTypeNotSupported(
            HttpMediaTypeNotSupportedException(MediaType.TEXT_PLAIN, listOf(MediaType.APPLICATION_JSON)),
        )

        assertThat(response.statusCode).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
        assertThat(response.body!!.code).isEqualTo("UNSUPPORTED_MEDIA_TYPE")
        assertThat(response.body!!.message).isEqualTo("지원하지 않는 요청 형식입니다.")
    }

    @Test
    fun `응답할 수 없는 Accept는 406 NOT_ACCEPTABLE을 반환한다`() {
        val response = handler.handleMediaTypeNotAcceptable(
            HttpMediaTypeNotAcceptableException(listOf(MediaType.APPLICATION_JSON)),
        )

        assertThat(response.statusCode).isEqualTo(HttpStatus.NOT_ACCEPTABLE)
        assertThat(response.headers.contentType).isEqualTo(MediaType.APPLICATION_JSON)
        assertThat(response.body!!.code).isEqualTo("NOT_ACCEPTABLE")
        assertThat(response.body!!.message).isEqualTo("요청한 응답 형식을 제공할 수 없습니다.")
    }

    @Test
    fun `필수 header가 없으면 400 INVALID_ARGUMENT를 반환한다`() {
        val response = handler.handleRequestBinding(
            MissingRequestHeaderException("X-Request-Id", stringParameter()),
        )

        assertThat(response.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(response.body!!.code).isEqualTo("INVALID_ARGUMENT")
    }

    @Test
    fun `path variable이 없으면 400 INVALID_ARGUMENT를 반환한다`() {
        val response = handler.handleRequestBinding(
            MissingPathVariableException("id", stringParameter(), true),
        )

        assertThat(response.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(response.body!!.code).isEqualTo("INVALID_ARGUMENT")
    }

    @Test
    fun `ResponseStatusException 401은 UNAUTHORIZED 코드를 반환한다`() {
        val response = handler.handleResponseStatusException(
            ResponseStatusException(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."),
        )

        assertThat(response.statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
        assertThat(response.body!!.code).isEqualTo("UNAUTHORIZED")
        assertThat(response.body!!.message).isEqualTo("로그인이 필요합니다.")
    }

    @Test
    fun `ResponseStatusException은 status를 그대로 반영하고 코드도 status에 맞춘다`() {
        val cases = mapOf(
            HttpStatus.BAD_REQUEST to "INVALID_ARGUMENT",
            HttpStatus.NOT_FOUND to "NOT_FOUND",
            HttpStatus.METHOD_NOT_ALLOWED to "METHOD_NOT_ALLOWED",
            HttpStatus.NOT_ACCEPTABLE to "NOT_ACCEPTABLE",
            HttpStatus.UNSUPPORTED_MEDIA_TYPE to "UNSUPPORTED_MEDIA_TYPE",
            HttpStatus.FORBIDDEN to "REQUEST_REJECTED",
            HttpStatus.CONFLICT to "REQUEST_REJECTED",
            HttpStatus.SERVICE_UNAVAILABLE to "INTERNAL_ERROR",
        )

        cases.forEach { (status, code) ->
            val response = handler.handleResponseStatusException(ResponseStatusException(status, "SELECT secret"))

            assertThat(response.statusCode).isEqualTo(status)
            assertThat(response.body!!.code).isEqualTo(code)
            assertThat(response.body!!.message).isNotBlank().doesNotContain("SELECT")
        }
    }

    @Test
    fun `표준에 없는 status의 ResponseStatusException도 status를 그대로 반영한다`() {
        val response = handler.handleResponseStatusException(ResponseStatusException(499, null, null))

        assertThat(response.statusCode.value()).isEqualTo(499)
        assertThat(response.body!!.code).isEqualTo("REQUEST_REJECTED")
    }

    @Test
    fun `모든 에러 코드는 메시지가 있다`() {
        listOf("UNSUPPORTED_MEDIA_TYPE", "NOT_ACCEPTABLE", "REQUEST_REJECTED").forEach {
            assertThat(GlobalExceptionHandler.ERROR_MESSAGES).containsKey(it)
        }
    }

    private fun stringParameter(): MethodParameter =
        MethodParameter(String::class.java.getMethod("concat", String::class.java), 0)
}
