package io.premiumspread.domain.member

interface MemberRepository {
    fun save(member: Member): Member
    fun findByEmail(email: String): Member?
    fun findById(id: Long): Member?
    fun existsByEmail(email: String): Boolean

    /**
     * owner 단위 직렬화를 위해 회원 행을 `SELECT … FOR UPDATE` 로 잠근다 (design.md D18).
     *
     * 같은 owner 의 활성 계획을 바꾸는 트랜잭션들이 시작점에서 같은 회원 행을 잠가야 나중
     * 트랜잭션이 앞의 커밋을 반드시 본다.
     *
     * **잠금 순서는 항상 member → plan 이다.** 이 순서를 뒤집지 않는다.
     */
    fun findByIdForUpdate(id: Long): Member?
}
