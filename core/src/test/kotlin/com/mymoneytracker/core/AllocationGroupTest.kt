package com.mymoneytracker.core

import com.mymoneytracker.core.model.Holding
import com.mymoneytracker.core.model.InvestmentAccount
import com.mymoneytracker.core.model.Market
import com.mymoneytracker.core.model.Record
import com.mymoneytracker.core.model.RecordType
import com.mymoneytracker.core.portfolio.AllocationCalculator
import com.mymoneytracker.core.portfolio.AllocationGroup
import com.mymoneytracker.core.portfolio.AllocationTarget
import com.mymoneytracker.core.portfolio.GroupMode
import com.mymoneytracker.core.portfolio.PortfolioCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** 비중 자산군 (v2.23, docs/FEATURES.md 1-6, 웹 allocation.test.ts 와 같은 경우). */
class AllocationGroupTest {
    private val day = LocalDate.of(2026, 12, 1)
    private val account = InvestmentAccount(id = "a", name = "ISA")
    private val stock = Holding(id = "s", accountId = "a", name = "주식", code = "STK", market = Market.KR, manualPrice = 100.0)
    private val krx = Holding(id = "g1", accountId = "a", name = "KRX 금현물", code = "GOLD", market = Market.KR, manualPrice = 1000.0)
    private val etf = Holding(id = "g2", accountId = "a", name = "금현물 ETF", code = "GETF", market = Market.KR, manualPrice = 200.0)
    private val records = listOf(
        Record(id = "1", accountId = "a", type = RecordType.BUY, date = day, holdingId = "s", quantity = 80.0, price = 100.0),
        Record(id = "2", accountId = "a", type = RecordType.BUY, date = day, holdingId = "g1", quantity = 1.0, price = 1000.0),
        Record(id = "3", accountId = "a", type = RecordType.BUY, date = day, holdingId = "g2", quantity = 2.0, price = 200.0),
        Record(id = "4", accountId = "a", type = RecordType.CASH_BALANCE, date = day, amount = 0.0),
    )
    private val summary = PortfolioCalculator.summarize(listOf(account), listOf(stock, krx, etf), records, null)
    private val gold = AllocationGroup(id = "g", name = "금", members = listOf("KR:GOLD", "KR:GETF"), buyOrder = listOf("KR:GOLD", "KR:GETF"))
    private fun target(goldPercent: Double, group: AllocationGroup = gold) = AllocationTarget(
        name = "ISA",
        accountIds = listOf("a"),
        targets = mapOf("KR:STK" to 100 - goldPercent, "group:g" to goldPercent),
        groups = listOf(group),
    )

    private fun amounts(trades: List<com.mymoneytracker.core.portfolio.TradeSuggestion>) = trades.associate { it.row.key to it.amountKrw }

    @Test
    fun groupIsOneRowWithMembers() {
        val view = AllocationCalculator.view(target(20.0), summary.accounts, null)
        assertEquals(9400.0, view.totalKrw, 1e-9)
        assertEquals(listOf("KR:STK", "group:g"), view.rows.map { it.key })
        val g = view.rows.last()
        assertEquals("금", g.name)
        assertEquals(1400.0, g.valueKrw, 1e-9)
        assertEquals(0.2, g.targetWeight, 1e-9)
        assertEquals(listOf("KR:GOLD", "KR:GETF"), g.members.map { it.key })
        assertEquals(100.0, target(20.0).targetSum, 1e-9)
    }

    @Test
    fun priorityBuyFillsFirstThenNext() {
        // 금 몫 1,200원: KRX 금현물(1,000원) 1개를 먼저 사고, 남은 200원으로 ETF
        val plan = AllocationCalculator.buyOnly(AllocationCalculator.view(target(20.0), summary.accounts, null), 3400.0)
        assertEquals(mapOf("KR:STK" to 2200.0, "KR:GOLD" to 1000.0, "KR:GETF" to 200.0), amounts(plan.trades))
        assertEquals("금", plan.trades.first { it.row.key == "KR:GOLD" }.groupName)
        assertNull(plan.trades.first { it.row.key == "KR:STK" }.groupName)
        assertEquals(0.0, plan.leftoverKrw, 1e-9)
        // 금 몫이 800원이면 1순위(1,000원)를 못 사서 다음 순위로
        val small = AllocationCalculator.buyOnly(AllocationCalculator.view(target(20.0), summary.accounts, null), 1200.0)
        assertEquals(mapOf("KR:STK" to 400.0, "KR:GETF" to 800.0), amounts(small.trades))
    }

    @Test
    fun ratioBuyFillsMembersByRatio() {
        val ratio = gold.copy(ratios = mapOf("KR:GOLD" to 50.0, "KR:GETF" to 50.0), buyMode = GroupMode.RATIO)
        val plan = AllocationCalculator.buyOnly(AllocationCalculator.view(target(20.0, ratio), summary.accounts, null), 3400.0)
        // ETF(목표 1,280 중 400)가 가장 덜 채워져 먼저, KRX 금현물은 1,000원 단위라 이번엔 못 산다
        assertEquals(mapOf("KR:STK" to 2400.0, "KR:GETF" to 1000.0), amounts(plan.trades))
        // 비율을 다 넣지 않으면 우선순위로 산다
        val half = gold.copy(ratios = mapOf("KR:GOLD" to 50.0), buyMode = GroupMode.RATIO)
        assertEquals(GroupMode.PRIORITY, half.buyBy)
    }

    @Test
    fun rebalanceSellsByPriorityOrRatio() {
        // 금 10%: 목표 940원, 지금 1,400원 → 460원 팔기
        val byPriority = gold.copy(sellOrder = listOf("KR:GETF", "KR:GOLD"))
        val p = AllocationCalculator.rebalance(AllocationCalculator.view(target(10.0, byPriority), summary.accounts, null))
        assertEquals(mapOf("KR:STK" to 400.0, "KR:GETF" to -400.0), amounts(p.trades))
        // 비율 50:50 → 230원씩, KRX 금현물은 1,000원 단위라 0, ETF 는 200원
        val byRatio = gold.copy(ratios = mapOf("KR:GOLD" to 50.0, "KR:GETF" to 50.0), sellMode = GroupMode.RATIO)
        val r = AllocationCalculator.rebalance(AllocationCalculator.view(target(10.0, byRatio), summary.accounts, null))
        assertEquals(mapOf("KR:STK" to 400.0, "KR:GETF" to -200.0), amounts(r.trades))
        // 금 30%: 목표 2,820원 → 1,420원 사기, 우선순위로 KRX 1,000 + ETF 400
        val buy = AllocationCalculator.rebalance(AllocationCalculator.view(target(30.0), summary.accounts, null))
        assertEquals(mapOf("KR:STK" to -1400.0, "KR:GOLD" to 1000.0, "KR:GETF" to 400.0), amounts(buy.trades))
    }
}
