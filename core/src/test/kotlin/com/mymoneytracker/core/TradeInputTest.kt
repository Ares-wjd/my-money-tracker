package com.mymoneytracker.core

import com.mymoneytracker.core.model.CostInput
import com.mymoneytracker.core.model.Record
import com.mymoneytracker.core.model.RecordType
import com.mymoneytracker.core.model.TradeInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 체결금액·정산금액 입력 (v2.21, docs/FEATURES.md 1-2, 웹 recordForm.test 와 같은 경우). */
class TradeInputTest {
    private val none = CostInput(null, null, null)
    private val base = Record(accountId = "a", type = RecordType.BUY, date = LocalDate.of(2026, 12, 2), holdingId = "h")

    @Test
    fun quantityTradeAndSettleDecidePriceAndCost() {
        // 3번에 나눠 산 37주: 체결금액 1,234,567원, 정산금액 1,234,752원 → 단가 33,366.67…, 제비용합 185원
        val t = TradeInput(false, 37.0, null, 1_234_567.0, 1_234_752.0, none)
        assertNull(t.problem())
        assertTrue(t.priceLocked)
        assertTrue(t.costTotalLocked)
        assertFalse(t.costPartsLocked)
        assertEquals(1_234_567.0 / 37, t.effectivePrice!!, 1e-9)
        assertEquals(185.0, t.effectiveCost, 1e-9)
        val r = t.applyTo(base)
        assertEquals(1_234_567.0, r.quantity * r.price, 1e-6)
        assertEquals(185.0, r.cost!!, 1e-9)
        assertEquals(0.0, r.fee, 0.0)
        assertEquals(1_234_567.0, r.tradeAmount!!, 0.0)
        assertEquals(1_234_752.0, r.settleAmount!!, 0.0)
        assertFalse(r.needsSettlement)
    }

    @Test
    fun sellCostIsTradeMinusSettle() {
        // 매도: 체결 $1,000.50 · 정산 $999.47 → 제비용합 $1.03, 수수료 1.00 + 세금 0.03 은 맞음
        val t = TradeInput(true, 4.0, null, 1000.5, 999.47, CostInput(null, 1.0, 0.03))
        assertNull(t.problem())
        assertEquals(1.03, t.effectiveCost, 1e-9)
        val r = t.applyTo(base.copy(type = RecordType.SELL))
        assertEquals(1.0, r.fee, 0.0)
        assertEquals(0.03, r.tax, 1e-12)
        assertEquals(1.03, r.cost!!, 1e-9)
        // 수수료 + 세금이 다르면 막는다
        assertEquals("수수료 + 세금이 정산금액으로 계산한 제비용합과 다릅니다.", t.copy(cost = CostInput(null, 1.0, 0.0)).problem())
    }

    @Test
    fun problems() {
        assertEquals("정산금액으로 제비용을 계산하려면 체결금액도 입력하세요.", TradeInput(false, 10.0, 100.0, null, 1010.0, none).problem())
        assertEquals("매수 정산금액이 체결금액보다 작습니다.", TradeInput(false, 10.0, null, 1000.0, 990.0, none).problem())
        assertEquals("매도 정산금액이 체결금액보다 큽니다.", TradeInput(true, 10.0, null, 1000.0, 1010.0, none).problem())
        assertEquals("단가를 입력하세요.", TradeInput(false, 10.0, null, null, null, none).problem())
        assertEquals("수량을 입력하세요.", TradeInput(false, null, null, 1000.0, null, none).problem())
        assertEquals("체결금액은 0보다 커야 합니다.", TradeInput(false, 10.0, null, 0.0, null, none).problem())
    }

    @Test
    fun withoutTradeAmountWorksAsBefore() {
        // 단가만 쓰면 지금과 같고, 제비용이 없으면 정산 전 기록
        val r = TradeInput(false, 10.0, 33_367.0, null, null, none).applyTo(base)
        assertEquals(33_367.0, r.price, 0.0)
        assertNull(r.tradeAmount)
        assertNull(r.settleAmount)
        assertTrue(r.needsSettlement)
        // 제비용을 쓰면 정산 전이 아니다, 한투 기록·초기 보유분·배당도 아니다
        assertFalse(TradeInput(false, 10.0, 33_367.0, null, null, CostInput(50.0, null, null)).applyTo(base).needsSettlement)
        assertFalse(r.copy(externalId = "KIS:1").needsSettlement)
        assertFalse(r.copy(initial = true).needsSettlement)
        assertFalse(r.copy(type = RecordType.DIVIDEND).needsSettlement)
        // 체결금액만 쓰고 정산금액이 없으면 아직 정산 전
        assertTrue(TradeInput(false, 10.0, null, 333_670.0, null, none).applyTo(base).needsSettlement)
        // 제비용이 정말 0원이면 제비용합 0 또는 정산금액 = 체결금액으로 빠진다
        assertFalse(TradeInput(false, 10.0, null, 333_670.0, 333_670.0, none).applyTo(base).needsSettlement)
        assertFalse(TradeInput(false, 10.0, 33_367.0, null, null, CostInput(0.0, null, null)).applyTo(base).needsSettlement)
        assertTrue(TradeInput(false, 10.0, null, 333_670.0, 333_670.0, none).applyTo(base).costConfirmed)
    }
}
