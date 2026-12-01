package io.premiumspread.interfaces.api.premium

import io.premiumspread.application.premium.PremiumCriteria
import io.premiumspread.application.premium.PremiumFacade
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant
import java.time.LocalDate

@RestController
@RequestMapping("/api/v1/premiums")
class PremiumController(private val premiumFacade: PremiumFacade) {

    @PostMapping("/calculate/{symbol}")
    fun calculate(@PathVariable symbol: String): ResponseEntity<PremiumResponse.Detail> {
        val result = premiumFacade.calculateAndSave(PremiumCriteria.Create(symbol))
        return ResponseEntity.ok(PremiumResponse.Detail.from(result))
    }

    @GetMapping("/current/{symbol}")
    fun getCurrent(@PathVariable symbol: String): ResponseEntity<PremiumResponse.Current> {
        val result = premiumFacade.findCurrent(PremiumCriteria.FindCurrent(symbol))
        return ResponseEntity.ok(PremiumResponse.Current.from(result))
    }

    @GetMapping("/history/{symbol}")
    fun findAllArchived(
        @PathVariable symbol: String,
        @RequestParam from: Instant,
        @RequestParam to: Instant,
    ): ResponseEntity<List<PremiumResponse.Detail>> {
        val result = premiumFacade.findByPeriod(PremiumCriteria.FindHistory(symbol, from, to))
        return ResponseEntity.ok(result.items.map { PremiumResponse.Detail.from(it) })
    }

    @GetMapping("/aggregation/{symbol}")
    fun getAggregation(
        @PathVariable symbol: String,
        @RequestParam interval: String,
        @RequestParam from: Instant,
        @RequestParam to: Instant,
    ): ResponseEntity<PremiumResponse.AggregationPage> {
        val result = premiumFacade.findAggregation(PremiumCriteria.FindAggregation(symbol, interval, from, to))
        return ResponseEntity.ok(
            PremiumResponse.AggregationPage(
                data = result.data.map { PremiumResponse.Aggregation.from(it) },
                hasMore = result.hasMore,
            ),
        )
    }

    @GetMapping("/box/{symbol}")
    fun getBoxes(
        @PathVariable symbol: String,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate,
    ): ResponseEntity<PremiumResponse.BoxRange> {
        val result = premiumFacade.findBoxes(PremiumCriteria.FindBoxes(symbol, from, to))
        return ResponseEntity.ok(PremiumResponse.BoxRange.from(result))
    }

    @GetMapping("/box/{symbol}/today")
    fun getTodayBox(@PathVariable symbol: String): ResponseEntity<PremiumResponse.BoxToday> {
        val result = premiumFacade.findTodayBox(PremiumCriteria.FindTodayBox(symbol))
        return ResponseEntity.ok(PremiumResponse.BoxToday.from(result))
    }
}
