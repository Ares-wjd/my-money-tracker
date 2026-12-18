package com.mymoneytracker.core

import com.mymoneytracker.core.market.MarketSnapshot
import com.mymoneytracker.core.model.Holding
import com.mymoneytracker.core.model.InvestmentAccount
import com.mymoneytracker.core.model.Record
import com.mymoneytracker.core.model.RecordType
import com.mymoneytracker.core.portfolio.DataCheck
import com.mymoneytracker.core.portfolio.PortfolioCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 한투 잔고에 없는 종목 (v2.28, docs/FEATURES.md 1-4-1·1-7): 폰이 넘긴 목록 중 앱 수량이 남은 종목만 알린다. */
class DataCheckBrokerMissingTest {
    private val today = LocalDate.of(2026, 12, 18)
    private val account = InvestmentAccount(id = "a", name = "한투")
    private val held = Holding(id = "h1", accountId = "a", name = "보유 종목", code = "AAA", manualPrice = 10.0, manualPriceDate = today)
    private val sold = Holding(id = "h2", accountId = "a", name = "판 종목", code = "BBB", manualPrice = 10.0, manualPriceDate = today)
    private val records = listOf(
        Record(id = "r1", accountId = "a", type = RecordType.BUY, date = today.minusDays(5), holdingId = "h1", quantity = 1.5, price = 10.0, createdAt = 1),
        Record(id = "r2", accountId = "a", type = RecordType.BUY, date = today.minusDays(5), holdingId = "h2", quantity = 2.0, price = 10.0, createdAt = 2),
        Record(id = "r3", accountId = "a", type = RecordType.SELL, date = today.minusDays(1), holdingId = "h2", quantity = 2.0, price = 12.0, createdAt = 3),
    )

    private fun check(missing: Set<String>): List<DataCheck.Issue> {
        val summary = PortfolioCalculator.summarize(listOf(account), listOf(held, sold), records, null)
        return DataCheck.check(listOf(account), listOf(held, sold), records, summary, MarketSnapshot(), today, missing)
    }

    @Test
    fun remainingQuantityIsReported() {
        val issues = check(setOf("h1")).filter { it.kind == DataCheck.Kind.BROKER_MISSING }
        assertEquals(listOf("BROKER_MISSING:h1"), issues.map { it.key })
        assertEquals("h1", issues.single().holdingId)
        assertTrue(issues.single().detail.startsWith("한투 · 보유 종목 · 앱 1.5주, 한투 잔고 0주 · 매도 기록이 빠진 것 같아요"))
    }

    @Test
    fun zeroQuantityIsNotReported() {
        // 목록에 있어도 지금 앱 수량이 0 이면 (매도 기록이 들어옴) 알리지 않는다
        assertTrue(check(setOf("h2")).none { it.kind == DataCheck.Kind.BROKER_MISSING })
    }

    @Test
    fun noListNoIssue() {
        assertTrue(check(emptySet()).none { it.kind == DataCheck.Kind.BROKER_MISSING })
    }
}
