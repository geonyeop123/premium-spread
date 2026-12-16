package io.premiumspread.domain.member

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class MemberTest {

    @Test
    fun `nickname은 이메일의 @ 앞부분이다`() {
        val member = Member.create(email = "trader@example.com", encodedPassword = "encoded")

        assertThat(member.nickname).isEqualTo("trader")
    }

    @Test
    fun `@ 앞부분이 50자를 넘으면 nickname은 앞 50자로 자른다`() {
        val localPart = "a".repeat(40) + "b".repeat(24)

        val member = Member.create(email = "$localPart@example.com", encodedPassword = "encoded")

        assertThat(member.nickname).hasSize(Member.NICKNAME_MAX_LENGTH)
        assertThat(member.nickname).isEqualTo(localPart.take(50))
        assertThat(member.email).isEqualTo("$localPart@example.com")
    }

    @Test
    fun `@ 앞부분이 정확히 50자면 그대로 쓴다`() {
        val localPart = "c".repeat(50)

        val member = Member.create(email = "$localPart@example.com", encodedPassword = "encoded")

        assertThat(member.nickname).isEqualTo(localPart)
    }
}
