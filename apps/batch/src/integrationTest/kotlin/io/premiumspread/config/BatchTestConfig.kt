package io.premiumspread.config

import io.premiumspread.infrastructure.batch.exchange.ExchangeRateClient
import io.premiumspread.infrastructure.batch.exchange.ExchangeRateClientProperties
import io.micrometer.core.instrument.MeterRegistry
import okhttp3.mockwebserver.MockWebServer
import org.springframework.beans.factory.InitializingBean
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.reactive.function.client.WebClient

@TestConfiguration
class BatchTestConfig {

    companion object {
        val BATCH_TABLES = listOf(
            "notification_delivery", "notification_subscription", "trade_preparation", "member",
            "exchange_rate",
            "ticker_minute", "ticker_hour", "ticker_day",
            "premium_minute", "premium_hour", "premium_day",
            "account_pnl_mail", "account_pnl_monitor_state",
            "account_foreign_leg_observation", "account_korea_leg_observation", "account_pnl_observation_breakdown",
            "account_pnl_observation", "account_position_event", "account_position_episode",
            "premium_box_baseline", "owner_market_alert_state", "account_pnl_latest",
        )
    }

    @Bean
    fun batchSchemaInitializer(jdbcTemplate: JdbcTemplate) = InitializingBean {
        jdbcTemplate.execute("SET time_zone = '+00:00'")
        val sql = ClassPathResource("batch-schema.sql").inputStream.bufferedReader().readText()
        sql.split(";")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .forEach { jdbcTemplate.execute(it) }
    }

    @Bean
    fun exchangeRateMockServer() = MockWebServer().apply { start() }

    @Bean
    @Primary
    fun exchangeRateClient(exchangeRateMockServer: MockWebServer, meterRegistry: MeterRegistry): ExchangeRateClient =
        ExchangeRateClient(
            WebClient.create(exchangeRateMockServer.url("/").toString()),
            meterRegistry,
            ExchangeRateClientProperties(apiKey = "test-dummy-key", maxRetries = 2),
        )
}
