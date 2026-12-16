package io.premiumspread.interfaces.api.auth

import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

class AuthRequest private constructor() {
    data class Login(
        @field:NotBlank @field:Email @field:Size(max = 254)
        val email: String = "",
        @field:NotBlank @field:Size(min = 8, max = 100)
        val password: String = "",
    )
}
