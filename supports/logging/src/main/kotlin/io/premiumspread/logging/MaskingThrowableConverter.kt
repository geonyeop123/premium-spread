package io.premiumspread.logging

import ch.qos.logback.classic.pattern.ExtendedThrowableProxyConverter
import ch.qos.logback.classic.spi.IThrowableProxy

/**
 * Logback 예외 변환기
 *
 * 텍스트 패턴의 stack trace(예외·cause 메시지 포함)에서 민감 정보를 마스킹한다.
 * 패턴에 이 변환기가 있으면 logback이 원문 `%ex`를 암묵 추가하지 않는다.
 */
class MaskingThrowableConverter : ExtendedThrowableProxyConverter() {

    override fun throwableProxyToString(tp: IThrowableProxy): String =
        LogMaskingFilter.mask(super.throwableProxyToString(tp))
}
