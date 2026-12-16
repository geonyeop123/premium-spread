package io.premiumspread.architecture

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TestIsolationScannerTest {
    @Test
    fun `external URL with a template path is a violation`() {
        val source = "val url = \"$SECURE://api.upbit.com/v1/candles/$DOLLAR{pair.symbol}?count=1\""

        assertEquals(listOf("$SECURE://api.upbit.com/v1/candles/$DOLLAR{pair.symbol}?count=1"), TestIsolationScanner.externalHostViolations(source))
    }

    @Test
    fun `template host is a violation because isolation cannot be proven statically`() {
        val source = "val url = \"$PLAIN://$DOLLAR{exchangeHost}/v1/ticker\""

        assertEquals(listOf("$PLAIN://$DOLLAR{exchangeHost}/v1/ticker"), TestIsolationScanner.externalHostViolations(source))
    }

    @Test
    fun `uppercase scheme and later URLs in a delimited list are checked`() {
        val source = "targets: $PLAIN://localhost:8080,$SECURE://api.binance.com/x;${SECURE.uppercase()}://API.UPBIT.COM/v1"

        assertEquals(
            listOf("$SECURE://api.binance.com/x", "${SECURE.uppercase()}://API.UPBIT.COM/v1"),
            TestIsolationScanner.externalHostViolations(source),
        )
    }

    @Test
    fun `only IPv4 loopback literals count as 127 hosts`() {
        val source = "\"$PLAIN://127.attacker.com/a\" \"$PLAIN://127.0.0.1.nip.io/b\" \"$PLAIN://127.0.0.1:9/c\""

        assertEquals(
            listOf("$PLAIN://127.attacker.com/a", "$PLAIN://127.0.0.1.nip.io/b"),
            TestIsolationScanner.externalHostViolations(source),
        )
    }

    @Test
    fun `isolated hosts with template paths or ports are allowed`() {
        val source =
            listOf(
                "\"$PLAIN://localhost:$DOLLAR{server.port}/v1/$DOLLAR{path}\"",
                "\"$SOCKET://127.0.0.1:${DOLLAR}port/ws\"",
                "\"$SECURE://user@mail.example.com/a\"",
                "\"$PLAIN://[::1]:8080/\"",
                "\"$PLAIN://\" + host",
            ).joinToString("\n")

        assertEquals(emptyList(), TestIsolationScanner.externalHostViolations(source))
    }

    @Test
    fun `zero scanned targets fails`() {
        val failure = assertFailsWith<IllegalStateException> { TestIsolationScanner.requireMinimumTargets(count = 0, minimum = 200) }

        assertTrue(failure.message!!.contains("0"), failure.message)
    }

    @Test
    fun `scanned targets below the minimum fail and at the minimum pass`() {
        assertFailsWith<IllegalStateException> { TestIsolationScanner.requireMinimumTargets(count = 199, minimum = 200) }
        TestIsolationScanner.requireMinimumTargets(count = 200, minimum = 200)
    }

    @Test
    fun `module newly included in settings is scanned and commented modules are not`() {
        val settings =
            """
            rootProject.name = "fixture"

            include(
                // apps
                ":apps:api",
                // ":modules:legacy",
                ":supports:brand-new", // added later
            )
            include(":modules:extra")
            """.trimIndent()

        assertEquals(
            listOf("apps/api", "supports/brand-new", "modules/extra"),
            TestIsolationScanner.includedProjectPaths(settings),
        )
    }

    @Test
    fun `settings without include fails`() {
        assertFailsWith<IllegalStateException> { TestIsolationScanner.includedProjectPaths("rootProject.name = \"fixture\"") }
    }

    private companion object {
        // 픽스처 URL이 TestIsolationArchitectureTest 스캔에 걸리지 않도록 scheme을 조립한다.
        val PLAIN = "htt" + "p"
        val SECURE = "htt" + "ps"
        val SOCKET = "w" + "s"
        const val DOLLAR = "$"
    }
}
