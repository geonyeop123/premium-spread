package io.premiumspread.architecture

import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.test.assertTrue

class TestIsolationArchitectureTest {
    @Test
    fun `tests do not connect to real exchange SMTP or Slack endpoints`() {
        val smtpHostPattern =
            Regex(
                """(?im)(?:spring\.mail\.host|mail\.host|smtp[-_.]?(?:host|server))\s*[:=]\s*[\"']?([a-z0-9.-]+)""",
            )
        val sources = testSources()
        TestIsolationScanner.requireMinimumTargets(count = sources.size, minimum = MINIMUM_TEST_SOURCE_FILES)
        val violations = sources.flatMap { source ->
            val content = Files.readString(source)
            val urlViolations = TestIsolationScanner.externalHostViolations(content).map { url -> "${relative(source)} -> $url" }
            val smtpViolations = smtpHostPattern.findAll(content).mapNotNull { match ->
                val host = match.groupValues[1].lowercase()
                if (TestIsolationScanner.isIsolatedTestHost(host)) null else "${relative(source)} -> smtp://$host"
            }.toList()
            urlViolations + smtpViolations
        }

        assertTrue(
            violations.isEmpty(),
            "Tests must use localhost, reserved example/test hosts, MockWebServer, or fakes: $violations",
        )
    }

    @Test
    fun `disabled tests require an explicit reviewed allowlist`() {
        val disabledMarkers = listOf("@Disabled", "org.junit.Ignore", "org.junit.jupiter.api.Disabled")
        val violations =
            testSources()
                .filterNot { source -> source.fileName.toString() == javaClass.simpleName + ".kt" }
                .filter { source ->
                    val text = Files.readString(source)
                    disabledMarkers.any(text::contains)
                }.map(::relative)

        assertTrue(violations.isEmpty(), "Disabled tests are not allowed without a reviewed allowlist: $violations")
    }

    private fun testSources(): List<Path> = projectPaths().flatMap { projectPath ->
        testSourceSegments.flatMap { sourceSegment ->
            val sourceRoot = root().resolve(projectPath).resolve(sourceSegment)
            if (!Files.isDirectory(sourceRoot)) {
                emptyList()
            } else {
                Files.walk(sourceRoot).use { paths ->
                    paths.filter(Files::isRegularFile).toList()
                }
            }
        }
    }

    private fun relative(path: Path): String = root().relativize(path).invariantSeparatorsPathString

    /**
     * 스캔 대상 모듈은 Gradle이 평가한 subproject 목록이다. settings.gradle.kts의 include 리터럴 파싱 결과와
     * 같아야 한다 — 변수나 반복문으로 include하면 파싱이 놓치므로 차이를 실패로 드러낸다.
     */
    private fun projectPaths(): List<String> {
        val gradlePaths =
            System.getProperty("architecture.test-isolation.projects").orEmpty().split(',').filter(String::isNotBlank)
        check(gradlePaths.isNotEmpty()) { "Missing system property: architecture.test-isolation.projects" }
        val settingsPaths = TestIsolationScanner.includedProjectPaths(Files.readString(root().resolve("settings.gradle.kts")))
        check(settingsPaths.toSet() == gradlePaths.toSet()) {
            "settings.gradle.kts include literals $settingsPaths differ from Gradle projects $gradlePaths. Use string literals in include(...)."
        }
        val missing = gradlePaths.filterNot { path -> Files.isDirectory(root().resolve(path)) }
        check(missing.isEmpty()) { "Gradle projects without a directory: $missing" }
        return gradlePaths
    }

    private fun root(): Path = generateSequence(Path.of("").toAbsolutePath()) { it.parent }
        .first { Files.exists(it.resolve("settings.gradle.kts")) }

    private companion object {
        /** 현재 테스트 소스 파일 수(약 400개)의 절반. 스캔 경로가 깨져 대상이 줄면 실패한다. */
        const val MINIMUM_TEST_SOURCE_FILES = 200
        val testSourceSegments =
            listOf(
                "src/test/kotlin",
                "src/test/java",
                "src/test/resources",
                "src/testFixtures/kotlin",
                "src/testFixtures/java",
                "src/testFixtures/resources",
                "src/integrationTest/kotlin",
                "src/integrationTest/java",
                "src/integrationTest/resources",
                "src/architectureTest/kotlin",
                "src/architectureTest/java",
                "src/architectureTest/resources",
            )
    }
}
