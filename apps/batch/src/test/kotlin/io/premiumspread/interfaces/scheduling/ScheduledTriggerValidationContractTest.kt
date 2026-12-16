package io.premiumspread.interfaces.scheduling

import io.premiumspread.config.AccountObservationRetentionProperties
import io.premiumspread.config.NotificationDeliveryProperties
import io.premiumspread.config.NotificationRetentionProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.SoftAssertions
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.core.type.classreading.CachingMetadataReaderFactory
import org.springframework.scheduling.annotation.Scheduled

/**
 * 모든 `@Scheduled` trigger 가 기동 시점에 검증되는지 보는 계약 (#220 AC4c).
 *
 * trigger 값은 `@Scheduled` 의 placeholder 로 읽힌다. 그 키를 검증하는 typed properties 가 없으면
 * `fixed-rate=0s` 같은 값이 기동을 통과하고 런타임에서야 깨진다. 이 테스트는 scheduler package 의
 * 모든 `@Scheduled` 에서 placeholder 키를 모아, 키마다 그 키를 바인딩하는 소유 properties 에
 * 잘못된 값을 넣었을 때 context 가 실패하는지 본다. 키가 어느 properties 에도 매핑되지 않으면
 * 값이 무시돼 context 가 뜨므로 이 테스트가 깨진다 — 새 trigger 를 검증 없이 추가하면 여기서 잡힌다.
 *
 * 소유 properties 는 prefix 로 정한다. `batch.scheduling.*` 은 [BatchSchedulingProperties] 이고, 운영 env 와
 * runbook 이 쓰는 기존 키를 옮기지 않으려고 poll·scrub·retention 세 trigger 는 각자 소유 properties 가 검증한다.
 */
class ScheduledTriggerValidationContractTest {
    @Test
    fun `scheduler package 의 모든 @Scheduled placeholder 키는 소유 properties 가 잘못된 값을 거부한다`() {
        val triggers = scheduledTriggers()

        // 스캔이 비어 조용히 통과하는 것을 막는 하한이다. 개별 소유 properties 로 가는 키도 실제로 모였는지 본다.
        assertThat(triggers.map { it.scheduler }.distinct()).hasSizeGreaterThanOrEqualTo(MIN_SCHEDULERS)
        assertThat(triggers.map { it.key }).contains(
            "batch.scheduling.account-pnl-monitor.fixed-rate",
            "batch.scheduling.account-realized-pnl.fixed-rate",
            "notification.delivery.poll-interval",
            "notification.delivery.scrub-interval",
            "account-pnl-monitor.position-history.retention.interval",
        )

        ApplicationContextRunner().withUserConfiguration(OwnerPropertiesBinding::class.java).run { ctx ->
            assertThat(ctx).describedAs("기본값만으로는 기동한다").hasNotFailed()
        }
        SoftAssertions.assertSoftly { softly ->
            triggers.forEach { trigger ->
                softly.assertThat(OWNER_PREFIXES.any { trigger.key.startsWith(it) })
                    .describedAs("${trigger.scheduler}: ${trigger.key} 를 검증하는 소유 properties 가 없다")
                    .isTrue()
                ApplicationContextRunner()
                    .withUserConfiguration(OwnerPropertiesBinding::class.java)
                    .withPropertyValues("${trigger.key}=${trigger.kind.invalidValue}")
                    .run { ctx ->
                        softly.assertThat(ctx.startupFailure)
                            .describedAs("${trigger.scheduler}: ${trigger.key}=${trigger.kind.invalidValue} 는 기동을 막아야 한다")
                            .isNotNull()
                    }
            }
        }
    }

    private fun scheduledTriggers(): List<Trigger> {
        // component scan 은 `@Conditional` 을 평가해 조건부 scheduler 를 빼므로 쓰지 않는다. class 파일을 직접 읽는다.
        // `@Component` 여부와 무관하게 package 의 모든 main class 를 보므로 `@Bean` 으로 등록되는 scheduler 도 빠지지 않는다.
        val resolver = PathMatchingResourcePatternResolver()
        val readers = CachingMetadataReaderFactory(resolver)
        val classNames = resolver.getResources("classpath*:${SCHEDULER_PACKAGE.replace('.', '/')}/*.class")
            .map { readers.getMetadataReader(it).classMetadata.className }
            .filterNot { it.substringBefore('$').endsWith("Test") }
        return classNames.flatMap { className ->
            val type = Class.forName(className)
            type.declaredMethods.flatMap { method ->
                AnnotatedElementUtils.findMergedRepeatableAnnotations(method, Scheduled::class.java).flatMap { scheduled ->
                    listOf(
                        TriggerKind.CRON to scheduled.cron,
                        TriggerKind.ZONE to scheduled.zone,
                        TriggerKind.PERIOD to scheduled.fixedRateString,
                        TriggerKind.PERIOD to scheduled.fixedDelayString,
                        TriggerKind.INITIAL_DELAY to scheduled.initialDelayString,
                    ).flatMap { (kind, expression) ->
                        PLACEHOLDER.findAll(expression).map { Trigger(type.simpleName, it.groupValues[1], kind) }.toList()
                    }
                }
            }
        }.distinct()
    }

    private data class Trigger(val scheduler: String, val key: String, val kind: TriggerKind)

    /** 각 trigger 종류에서 기동을 막아야 하는 값이다. 시작 지연은 0 이 허용되므로 음수를 쓴다. */
    private enum class TriggerKind(val invalidValue: String) {
        CRON("not-a-cron"),
        ZONE(""),
        PERIOD("0s"),
        INITIAL_DELAY("-1s"),
    }

    @EnableConfigurationProperties(
        BatchSchedulingProperties::class,
        NotificationDeliveryProperties::class,
        NotificationRetentionProperties::class,
        AccountObservationRetentionProperties::class,
    )
    class OwnerPropertiesBinding

    private companion object {
        const val SCHEDULER_PACKAGE = "io.premiumspread.interfaces.scheduling"
        const val MIN_SCHEDULERS = 17
        val PLACEHOLDER = Regex("""\$\{([^:}]+)""")
        val OWNER_PREFIXES = listOf(
            "batch.scheduling.",
            "notification.delivery.",
            "account-pnl-monitor.position-history.retention.",
        )
    }
}
