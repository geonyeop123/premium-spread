package io.premiumspread.interfaces.api.auth

import io.premiumspread.application.auth.AuthCriteria
import io.premiumspread.application.auth.AuthCookieContract
import io.premiumspread.application.auth.AuthFacade
import io.premiumspread.application.auth.AuthResult
import jakarta.validation.Valid
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class AuthController(private val authFacade: AuthFacade) {
    @PostMapping("/api/v1/members/login")
    fun login(@Valid @RequestBody request: AuthRequest.Login): ResponseEntity<AuthResponse.Login> {
        val result = authFacade.login(AuthCriteria.Login(request.email, request.password))
        return ResponseEntity.ok()
            .header(HttpHeaders.SET_COOKIE, result.refreshCookie.toResponseCookie().toString())
            .body(AuthResponse.Login.from(result))
    }

    @PostMapping("/api/v1/auth/refresh")
    fun refresh(
        @CookieValue(name = AuthCookieContract.NAME_PLACEHOLDER, required = false) refreshToken: String?,
    ): ResponseEntity<AuthResponse.Refresh> {
        val result = authFacade.refresh(AuthCriteria.Refresh(refreshToken))
        return ResponseEntity.ok()
            .header(HttpHeaders.SET_COOKIE, result.refreshCookie.toResponseCookie().toString())
            .body(AuthResponse.Refresh.from(result))
    }

    @PostMapping("/api/v1/auth/logout")
    fun logout(
        @CookieValue(name = AuthCookieContract.NAME_PLACEHOLDER, required = false) refreshToken: String?,
    ): ResponseEntity<Void> {
        val result = authFacade.logout(AuthCriteria.Logout(refreshToken))
        return ResponseEntity.noContent()
            .header(HttpHeaders.SET_COOKIE, result.refreshCookie.toResponseCookie().toString())
            .build()
    }

    private fun AuthResult.Cookie.toResponseCookie(): ResponseCookie {
        val builder = ResponseCookie.from(name, value)
            .httpOnly(httpOnly)
            .secure(secure)
            .path(path)
            .maxAge(maxAgeSeconds)
            .sameSite(sameSite)
        domain?.takeIf(String::isNotBlank)?.let(builder::domain)
        return builder.build()
    }
}
