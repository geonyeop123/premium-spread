package io.premiumspread.architecture

/**
 * 테스트 소스가 실제 외부 주소에 붙지 않는지 판정하는 순수 로직.
 * 파일 시스템 접근은 [TestIsolationArchitectureTest]가 맡고, 여기서는 문자열만 다룬다.
 */
internal object TestIsolationScanner {
    // scheme 대소문자를 가리지 않는다. 구분자(`,;|<>` 등)에서 URL을 끊어 목록의 뒤쪽 URL도 따로 검사한다.
    private val urlPattern = Regex("""(?:https?|wss?)://[^\s"'`)<>,;|]*""", RegexOption.IGNORE_CASE)
    private val loopbackIpv4Pattern = Regex("""127(?:\.\d{1,3}){3}""")
    private val includeBlockPattern = Regex("""\binclude\s*\(([^)]*)\)""")
    private val projectPathPattern = Regex("""\"(:[^\"]+)\"""")

    /**
     * 격리 host가 아닌 URL을 돌려준다. host는 `URI` 파싱 대신 authority에서 직접 뽑는다 — path·query에
     * 템플릿(`${'$'}{...}`)이 있어도 host는 검사된다. host 자체가 템플릿이면 격리를 정적으로 증명할 수
     * 없으므로 위반이다. host가 비어 있으면(`"http://" + host`처럼 이어 붙이는 경우) 연결 대상이 아니라 건너뛴다.
     */
    fun externalHostViolations(source: String): List<String> =
        urlPattern.findAll(source).mapNotNull { match ->
            val host = hostOf(match.value)
            when {
                host.isEmpty() -> null
                host.contains('$') || host.contains('{') -> match.value
                isIsolatedTestHost(host) -> null
                else -> match.value
            }
        }.toList()

    fun isIsolatedTestHost(host: String): Boolean =
        host == "localhost" ||
            host == "0.0.0.0" ||
            host == "::1" ||
            loopbackIpv4Pattern.matches(host) ||
            host.endsWith(".localhost") ||
            host.endsWith(".example") ||
            host.endsWith(".example.com") ||
            host.endsWith(".example.test") ||
            host.endsWith(".invalid") ||
            host.endsWith(".test")

    /** `settings.gradle.kts`의 `include(...)`에 있는 project path를 디렉터리 경로로 돌려준다. `//` 주석은 무시한다. */
    fun includedProjectPaths(settingsText: String): List<String> {
        val withoutComments = settingsText.lineSequence().joinToString("\n") { line -> line.substringBefore("//") }
        val paths =
            includeBlockPattern.findAll(withoutComments)
                .flatMap { block -> projectPathPattern.findAll(block.groupValues[1]) }
                .map { match -> match.groupValues[1].removePrefix(":").replace(':', '/') }
                .toList()
        check(paths.isNotEmpty()) { "settings.gradle.kts has no include(...) project paths" }
        return paths
    }

    fun requireMinimumTargets(
        count: Int,
        minimum: Int,
    ) {
        check(count >= minimum) {
            "Test isolation scanned $count test source files, below the minimum $minimum. The scan target is broken."
        }
    }

    private fun hostOf(url: String): String {
        val authority = url.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' }
        val hostAndPort = authority.substringAfterLast('@')
        val host =
            if (hostAndPort.startsWith("[")) {
                hostAndPort.substringAfter('[').substringBefore(']')
            } else {
                hostAndPort.substringBefore(':')
            }
        return host.lowercase()
    }
}
