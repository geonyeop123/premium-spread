package io.premiumspread.interfaces.api

import io.premiumspread.application.common.ApplicationError
import io.premiumspread.application.common.ApplicationException
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.HttpMediaTypeNotAcceptableException
import org.springframework.web.HttpMediaTypeNotSupportedException
import org.springframework.web.HttpRequestMethodNotSupportedException
import org.springframework.web.servlet.resource.NoResourceFoundException
import org.springframework.web.bind.MissingPathVariableException
import org.springframework.web.bind.MissingRequestHeaderException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import java.time.Clock
import java.time.Instant

@RestControllerAdvice
class GlobalExceptionHandler(private val clock: Clock = Clock.systemUTC()) {

    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(ApplicationException::class)
    fun handleApplicationException(ex: ApplicationException): ResponseEntity<ErrorResponse> = ResponseEntity
            .status(statusOf(ex.error))
            .body(error(ex.error.name))

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleMethodArgumentNotValid(ex: MethodArgumentNotValidException): ResponseEntity<ErrorResponse> = ResponseEntity
            .status(HttpStatus.BAD_REQUEST)
            .body(error("INVALID_ARGUMENT"))

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleHttpMessageNotReadable(ex: HttpMessageNotReadableException): ResponseEntity<ErrorResponse> = ResponseEntity
            .status(HttpStatus.BAD_REQUEST)
            .body(error("INVALID_ARGUMENT"))

    @ExceptionHandler(HttpRequestMethodNotSupportedException::class)
    fun handleMethodNotSupported(ex: HttpRequestMethodNotSupportedException): ResponseEntity<ErrorResponse> = ResponseEntity
            .status(HttpStatus.METHOD_NOT_ALLOWED)
            .body(error("METHOD_NOT_ALLOWED"))

    @ExceptionHandler(HttpMediaTypeNotSupportedException::class)
    fun handleMediaTypeNotSupported(ex: HttpMediaTypeNotSupportedException): ResponseEntity<ErrorResponse> = ResponseEntity
            .status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
            .body(error("UNSUPPORTED_MEDIA_TYPE"))

    /**
     * 클라이언트 Accept로는 ErrorResponse를 쓸 수 없으므로 Content-Type을 JSON으로 고정한다.
     * 고정하지 않으면 본문 쓰기가 다시 406으로 실패해 코드 없이 응답된다.
     */
    @ExceptionHandler(HttpMediaTypeNotAcceptableException::class)
    fun handleMediaTypeNotAcceptable(ex: HttpMediaTypeNotAcceptableException): ResponseEntity<ErrorResponse> = ResponseEntity
            .status(HttpStatus.NOT_ACCEPTABLE)
            .contentType(MediaType.APPLICATION_JSON)
            .body(error("NOT_ACCEPTABLE"))

    @ExceptionHandler(NoResourceFoundException::class)
    fun handleNoResourceFound(ex: NoResourceFoundException): ResponseEntity<ErrorResponse> = ResponseEntity
            .status(HttpStatus.NOT_FOUND)
            .body(error("NOT_FOUND"))

    @ExceptionHandler(ResponseStatusException::class)
    fun handleResponseStatusException(ex: ResponseStatusException): ResponseEntity<ErrorResponse> = ResponseEntity
            .status(ex.statusCode)
            .body(error(codeOf(ex.statusCode.value())))

    @ExceptionHandler(Exception::class)
    fun handleUnexpected(ex: Exception): ResponseEntity<ErrorResponse> {
        log.error("예상치 못한 오류 발생", ex)
        return ResponseEntity
            .status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(error("INTERNAL_ERROR"))
    }

    private fun error(code: String, message: String = ERROR_MESSAGES.getValue(code)): ErrorResponse =
        ErrorResponse(code = code, message = message, timestamp = clock.instant())

    private fun statusOf(error: ApplicationError): HttpStatus = when (error) {
        ApplicationError.AUTHENTICATION_FAILED,
        ApplicationError.INVALID_REFRESH_TOKEN,
        -> HttpStatus.UNAUTHORIZED

        ApplicationError.MEMBER_NOT_FOUND,
        ApplicationError.TICKER_NOT_FOUND,
        ApplicationError.PREMIUM_NOT_FOUND,
        ApplicationError.NOTIFICATION_SUBSCRIPTION_NOT_FOUND,
        ApplicationError.TRADE_PREPARATION_NOT_FOUND,
        ApplicationError.ACCOUNT_PNL_NOT_FOUND,
        -> HttpStatus.NOT_FOUND

        ApplicationError.INVALID_ARGUMENT -> HttpStatus.BAD_REQUEST

        ApplicationError.DUPLICATE_EMAIL,
        ApplicationError.PREMIUM_SNAPSHOT_NOT_AVAILABLE,
        ApplicationError.STALE_PREMIUM_SNAPSHOT,
        ApplicationError.WATCHING_ALREADY_EXISTS,
        ApplicationError.ARMED_PLAN_EXISTS,
        ApplicationError.STALE_BALANCE_FOR_EXPOSURE,
        -> HttpStatus.CONFLICT

        ApplicationError.INVALID_TICKER,
        ApplicationError.INVALID_QUOTE,
        ApplicationError.INVALID_PREMIUM_INPUT,
        ApplicationError.DOMAIN_ERROR,
        ApplicationError.CAP_VIOLATED,
        ApplicationError.NOT_PLANNABLE,
        -> HttpStatus.UNPROCESSABLE_ENTITY
    }

    /** status에 대응하는 코드. 코드가 status와 어긋나지 않게 하고, 대응이 없으면 4xx·5xx 공통 코드로 묶는다. */
    private fun codeOf(status: Int): String = STATUS_CODES[status]
        ?: if (status >= HttpStatus.INTERNAL_SERVER_ERROR.value()) "INTERNAL_ERROR" else "REQUEST_REJECTED"

    @ExceptionHandler(
        MethodArgumentTypeMismatchException::class,
        MissingServletRequestParameterException::class,
        MissingRequestHeaderException::class,
        MissingPathVariableException::class,
    )
    fun handleRequestBinding(ex: Exception): ResponseEntity<ErrorResponse> = ResponseEntity
            .status(HttpStatus.BAD_REQUEST)
            .body(error("INVALID_ARGUMENT"))

    companion object {
        val ERROR_MESSAGES = mapOf(
            "AUTHENTICATION_FAILED" to "인증에 실패했습니다.",
            "INVALID_REFRESH_TOKEN" to "유효하지 않은 리프레시 토큰입니다.",
            "DUPLICATE_EMAIL" to "이미 사용 중인 이메일입니다.",
            "MEMBER_NOT_FOUND" to "회원을 찾을 수 없습니다.",
            "INVALID_TICKER" to "유효하지 않은 티커입니다.",
            "INVALID_QUOTE" to "유효하지 않은 시세입니다.",
            "INVALID_PREMIUM_INPUT" to "유효하지 않은 프리미엄 입력값입니다.",
            "DOMAIN_ERROR" to "요청을 처리할 수 없습니다.",
            "TICKER_NOT_FOUND" to "티커를 찾을 수 없습니다.",
            "PREMIUM_NOT_FOUND" to "프리미엄 정보를 찾을 수 없습니다.",
            "PREMIUM_SNAPSHOT_NOT_AVAILABLE" to "해당 종목의 최신 프리미엄 스냅샷이 없습니다.",
            "STALE_PREMIUM_SNAPSHOT" to "프리미엄 스냅샷이 오래되어 사용할 수 없습니다. 잠시 후 다시 시도해주세요.",
            "NOTIFICATION_SUBSCRIPTION_NOT_FOUND" to "알림 구독을 찾을 수 없습니다.",
            "TRADE_PREPARATION_NOT_FOUND" to "거래 준비 계획을 찾을 수 없습니다.",
            "WATCHING_ALREADY_EXISTS" to "이미 감시 중인 거래 준비 계획이 있습니다.",
            "ARMED_PLAN_EXISTS" to "이미 무장된 거래 준비 계획이 있습니다. 먼저 무효화해주세요.",
            "STALE_BALANCE_FOR_EXPOSURE" to "판정용 잔고가 오래되어 사용할 수 없습니다. 잠시 후 다시 시도해주세요.",
            "CAP_VIOLATED" to "레버리지·자본 효율 캡을 위반해 계획을 만들 수 없습니다.",
            "NOT_PLANNABLE" to "최소 주문 수량에 못 미쳐 계획을 만들 수 없습니다.",
            "ACCOUNT_PNL_NOT_FOUND" to "손익 장부를 찾을 수 없습니다.",
            "UNAUTHORIZED" to "로그인이 필요합니다.",
            "INVALID_ARGUMENT" to "잘못된 요청 값입니다.",
            "METHOD_NOT_ALLOWED" to "해당 경로에서 지원하지 않는 메서드입니다.",
            "NOT_FOUND" to "요청한 경로를 찾을 수 없습니다.",
            "UNSUPPORTED_MEDIA_TYPE" to "지원하지 않는 요청 형식입니다.",
            "NOT_ACCEPTABLE" to "요청한 응답 형식을 제공할 수 없습니다.",
            "REQUEST_REJECTED" to "요청을 처리할 수 없습니다.",
            "INTERNAL_ERROR" to "서버 내부 오류가 발생했습니다.",
        )

        private val STATUS_CODES = mapOf(
            HttpStatus.BAD_REQUEST.value() to "INVALID_ARGUMENT",
            HttpStatus.UNAUTHORIZED.value() to "UNAUTHORIZED",
            HttpStatus.NOT_FOUND.value() to "NOT_FOUND",
            HttpStatus.METHOD_NOT_ALLOWED.value() to "METHOD_NOT_ALLOWED",
            HttpStatus.NOT_ACCEPTABLE.value() to "NOT_ACCEPTABLE",
            HttpStatus.UNSUPPORTED_MEDIA_TYPE.value() to "UNSUPPORTED_MEDIA_TYPE",
        )
    }
}

data class ErrorResponse(val code: String, val message: String, val timestamp: Instant)
