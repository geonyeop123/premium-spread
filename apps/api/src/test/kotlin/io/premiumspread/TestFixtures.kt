package io.premiumspread

import io.premiumspread.domain.BaseEntity
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.member.Member
import io.premiumspread.domain.ownermarket.BoxLevel
import io.premiumspread.domain.ownermarket.PremiumBox
import io.premiumspread.domain.premium.Premium
import io.premiumspread.domain.premium.PremiumSnapshot
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.domain.ticker.Ticker
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

@Suppress("UNCHECKED_CAST")
fun <T : BaseEntity> T.withId(id: Long): T {
    val idField = BaseEntity::class.java.getDeclaredField("id")
    idField.isAccessible = true
    idField.set(this, id)

    val now = Instant.parse("2024-01-01T00:00:00Z")
    val createdAtField = BaseEntity::class.java.getDeclaredField("createdAt")
    createdAtField.isAccessible = true
    createdAtField.set(this, now)

    val updatedAtField = BaseEntity::class.java.getDeclaredField("updatedAt")
    updatedAtField.isAccessible = true
    updatedAtField.set(this, now)

    return this
}

object TickerFixtures {
    fun koreaTicker(
        symbol: String = "BTC",
        exchange: Exchange = Exchange.UPBIT,
        price: BigDecimal = BigDecimal("129555000"),
        observedAt: Instant = Instant.parse("2024-01-01T00:00:00Z"),
        id: Long = 1L,
    ): Ticker = Ticker.create(
            exchange = exchange,
            quote = Quote.coin(Symbol(symbol), Currency.KRW),
            price = price,
            observedAt = observedAt,
        ).withId(id)

    fun foreignTicker(
        symbol: String = "BTC",
        price: BigDecimal = BigDecimal("89277"),
        observedAt: Instant = Instant.parse("2024-01-01T00:00:00Z"),
        id: Long = 2L,
    ): Ticker = Ticker.create(
            exchange = Exchange.BINANCE,
            quote = Quote.coin(Symbol(symbol), Currency.USD),
            price = price,
            observedAt = observedAt,
        ).withId(id)

    fun fxTicker(
        price: BigDecimal = BigDecimal("1432.6"),
        observedAt: Instant = Instant.parse("2024-01-01T00:00:00Z"),
        id: Long = 3L,
    ): Ticker = Ticker.create(
            exchange = Exchange.FX_PROVIDER,
            quote = Quote.fx(Currency.USD, Currency.KRW),
            price = price,
            observedAt = observedAt,
        ).withId(id)
}

object MemberFixtures {
    fun activeMember(
        email: String = "test@example.com",
        encodedPassword: String = "encoded_password",
        id: Long = 1L,
    ): Member = Member.create(
            email = email,
            encodedPassword = encodedPassword,
        ).withId(id)
}

object PremiumFixtures {
    fun premium(
        symbol: String = "BTC",
        koreaTickerId: Long = 1L,
        foreignTickerId: Long = 2L,
        fxTickerId: Long = 3L,
        id: Long = 1L,
    ): Premium {
        val koreaTicker = TickerFixtures.koreaTicker(
            symbol = symbol,
            exchange = Exchange.BITHUMB,
            id = koreaTickerId,
        )
        val foreignTicker = TickerFixtures.foreignTicker(symbol = symbol, id = foreignTickerId)
        val fxTicker = TickerFixtures.fxTicker(id = fxTickerId)
        return Premium.create(koreaTicker, foreignTicker, fxTicker).withId(id)
    }

}

/** Facade unit test 가 stub 반환값으로 쓰는 김프 Read Model. 값이 단언 대상이면 그 값을 인자로 넘긴다. */
object PremiumSnapshotFixtures {
    val BTC: MarketPair = MarketPair.default(Symbol("BTC"))

    fun snapshot(
        pair: MarketPair = BTC,
        premiumRate: BigDecimal = BigDecimal("1.30"),
        koreaPrice: BigDecimal = BigDecimal("129555000"),
        foreignPrice: BigDecimal = BigDecimal("89277"),
        foreignPriceInKrw: BigDecimal = BigDecimal("127916893.2"),
        fxRate: BigDecimal = BigDecimal("1432.6"),
        observedAt: Instant = Instant.parse("2024-01-01T00:00:00Z"),
    ): PremiumSnapshot = PremiumSnapshot(
        pair = pair,
        premiumRate = premiumRate,
        koreaPrice = koreaPrice,
        foreignPrice = foreignPrice,
        foreignPriceInKrw = foreignPriceInKrw,
        fxRate = fxRate,
        observedAt = observedAt,
    )
}

/** 일별 김프 박스. 기본값은 2026-11-30 박스(entry 1.0 · mid 2.0 · exit 3.0 · high 4.0 · low 0.0)다. */
object PremiumBoxFixtures {
    fun box(
        pair: MarketPair = PremiumSnapshotFixtures.BTC,
        boxDate: LocalDate = LocalDate.parse("2026-11-30"),
        windowFrom: Instant = Instant.parse("2026-10-31T00:00:00Z"),
        windowTo: Instant = Instant.parse("2026-11-30T00:00:00Z"),
        entry: BoxLevel = BoxLevel(BigDecimal("0.300"), BigDecimal("1.0")),
        mid: BoxLevel = BoxLevel(BigDecimal("0.500"), BigDecimal("2.0")),
        exit: BoxLevel = BoxLevel(BigDecimal("0.800"), BigDecimal("3.0")),
        high: BigDecimal = BigDecimal("4.0"),
        low: BigDecimal = BigDecimal("0.0"),
        sampleCount: Int = 100,
        expectedCount: Int = 100,
        computedAt: Instant = Instant.parse("2026-11-30T00:05:00Z"),
    ): PremiumBox = PremiumBox(
        pair = pair,
        boxDate = boxDate,
        windowFrom = windowFrom,
        windowTo = windowTo,
        entry = entry,
        mid = mid,
        exit = exit,
        high = high,
        low = low,
        sampleCount = sampleCount,
        expectedCount = expectedCount,
        computedAt = computedAt,
    )
}
