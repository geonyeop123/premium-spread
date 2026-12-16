package io.premiumspread.domain.member

import io.premiumspread.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table

@Entity
@Table(name = "member")
class Member private constructor(
    @Column(nullable = false, unique = true)
    val email: String,
    @Column(nullable = false)
    val password: String,
    @Column(nullable = false, length = NICKNAME_MAX_LENGTH)
    val nickname: String,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    val status: MemberStatus,
) : BaseEntity() {

    companion object {
        /** `member.nickname` 컬럼 길이(V7 `VARCHAR(50)`). 이메일 @ 앞부분은 64자까지 올 수 있어 자른다. */
        const val NICKNAME_MAX_LENGTH = 50

        fun create(
            email: String,
            encodedPassword: String,
        ): Member = Member(
                email = email,
                password = encodedPassword,
                nickname = email.substringBefore("@").take(NICKNAME_MAX_LENGTH),
                status = MemberStatus.ACTIVE,
            )
    }
}
