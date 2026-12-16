package io.premiumspread.interfaces.api.auth

import io.premiumspread.application.auth.AuthResult

class AuthResponse private constructor() {
    data class Login(val accessToken: String, val id: Long, val email: String, val nickname: String) {
        companion object {
            fun from(result: AuthResult.Login): Login = Login(result.accessToken, result.id, result.email, result.nickname)
        }
    }

    data class Refresh(val accessToken: String) {
        companion object {
            fun from(result: AuthResult.Refresh): Refresh = Refresh(result.accessToken)
        }
    }
}
