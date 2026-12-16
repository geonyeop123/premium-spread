package io.premiumspread.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.core.io.ClassPathResource
import org.yaml.snakeyaml.Yaml
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path

class Phase1ConfigurationContractTest {

    @Test
    fun `공통 JPA 설정은 schema를 자동 변경하지 않는다`() {
        val yaml = ClassPathResource("jpa.yml").inputStream.bufferedReader().use { it.readText() }

        assertThat(yaml).doesNotContain("ddl-auto: update")
        assertThat(yaml).contains("ddl-auto: validate")
    }

    /**
     * Flyway 가 schema 정본이다. test 밖 프로필이 `create`·`create-drop`·`update` 를 쓰면
     * README 대로 `bootRun` 만 해도 공용 로컬 DB 의 entity table 이 지워지고 Hibernate DDL 로 다시 만들어진다
     * (Flyway 가 만든 제약·index 소실). test 는 Testcontainers 전용 DB 라 예외다.
     */
    @Test
    fun `test 밖 프로필은 Hibernate가 schema를 만들거나 지우지 않는다`() {
        val documents = ClassPathResource("jpa.yml").inputStream.use { input ->
            Yaml().loadAll(input).map {
                @Suppress("UNCHECKED_CAST")
                it as Map<String, Any?>
            }
        }

        val ddlAutoByProfile = documents.associate { profileOf(it) to ddlAutoOf(it) }

        assertThat(ddlAutoByProfile.keys).contains(COMMON_PROFILE, "local", "test", "dev", "qa", "prd")
        ddlAutoByProfile
            .filterKeys { it != "test" }
            .forEach { (profile, ddlAuto) ->
                assertThat(ddlAuto)
                    .`as`("profile '%s' 의 spring.jpa.hibernate.ddl-auto", profile)
                    .isIn(null, "validate", "none")
            }
        assertThat(ddlAutoByProfile[COMMON_PROFILE]).isEqualTo("validate")
    }

    @Test
    fun `공통 JDBC와 Hibernate 시간대는 UTC로 고정한다`() {
        val yaml = ClassPathResource("jpa.yml").inputStream.bufferedReader().use { it.readText() }

        assertThat(yaml).contains("jdbc.time_zone: UTC")
        assertThat(yaml).contains("connectionTimeZone=UTC")
        assertThat(yaml).contains("forceConnectionTimeZoneToSession=true")
    }

    @Test
    fun `datasource와 Hikari pool은 spring datasource 단일 설정을 사용한다`() {
        val yaml = ClassPathResource("jpa.yml").inputStream.bufferedReader().use { it.readText() }

        assertThat(yaml).contains("datasource:", "hikari:", "DB_POOL_MAX_SIZE", "DB_POOL_MIN_IDLE")
        assertThat(yaml).doesNotContain("datasource.mysql-jpa", "mysql-jpa:")
    }

    @Test
    fun `SQL 출력은 local과 test에서만 활성화한다`() {
        val yaml = ClassPathResource("jpa.yml").inputStream.bufferedReader().use { it.readText() }
        val common = yaml.substringBefore("---")
        val local = yaml.substringAfter("on-profile: local").substringBefore("---")
        val test = yaml.substringAfter("on-profile: test").substringBefore("---")
        val dev = yaml.substringAfter("on-profile: dev").substringBefore("---")

        assertThat(common).contains("show-sql: false")
        assertThat(local).contains("show-sql: true")
        assertThat(test).contains("show-sql: true")
        assertThat(dev).doesNotContain("show-sql: true")
    }

    @Test
    fun `API management endpoint는 application port와 분리되고 loopback에만 bind한다`() {
        val yaml = ClassPathResource("application.yml").inputStream.bufferedReader().use { it.readText() }

        assertThat(yaml).contains(
            "address: \${MANAGEMENT_ADDRESS:127.0.0.1}",
            "port: \${MANAGEMENT_PORT:9080}",
            "include: health,prometheus",
        )
    }

    @Test
    fun `API application yml에는 비어 있는 dev qa prd 프로필 블록이 없다`() {
        val profiles = yamlDocuments(ClassPathResource("application.yml").inputStream).map(::profileOf)

        assertThat(profiles).doesNotContain("dev", "qa", "prd")
        assertThat(profiles).contains(COMMON_PROFILE, "local", "test")
    }

    /** API는 stateless JWT 라 servlet session 을 쓰지 않는다. 쓰지 않는 session cookie 설정은 보안 설정처럼 읽혀 오해를 낳는다. */
    @Test
    fun `prd 설정에 쓰지 않는 servlet session 설정이 없다`() {
        val prd = yamlDocuments(ClassPathResource("application-prd.yml").inputStream).single()

        assertThat(valueAt(prd, "server", "servlet", "session")).isNull()
    }

    @Test
    fun `prd에서는 API 문서와 상세 health 정보를 공개하지 않는다`() {
        val prd = yamlDocuments(ClassPathResource("application-prd.yml").inputStream).single()

        assertThat(valueAt(prd, "springdoc", "api-docs", "enabled")).isEqualTo(false)
        assertThat(valueAt(prd, "springdoc", "swagger-ui", "enabled")).isEqualTo(false)
        assertThat(valueAt(prd, "management", "endpoint", "health", "show-details")).isEqualTo("never")
    }

    /** 두 앱이 다른 zone 으로 일·시 버킷을 자르면 batch 가 쓴 집계를 api 가 다른 경계로 읽는다. */
    @Test
    fun `API와 Batch는 동일한 aggregation zone 환경변수 계약을 사용한다`() {
        val api = yamlDocuments(ClassPathResource("application.yml").inputStream).first()
        val batch = Files.newInputStream(repositoryRoot().resolve("apps/batch/src/main/resources/application.yml"))
            .let(::yamlDocuments)
            .first()

        assertThat(valueAt(api, "aggregation", "zone")).isEqualTo("\${AGGREGATION_ZONE:Asia/Seoul}")
        assertThat(valueAt(batch, "aggregation", "zone")).isEqualTo("\${AGGREGATION_ZONE:Asia/Seoul}")
    }

    @Test
    fun `JWT 기본 secret과 token 정책은 local과 test 밖의 공통 설정에 존재하지 않는다`() {
        val yaml = ClassPathResource("application.yml").inputStream.bufferedReader().use { it.readText() }
        val common = yaml.substringBefore("---")

        assertThat(common).contains("secret-key: \${JWT_SECRET_KEY:}")
        assertThat(common).contains("access-token-expiry-ms: \${JWT_ACCESS_TOKEN_EXPIRY_MS:}")
        assertThat(common).contains("refresh-token-expiry-ms: \${JWT_REFRESH_TOKEN_EXPIRY_MS:}")
        assertThat(common).contains("clock-skew-seconds: \${JWT_CLOCK_SKEW_SECONDS:}")
        assertThat(common).doesNotContain("default-local-secret")
        assertThat(yaml).contains("on-profile: local", "default-local-secret")
    }

    private companion object {
        const val COMMON_PROFILE = "(common)"

        fun yamlDocuments(input: InputStream): List<Map<String, Any?>> = input.use { stream ->
            Yaml().loadAll(stream).map {
                @Suppress("UNCHECKED_CAST")
                it as Map<String, Any?>
            }
        }

        /** Gradle 은 test 작업 디렉터리를 모듈 디렉터리로 두지만, 그 가정에 기대지 않고 settings 파일로 루트를 찾는다. */
        fun repositoryRoot(): Path = generateSequence(Path.of("").toAbsolutePath()) { it.parent }
            .first { Files.exists(it.resolve("settings.gradle.kts")) }

        /** `spring.config.activate.on-profile` 는 flat key 와 nested map 두 형태로 쓰인다. */
        fun profileOf(document: Map<String, Any?>): String =
            (document["spring.config.activate.on-profile"] ?: valueAt(document, "spring", "config", "activate", "on-profile"))
                ?.toString()
                ?: COMMON_PROFILE

        fun ddlAutoOf(document: Map<String, Any?>): String? =
            valueAt(document, "spring", "jpa", "hibernate", "ddl-auto")?.toString()

        fun valueAt(document: Map<String, Any?>, vararg path: String): Any? =
            path.fold<String, Any?>(document) { node, key -> (node as? Map<*, *>)?.get(key) }
    }
}
