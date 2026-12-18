package com.mymoneytracker.core

import com.mymoneytracker.core.model.Holding
import com.mymoneytracker.core.model.InvestmentAccount
import com.mymoneytracker.core.model.Market
import com.mymoneytracker.core.model.Record
import com.mymoneytracker.core.model.RecordType
import com.mymoneytracker.core.portfolio.AllocationCalculator
import com.mymoneytracker.core.portfolio.AllocationGroup
import com.mymoneytracker.core.portfolio.AllocationTarget
import com.mymoneytracker.core.portfolio.PortfolioCalculator
import com.mymoneytracker.core.portfolio.TradeSuggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 비중 계좌 간 이체 묶음 (v2.24, docs/FEATURES.md 1-6, 웹 allocationPool.test.ts 와 같은 경우). */
class AllocationPoolTest {
    private val day = LocalDate.of(2026, 12, 1)
    private val isa = InvestmentAccount(id = "a", name = "ISA")
    private val pension = InvestmentAccount(id = "p", name = "연금")
    private val goldAcc = InvestmentAccount(id = "k", name = "금현물")
    private val stock = Holding(id = "s", accountId = "a", name = "주식", code = "STK", market = Market.KR, manualPrice = 100.0)
    private val etf = Holding(id = "e", accountId = "a", name = "금현물 ETF", code = "GETF", market = Market.KR, manualPrice = 200.0)
    private val bond = Holding(id = "b", accountId = "p", name = "채권", code = "BOND", market = Market.KR, manualPrice = 100.0)
    private val krx = Holding(id = "g", accountId = "k", name = "KRX 금현물", code = "GOLD", market = Market.KR, manualPrice = 1000.0)
    private val records = listOf(
        Record(id = "1", accountId = "a", type = RecordType.BUY, date = day, holdingId = "s", quantity = 40.0, price = 100.0),
        Record(id = "2", accountId = "a", type = RecordType.BUY, date = day, holdingId = "e", quantity = 2.0, price = 200.0),
        Record(id = "3", accountId = "p", type = RecordType.BUY, date = day, holdingId = "b", quantity = 30.0, price = 100.0),
        Record(id = "4", accountId = "k", type = RecordType.BUY, date = day, holdingId = "g", quantity = 1.0, price = 1000.0),
    ) + listOf("a", "p", "k").map { Record(id = "c$it", accountId = it, type = RecordType.CASH_BALANCE, date = day, amount = 0.0) }
    private val summary = PortfolioCalculator.summarize(listOf(isa, pension, goldAcc), listOf(stock, etf, bond, krx), records, null)
    private val gold = AllocationGroup(id = "g", name = "금", members = listOf("KR:GOLD", "KR:GETF"), buyOrder = listOf("KR:GOLD", "KR:GETF"))
    private fun target(stk: Double, bnd: Double, gld: Double, pools: Map<String, Int> = mapOf("a" to 1, "p" to 2, "k" to 3), buyIn: Map<String, List<String>> = emptyMap()) =
        AllocationTarget(
            name = "전체",
            accountIds = listOf("a", "p", "k"),
            targets = mapOf("KR:STK" to stk, "KR:BOND" to bnd, "group:g" to gld),
            groups = listOf(gold),
            pools = pools,
            buyIn = buyIn,
        )

    private fun byPool(trades: List<TradeSuggestion>) = trades.associate { (it.row.key to it.pool) to it.amountKrw }

    @Test
    fun poolsAndBuyableAccounts() {
        val view = AllocationCalculator.view(target(50.0, 30.0, 20.0), summary.accounts, null)
        assertTrue(view.split)
        assertEquals(listOf("ISA", "연금", "금현물"), view.pools.map { it.label })
        val g = view.rows.first { it.isGroup }
        assertEquals(setOf("k"), g.members.first { it.key == "KR:GOLD" }.buyAccounts)
        assertEquals(setOf("a", "k"), g.buyAccounts)
        // 묶음을 나누지 않으면 한 묶음 (지금처럼)
        assertFalse(AllocationCalculator.view(target(50.0, 30.0, 20.0, pools = emptyMap()), summary.accounts, null).split)
        // 모두 같은 묶음이어도 한 묶음
        assertFalse(AllocationCalculator.view(target(50.0, 30.0, 20.0, pools = mapOf("a" to 1, "p" to 1, "k" to 1)), summary.accounts, null).split)
    }

    @Test
    fun buyEachPoolWithItsOwnMoney() {
        val view = AllocationCalculator.view(target(50.0, 30.0, 20.0), summary.accounts, null)
        val plan = AllocationCalculator.buyOnly(view, 0.0, poolInputs = mapOf(1 to 1000.0, 2 to 600.0, 3 to 1000.0))
        // 연금은 채권만, 금현물 계좌는 KRX 금현물만, ISA 는 (금이 이미 채워져) 주식
        assertEquals(mapOf(("KR:BOND" to 2) to 600.0, ("KR:GOLD" to 3) to 1000.0, ("KR:STK" to 1) to 1000.0), byPool(plan.trades))
        assertEquals(0.0, plan.leftoverKrw, 1e-9)
        assertEquals(2600.0, plan.poolKrw, 1e-9)
    }

    @Test
    fun rebalanceStaysInsidePools() {
        // 채권을 판 연금 돈은 연금 밖으로 못 옮겨 남고, 주식·금은 다 못 채운다
        val view = AllocationCalculator.view(target(50.0, 30.0, 20.0), summary.accounts, null)
        val plan = AllocationCalculator.rebalance(view)
        assertEquals(mapOf(("KR:BOND" to 2) to -400.0), byPool(plan.trades))
        assertEquals(400.0, plan.leftoverByPool[2]!!, 1e-9)
        assertEquals(mapOf("KR:STK" to 200.0, "group:g" to 280.0), plan.unfilled.associate { it.first.key to it.second })
        // ISA 에서 판 주식 돈으로 ISA 의 금현물 ETF 를 산다
        val inside = AllocationCalculator.rebalance(AllocationCalculator.view(target(40.0, 30.0, 30.0), summary.accounts, null))
        assertEquals(mapOf(("KR:STK" to 1) to -600.0, ("KR:BOND" to 2) to -400.0, ("KR:GETF" to 1) to 600.0), byPool(inside.trades))
        assertEquals(520.0, inside.unfilled.single { it.first.key == "group:g" }.second, 1e-9)
        // 살 계좌를 바꾸면 (주식을 연금에서도) 연금 돈으로 주식을 산다
        val moved = AllocationCalculator.rebalance(
            AllocationCalculator.view(target(50.0, 30.0, 20.0, buyIn = mapOf("KR:STK" to listOf("a", "p"))), summary.accounts, null),
        )
        assertEquals(mapOf(("KR:BOND" to 2) to -400.0, ("KR:STK" to 2) to 200.0), byPool(moved.trades))
        assertEquals(200.0, moved.leftoverByPool[2]!!, 1e-9)
    }
}
