package com.mymoneytracker.core.portfolio

import com.mymoneytracker.core.model.Currency
import com.mymoneytracker.core.model.Holding
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/**
 * 비중 설정: 대상 계좌들의 종목별 목표 비중(%).
 * [targets] 의 키는 [AllocationCalculator.keyOf] (시장:코드, 코드 없으면 id:종목ID), 예수금은 [AllocationCalculator.CASH].
 */
data class AllocationTarget(
    val id: String = "",
    val name: String,
    val accountIds: List<String>,
    /** 종목 키 → 목표 비중 (%, 0~100). */
    val targets: Map<String, Double>,
    /** 예수금을 비중에 넣을지. */
    val includeCash: Boolean = false,
    /** 허용 범위의 절대 기준 A (%p). 0 이면 쓰지 않음. 예전 "차이 강조 기준". */
    val threshold: Double = AllocationCalculator.DEFAULT_ABSOLUTE,
    val createdAt: Long = 0L,
    /** 비중 계산에서 뺄 종목 키 (대상 계좌에 있어도 계산하지 않는다). */
    val excluded: List<String> = emptyList(),
    /** 계좌에 없는(아직 안 산) 종목을 직접 추가할 때의 이름: 종목 키 → 이름. */
    val names: Map<String, String> = emptyMap(),
    /** 매수 단위: 종목 키 → 금액 단위(원). 없거나 0 이면 1주 단위. */
    val units: Map<String, Double> = emptyMap(),
    /** 직접 입력한 현재가 (계좌에 없는 종목): 종목 키 → 1주 가격 (국내 원, 해외 달러). */
    val prices: Map<String, Double> = emptyMap(),
    /** 지금 매수 안 함: 비중 표에는 보이지만 매수 계산기에서 빼는 종목 키 (예: 비상장). */
    val noBuy: List<String> = emptyList(),
    /** 허용 범위의 상대 기준 R (%, 0~100). null·0 이면 쓰지 않음 (예전 설정은 null). 상단을 따로 쓰면 하단 기준. */
    val relative: Double? = AllocationCalculator.DEFAULT_RELATIVE,
    /** 상단(초과) 기준을 따로 쓸 때만. null 이면 상단·하단 같은 기준 ([threshold]·[relative]). */
    val upper: ToleranceRule? = null,
    /** 자산군 (v2.23): 여러 종목을 묶어 목표 하나로. 목표는 [targets] 의 [AllocationGroup.key]. */
    val groups: List<AllocationGroup> = emptyList(),
    /** 계좌 간 이체 묶음 (v2.24): 계좌 id → 묶음 번호. 비어 있으면 모든 대상 계좌가 한 묶음 (서로 이체 가능). */
    val pools: Map<String, Int> = emptyMap(),
    /** 살 수 있는 계좌를 기본값(그 종목이 등록된 대상 계좌)과 다르게 정한 종목 (v2.24): 종목 키 → 계좌 id. */
    val buyIn: Map<String, List<String>> = emptyMap(),
) {
    /** 계좌의 이체 묶음 번호 (묶음을 나누지 않았으면 모두 0, 나눴는데 빠진 계좌는 혼자 한 묶음). */
    fun poolOf(accountId: String): Int =
        if (pools.isEmpty()) 0 else pools[accountId] ?: (-1 - accountIds.indexOf(accountId).coerceAtLeast(0))

    /** 자산군에 묶인 종목 키 → 자산군. */
    val groupOf: Map<String, AllocationGroup> get() = groups.flatMap { g -> g.members.map { it to g } }.toMap()

    /** 하단(부족) 기준 (상단·하단이 같으면 공통 기준). */
    val lower: ToleranceRule get() = ToleranceRule(threshold, relative)

    /** 상단(초과) 기준. */
    val upperRule: ToleranceRule get() = upper ?: lower
    /** 목표 합계 (자산군에 묶인 종목의 예전 목표는 빼고 자산군 목표로). */
    val targetSum: Double get() {
        val members = groupOf.keys
        return targets.filterKeys { (includeCash || it != AllocationCalculator.CASH) && it !in members }.values.sum()
    }
}

/** 자산군 안에서 사고팔 종목을 정하는 방식 (v2.23): 자산군 안 비율대로 · 우선 순서대로. */
enum class GroupMode { RATIO, PRIORITY }

/**
 * 자산군 (v2.23): 여러 종목([members], 종목 키)을 묶어 목표 비중 하나로 본다 (예: 금 = KRX 금현물 + 금현물 ETF).
 * [ratios] 자산군 안 비율 (종목 키 → %, 합계 100, 선택), [buyMode]·[buyOrder] 매수 방식·우선 순서, [sellMode]·[sellOrder] 매도 방식·우선 순서.
 */
data class AllocationGroup(
    val id: String,
    val name: String,
    val members: List<String>,
    val ratios: Map<String, Double> = emptyMap(),
    val buyMode: GroupMode = GroupMode.PRIORITY,
    val buyOrder: List<String> = emptyList(),
    val sellMode: GroupMode = GroupMode.PRIORITY,
    val sellOrder: List<String> = emptyList(),
) {
    /** 목표([AllocationTarget.targets])·비중 표에서 쓰는 키. */
    val key: String get() = AllocationCalculator.GROUP_PREFIX + id

    /** 자산군 안 비율을 다 넣었는지 (합계 100%). */
    val hasRatios: Boolean get() = abs(members.sumOf { ratios[it] ?: 0.0 } - 100) < 0.01

    /** 자산군 안 비율 (0~1, 비율을 넣지 않았으면 0). */
    fun ratioOf(key: String): Double = if (hasRatios) (ratios[key] ?: 0.0) / 100 else 0.0

    /** 우선 순서 (순서에 없는 종목은 묶은 순서대로 뒤에). */
    fun ordered(order: List<String>): List<String> = order.filter { it in members }.distinct() + members.filter { it !in order }

    /** 실제로 쓰는 매수·매도 방식 (비율을 다 넣지 않았으면 우선순위). */
    val buyBy: GroupMode get() = if (buyMode == GroupMode.RATIO && hasRatios) GroupMode.RATIO else GroupMode.PRIORITY
    val sellBy: GroupMode get() = if (sellMode == GroupMode.RATIO && hasRatios) GroupMode.RATIO else GroupMode.PRIORITY
}

/** 허용 범위 기준: 허용 편차 = min(절대 [threshold] %p, 목표 × 상대 [relative] %). 0·null 인 기준은 쓰지 않는다. */
data class ToleranceRule(val threshold: Double, val relative: Double?) {
    /** 허용 편차 (%p). 쓰는 기준이 없으면 null. [weightPercent] 는 목표 비중 W (%). */
    fun band(weightPercent: Double): Double? =
        listOfNotNull(threshold.takeIf { it > 0 }, relative?.takeIf { it > 0 }?.let { weightPercent * it / 100 }).minOrNull()

    /** 쓰는 기준이 있는지. */
    val isSet: Boolean get() = threshold > 0 || (relative ?: 0.0) > 0
}

/** 비중 표의 한 줄 (종목 하나 또는 예수금). 비중은 0~1. */
data class AllocationRow(
    val key: String,
    val name: String,
    /** 대표 종목 (티커 배지·현재가용). 예수금이면 null. */
    val holding: Holding?,
    val quantity: Double,
    val valueKrw: Double,
    /** 1주 원화 가격 (계산기 주 수용). 없으면 null. */
    val priceKrw: Double?,
    /** 1주 현지 통화 가격. */
    val priceLocal: Double?,
    val currentWeight: Double,
    val targetWeight: Double,
    /** 자산군 줄이면 그 자산군 (v2.23). */
    val group: AllocationGroup? = null,
    /** 자산군 줄의 묶인 종목 줄 (목표는 자산군 목표 × 자산군 안 비율, 비율이 없으면 0). */
    val members: List<AllocationRow> = emptyList(),
    /** 계좌별 평가금 (v2.24, 이체 묶음별 매도용). */
    val valueByAccount: Map<String, Double> = emptyMap(),
    /** 이 종목을 살 수 있는 대상 계좌 (v2.24). 자산군 줄은 묶인 종목 중 하나라도 살 수 있는 계좌. */
    val buyAccounts: Set<String> = emptySet(),
) {
    val isGroup: Boolean get() = group != null

    /** 이체 묶음 [pool] 에서 살 수 있는지 (예수금은 어느 묶음이든). */
    fun canBuyIn(pool: AllocationPool): Boolean = isCash || buyAccounts.any { it in pool.accountIds }

    /** 이체 묶음 [pool] 계좌들의 평가금. */
    fun valueIn(pool: AllocationPool): Double = pool.accountIds.sumOf { valueByAccount[it] ?: 0.0 }

    /** 실제 − 목표 (%p). */
    val diffPoints: Double get() = (currentWeight - targetWeight) * 100
    val isCash: Boolean get() = key == AllocationCalculator.CASH

    /** 해외 종목인지 (계산기에서 달러 금액도 보여줄지). */
    val isForeign: Boolean get() = holding?.currency == Currency.USD ||
        key.startsWith(AllocationCalculator.US_PREFIX) || key.startsWith(AllocationCalculator.MANUAL_US_PREFIX)
}

/** 계좌 간 이체 묶음 (v2.24): 묶음 번호, 계좌 id, 화면 이름(계좌 이름들), 그 계좌들의 예수금(원화). */
data class AllocationPool(val id: Int, val accountIds: List<String>, val label: String, val cashKrw: Double)

data class AllocationView(
    val target: AllocationTarget,
    /** 목표가 큰 순, 같으면 평가금이 큰 순. */
    val rows: List<AllocationRow>,
    val totalKrw: Double,
    /** 현재가가 없어 평가금에서 빠진 종목이 있는지. */
    val missingPrice: Boolean,
    /** 대상 계좌들의 현재 예수금 (원화, 달러는 환율로). 비중에 넣지 않아도 계산기에서 쓸 수 있다. */
    val cashKrw: Double = 0.0,
    /** 계좌 간 이체 묶음 (v2.24). 묶음을 나누지 않았으면 하나. */
    val pools: List<AllocationPool> = emptyList(),
) {
    /** 이체 묶음이 둘 이상인지 (계좌 사이에 돈을 옮길 수 없는 계산). */
    val split: Boolean get() = pools.size > 1

    /** 하단 허용 편차 (%p): min(A, W × R). 쓰는 기준이 없으면 null. */
    fun lowerBand(row: AllocationRow): Double? = target.lower.band(row.targetWeight * 100)

    /** 상단 허용 편차 (%p). */
    fun upperBand(row: AllocationRow): Double? = target.upperRule.band(row.targetWeight * 100)

    /** 허용 범위 (하한, 상한) %. */
    fun range(row: AllocationRow): Pair<Double, Double>? {
        val low = lowerBand(row) ?: return null
        val high = upperBand(row) ?: return null
        val w = row.targetWeight * 100
        return max(0.0, w - low) to w + high
    }

    /** 강조할 줄: 허용 범위를 벗어남 (초과는 상단, 부족은 하단 편차 이상). 목표 0% 는 강조하지 않는다. */
    fun highlighted(row: AllocationRow): Boolean {
        if (row.targetWeight <= 0) return false
        val diff = row.diffPoints
        val b = (if (diff > 0) upperBand(row) else lowerBand(row)) ?: return false
        return abs(diff) >= b - 1e-9
    }
}

/**
 * 계산기 결과 한 줄: 살(+)/팔(−) 원화 금액과 주 수.
 * [shares] 는 1주 단위면 정확한 주 수, 금액 단위면 대략 주 수(소수), 가격을 모르면 null. [fractional] 은 금액 단위인지.
 */
data class TradeSuggestion(
    val row: AllocationRow,
    val amountKrw: Double,
    val shares: Double?,
    val fractional: Boolean = false,
    /** 자산군에 묶인 종목이면 그 자산군 이름 (v2.23, 계산기에서 자산군 아래에 보여줌). */
    val groupName: String? = null,
    /** 이체 묶음을 나눴을 때 사고팔 묶음 번호 (v2.24). */
    val pool: Int? = null,
)

/**
 * 사고팔기 계산의 해외 양도세 한도. [realizedKrw] 올해 해외 실현손익(원), [averageCostKrw] 종목 키 → 원화 평균단가(1주),
 * [limitKrw] 계산 한도 (기본 240만원), [estimated] 환율이 없는 날을 최신 환율로 추정했는지.
 */
data class TaxLimit(
    val realizedKrw: Double,
    val averageCostKrw: Map<String, Double>,
    val limitKrw: Double = OverseasTax.LIMIT_KRW,
    val estimated: Boolean = false,
)

/** 한도 적용 결과: 올해 실현손익, 이번 매도로 생기는 이익(손실은 −), 한도, 줄인 매도 (종목, 줄인 금액 원). */
data class TaxResult(
    val realizedKrw: Double,
    val plannedGainKrw: Double,
    val limitKrw: Double,
    val reduced: List<Pair<AllocationRow, Double>>,
    val estimated: Boolean,
) {
    val totalKrw: Double get() = realizedKrw + plannedGainKrw
}

/** 사고팔기 결과. [tax] 는 양도세 한도를 적용했을 때만. */
data class RebalancePlan(
    val trades: List<TradeSuggestion>,
    val tax: TaxResult?,
    /** 이체 묶음을 나눴을 때 (v2.24): 계좌 사이에 옮길 수 없어 다 채우지 못한 종목과 그 금액(원). */
    val unfilled: List<Pair<AllocationRow, Double>> = emptyList(),
    /** 이체 묶음을 나눴을 때: 묶음별로 쓰지 못하고 남는 돈. */
    val leftoverByPool: Map<Int, Double> = emptyMap(),
)

/** 매수 계산기 결과: 종목별 살 금액, 단위 때문에 남는 돈, 계산에 쓴 돈(넣을 돈 + 쓴 예수금)과 그중 예수금. */
data class BuyPlan(
    val trades: List<TradeSuggestion>,
    val leftoverKrw: Double,
    val poolKrw: Double = 0.0,
    val cashUsedKrw: Double = 0.0,
    /** 이체 묶음을 나눴을 때 (v2.24): 묶음별 남는 돈. */
    val leftoverByPool: Map<Int, Double> = emptyMap(),
)

object AllocationCalculator {
    /** 5/25 룰: 절대 5%p, 상대 25%. */
    const val DEFAULT_ABSOLUTE = 5.0
    const val DEFAULT_RELATIVE = 25.0

    /** 하단(또는 공통) 허용 편차 (%p) = min(A, W × R). [weightPercent] 는 목표 비중 W (%). 쓰는 기준이 없으면 null. */
    fun band(target: AllocationTarget, weightPercent: Double): Double? = target.lower.band(weightPercent)

    const val CASH = "CASH"
    /** 자산군 키 앞부분 (v2.23). */
    const val GROUP_PREFIX = "group:"
    const val KR_PREFIX = "KR:"
    const val US_PREFIX = "US:"
    /** 종목코드 없이 직접 추가한 종목의 키 앞부분. */
    const val MANUAL_KR_PREFIX = "manual-kr:"
    const val MANUAL_US_PREFIX = "manual-us:"

    /**
     * 종목 키: 같은 종목이 여러 계좌에 있어도 같은 키. 국내 "KR:코드", 해외 "US:티커" (거래소는 구분하지 않는다 —
     * 직접 추가한 종목과 나중에 계좌에 추가한 종목이 거래소 선택과 상관없이 연결되도록). 코드가 없는 펀드·채권은 종목 하나로.
     */
    fun keyOf(holding: Holding): String = when {
        holding.code.isBlank() -> "id:${holding.id}"
        else -> manualKey(holding.currency == Currency.USD, holding.code)
    }

    /** 직접 추가하는 종목의 키 (keyOf 와 같은 규칙). */
    fun manualKey(foreign: Boolean, code: String): String =
        (if (foreign) US_PREFIX else KR_PREFIX) + code.trim().uppercase()

    /** 종목코드 없이 직접 추가하는 종목의 키 (계좌 종목과 자동 연결되지 않는다). */
    fun codelessKey(foreign: Boolean, id: String): String = (if (foreign) MANUAL_US_PREFIX else MANUAL_KR_PREFIX) + id

    /** 종목코드 없이 직접 추가한 종목인지. */
    fun isCodeless(key: String): Boolean = key.startsWith(MANUAL_KR_PREFIX) || key.startsWith(MANUAL_US_PREFIX)

    /** 대상 계좌들의 종목을 합쳐 실제·목표 비중을 계산한다. */
    fun view(target: AllocationTarget, accounts: List<AccountSummary>, usdKrw: Double?): AllocationView {
        val included = accounts.filter { it.account.id in target.accountIds }
        // 제외한 종목은 합계·비중·계산기 모두에서 뺀다
        val byKey = included.flatMap { it.holdings }.groupBy { keyOf(it.holding) }.filterKeys { it !in target.excluded }
        var missingPrice = false

        data class Raw(
            val key: String,
            val name: String,
            val holding: Holding?,
            val qty: Double,
            val value: Double,
            val priceKrw: Double?,
            val priceLocal: Double?,
            val byAccount: Map<String, Double> = emptyMap(),
            val accounts: Set<String> = emptySet(),
        )

        val groupOf = target.groupOf
        val raws = mutableListOf<Raw>()
        byKey.forEach { (key, valuations) ->
            val qty = valuations.sumOf { it.position.quantity }
            val held = qty > 0
            // 자산군에 묶인 종목은 안 샀어도 넣는다 (우선순위 매수에 현재가가 필요)
            if (!held && (target.targets[key] ?: 0.0) <= 0.0 && key !in groupOf) return@forEach
            if (held && valuations.any { it.position.quantity > 0 && it.marketValueKrw == null }) missingPrice = true
            val value = valuations.sumOf { it.marketValueKrw ?: 0.0 }
            val sample = valuations.maxByOrNull { it.position.quantity }!!
            val local = sample.price?.price
            val fx = if (sample.holding.currency == Currency.USD) usdKrw else 1.0
            val byAccount = valuations.groupBy { it.holding.accountId }.mapValues { (_, vs) -> vs.sumOf { it.marketValueKrw ?: 0.0 } }
            raws += Raw(key, sample.holding.name, sample.holding, qty, value, local?.let { p -> fx?.let { p * it } }, local, byAccount, byAccount.keys)
        }
        if (target.includeCash) {
            val cash = included.sumOf { it.cash.toKrw(usdKrw) }
            raws += Raw(CASH, "예수금", null, 0.0, cash, null, null, included.associate { it.account.id to it.cash.toKrw(usdKrw) })
        }
        // 목표에는 있는데 대상 계좌에 종목이 없는 키 (종목을 지웠거나 계좌를 뺐을 때)
        // 자산군에 묶인 종목도 계좌에 없으면 같은 방법으로 (직접 추가한 종목)
        val wanted = target.targets.filter { (k, v) -> v > 0 }.keys.filter { !it.startsWith(GROUP_PREFIX) } + groupOf.keys
        wanted.distinct().filter { k -> k != CASH && k !in target.excluded && raws.none { it.key == k } }.forEach { k ->
            // 현재가를 직접 넣었으면 주 수 계산에 쓴다 (해외는 달러 → 원)
            val local = target.prices[k]?.takeIf { it > 0 }
            val foreign = k.startsWith(US_PREFIX) || k.startsWith(MANUAL_US_PREFIX)
            val krw = local?.let { p -> if (foreign) usdKrw?.let { p * it } else p }
            val fallback = if (isCodeless(k)) "직접 추가 종목" else k.substringAfter(':')
            raws += Raw(k, target.names[k]?.ifBlank { null } ?: fallback, null, 0.0, 0.0, krw, local)
        }

        val total = raws.sumOf { it.value }
        // 살 수 있는 계좌: 정했으면 그 계좌, 아니면 그 종목이 등록된 대상 계좌 (v2.24)
        fun buyAccountsOf(r: Raw): Set<String> = target.buyIn[r.key]?.filter { it in target.accountIds }?.toSet() ?: r.accounts
        fun row(r: Raw, weight: Double) = AllocationRow(
            key = r.key,
            name = r.name,
            holding = r.holding,
            quantity = r.qty,
            valueKrw = r.value,
            priceKrw = r.priceKrw,
            priceLocal = r.priceLocal,
            currentWeight = if (total > 0) r.value / total else 0.0,
            targetWeight = weight,
            valueByAccount = r.byAccount,
            buyAccounts = buyAccountsOf(r),
        )
        val singles = raws.filter { it.key !in groupOf }.map { row(it, (target.targets[it.key] ?: 0.0) / 100) }
        // 자산군 줄: 평가금 = 묶인 종목 합, 묶인 종목은 줄 안에 (목표 = 자산군 목표 × 자산군 안 비율)
        val groupRows = target.groups.map { g ->
            val weight = (target.targets[g.key] ?: 0.0) / 100
            val members = g.members.mapNotNull { k -> raws.firstOrNull { it.key == k } }.map { row(it, weight * g.ratioOf(it.key)) }
            val value = members.sumOf { it.valueKrw }
            AllocationRow(
                key = g.key,
                name = g.name,
                holding = null,
                quantity = 0.0,
                valueKrw = value,
                priceKrw = null,
                priceLocal = null,
                currentWeight = if (total > 0) value / total else 0.0,
                targetWeight = weight,
                group = g,
                members = members,
                valueByAccount = members.flatMap { it.valueByAccount.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() },
                buyAccounts = members.flatMap { it.buyAccounts }.toSet(),
            )
        }
        val rows = (singles + groupRows).sortedWith(compareByDescending<AllocationRow> { it.targetWeight }.thenByDescending { it.valueKrw })
        // 이체 묶음 (v2.24): 같은 묶음 번호의 계좌끼리, 대상 계좌 순서대로
        val pools = target.accountIds.filter { id -> included.any { it.account.id == id } }.groupBy { target.poolOf(it) }.map { (id, ids) ->
            val accs = ids.mapNotNull { a -> included.firstOrNull { it.account.id == a } }
            AllocationPool(id, ids, accs.joinToString(" · ") { it.account.name }, accs.sumOf { it.cash.toKrw(usdKrw) })
        }
        return AllocationView(target, rows, total, missingPrice, included.sumOf { it.cash.toKrw(usdKrw) }, pools)
    }

    /** 종목의 매수 단위(원): 금액 단위가 있으면 그 금액, 없으면 1주 가격, 가격을 모르면 null (내림하지 않음). */
    private fun unitOf(target: AllocationTarget, row: AllocationRow): Double? {
        if (row.isCash) return null
        target.units[row.key]?.takeIf { it > 0 }?.let { return it }
        return row.priceKrw?.takeIf { it > 0 }
    }

    private fun suggestion(target: AllocationTarget, row: AllocationRow, amount: Double): TradeSuggestion {
        val fractional = !row.isCash && (target.units[row.key] ?: 0.0) > 0
        val price = row.priceKrw?.takeIf { it > 0 && !row.isCash }
        val shares = price?.let { abs(amount) / it }?.let { if (fractional) it else Math.round(it).toDouble() }
        return TradeSuggestion(row, amount, shares, fractional, target.groupOf[row.key]?.name)
    }

    /** 자산군에서 살 수 있는 종목 줄 ("지금 매수 안 함" 제외). */
    private fun buyable(target: AllocationTarget, group: AllocationRow): List<AllocationRow> =
        group.members.filter { it.key !in target.noBuy }

    /** 우선순위 매수 (v2.23): [amount] 를 우선 순서대로 그 종목 매수 단위로 최대한 사고, 남은 돈을 다음 순위로. (종목별 금액, 남은 돈). */
    private fun priorityBuy(target: AllocationTarget, group: AllocationRow, amount: Double): Pair<Map<AllocationRow, Double>, Double> {
        val byKey = buyable(target, group).associateBy { it.key }
        var rest = amount
        val out = linkedMapOf<AllocationRow, Double>()
        for (k in group.group!!.ordered(group.group.buyOrder)) {
            val r = byKey[k] ?: continue
            val u = unitOf(target, r)
            val buy = if (u == null) rest else floor(rest / u + 1e-9) * u
            if (buy > 0) out[r] = buy
            rest -= buy
            if (rest <= 1e-9) break
        }
        return out to max(0.0, rest)
    }

    /**
     * 팔지 않고 [amountKrw] 만 더 사서 목표에 가장 가깝게 (상대 비중 기준): 채운 정도 = 지금 평가금 ÷ 목표 금액(넣은 뒤 합계 × 목표).
     * 채운 정도가 가장 낮은 종목부터 다음으로 낮은 종목과 같아질 때까지 사고, 같아지면 함께 올린다 ([fillLevel]).
     * 모두 100% 를 넘으면 목표 비율대로 나뉜다. 목표가 없는 종목은 사지 않는다.
     * 그다음 종목별 매수 단위로 내림하고, 남은 돈으로 채운 정도가 가장 낮은 종목부터 한 단위씩 더 산다
     * (목표와의 차이 합이 줄어들 때만 — 예수금 목표가 있으면 예수금 차이도 함께).
     */
    fun buyOnly(
        view: AllocationView,
        inputKrw: Double,
        useCash: Boolean = false,
        /** 계좌 간 이체 묶음을 나눴을 때 (v2.24) 묶음 번호 → 넣을 돈. 이때 [inputKrw] 는 쓰지 않는다. */
        poolInputs: Map<Int, Double> = emptyMap(),
    ): BuyPlan {
        if (view.split) return buyByPool(view, poolInputs, useCash)
        // 현재 예수금도 쓰면: 계산에 쓰는 돈 = 넣을 돈 + 예수금, 예수금 줄의 지금 값은 0 으로 (모두 매수에 쓸 돈으로 옮김)
        val cashUsed = if (useCash) max(0.0, view.cashKrw) else 0.0
        val amountKrw = max(0.0, inputKrw) + cashUsed
        val cashInTotal = view.rows.any { it.isCash }
        fun valueOf(r: AllocationRow) = if (r.isCash && useCash) 0.0 else r.valueKrw
        if (amountKrw <= 0) return BuyPlan(emptyList(), 0.0)
        // 목표 합계는 "지금 매수 안 함" 종목까지 포함한 원래 목표 기준 (나머지 종목의 목표를 부풀리지 않는다)
        val targetSum = view.rows.sumOf { it.targetWeight }
        val rows = buyRows(view) { true }
        if (rows.isEmpty() || targetSum <= 0 || rows.sumOf { it.targetWeight } <= 0) return BuyPlan(emptyList(), amountKrw, amountKrw, cashUsed)
        // 예수금이 이미 합계에 들어 있으면(비중에 포함) 옮겨도 합계는 그대로, 아니면 쓰는 예수금만큼 늘어난다
        val newTotal = view.totalKrw + max(0.0, inputKrw) + if (cashInTotal) 0.0 else cashUsed
        val (buys, rest) = fillBuy(view.target, rows, { max(1e-9, it.targetWeight / targetSum * newTotal) }, ::valueOf, amountKrw)
        var leftover = rest
        val trades = buys.map { (r, a) -> suggestion(view.target, r, a) }.toMutableList()
        // 예수금 목표가 있으면 남은 돈은 예수금으로 (그 경우 "남는 돈"은 0)
        rows.firstOrNull { it.isCash }?.let { cashRow ->
            trades += suggestion(view.target, cashRow, leftover)
            leftover = 0.0
        }
        return BuyPlan(trades.filter { it.amountKrw >= 0.5 }, leftover, amountKrw, cashUsed)
    }

    /**
     * 매수 계산기에서 살 줄: 자산군 (v2.23) 비율 방식은 묶인 종목을 낱개 종목(목표 = 자산군 목표 × 비율)으로 펼치고,
     * 우선순위 방식은 자산군 하나로 산 뒤 나눈다. [canBuy] 로 살 수 있는 종목만 (이체 묶음, v2.24).
     */
    private fun buyRows(view: AllocationView, canBuy: (AllocationRow) -> Boolean): List<AllocationRow> {
        val target = view.target
        return view.rows.flatMap { r ->
            when {
                r.isCash -> listOf(r)
                !r.isGroup -> listOf(r).filter(canBuy)
                r.group!!.buyBy == GroupMode.RATIO -> r.members.filter(canBuy)
                else -> listOf(r.copy(members = r.members.filter(canBuy))).filter { buyable(target, it).isNotEmpty() }
            }
        }.filter { it.targetWeight > 0 && it.key !in target.noBuy }
    }

    /**
     * 채운 정도 기준으로 [amount] 를 [rows] 에 나눠 산다 (목표 금액 [goal], 지금 금액 [valueOf]).
     * 매수 단위로 내린 뒤 남은 돈으로 한 단위씩 더 사고, 우선순위 자산군은 우선 순서대로 나눈다. (종목별 살 금액, 남은 돈).
     */
    private fun fillBuy(
        target: AllocationTarget,
        rows: List<AllocationRow>,
        goal: (AllocationRow) -> Double,
        valueOf: (AllocationRow) -> Double,
        amount: Double,
    ): Pair<List<Pair<AllocationRow, Double>>, Double> {
        if (rows.isEmpty() || amount <= 0) return emptyList<Pair<AllocationRow, Double>>() to max(0.0, amount)
        // 모두 같은 채운 정도(level)까지: 종목별 살 금액 = max(0, level × 목표 금액 − 지금 평가금)
        val level = fillLevel(rows.map { goal(it) to valueOf(it) }, amount)
        val ideal = rows.associateWith { max(0.0, level * goal(it) - valueOf(it)) }
        // 매수 단위로 내림 (단위를 모르면 그대로). 예수금은 "사고 남은 돈"이라 마지막에 남은 돈으로 정한다.
        val stocks = rows.filter { !it.isCash }
        // 우선순위 자산군의 단위 = 살 수 있는 종목 중 가장 작은 단위 (하나라도 단위를 모르면 내림하지 않음)
        val units = stocks.associateWith { r ->
            if (r.isGroup) buyable(target, r).map { unitOf(target, it) }.let { us -> if (us.any { it == null }) null else us.filterNotNull().minOrNull() }
            else unitOf(target, r)
        }
        val buys = stocks.associateWith { r ->
            val u = units.getValue(r)
            val raw = ideal.getValue(r)
            if (u == null) raw else floor(raw / u + 1e-9) * u
        }.toMutableMap()
        var leftover = amount - buys.values.sum()
        // 남은 돈으로 한 단위 더 사기: 목표와의 차이 합이 줄어들 때만, 채운 정도가 가장 낮은(목표 대비 가장 부족한) 종목부터.
        // 예수금 목표가 있으면 남은 돈은 예수금이 되므로 예수금의 목표 차이도 함께 따진다.
        val cashRow = rows.firstOrNull { it.isCash }
        fun need(r: AllocationRow, bought: Double) = goal(r) - (valueOf(r) + bought)
        var guard = 0
        while (guard++ < 100_000) {
            val cashNeed = cashRow?.let { need(it, leftover) } ?: 0.0
            val pick = stocks
                .filter { r -> units.getValue(r)?.let { it <= leftover + 1e-9 } == true }
                .map { r -> r to need(r, buys.getValue(r)) }
                .filter { (r, d) ->
                    // 예수금 목표가 없으면(0%) 남기는 돈도 목표에서 벗어나므로 살 수 있으면 산다
                    if (cashRow == null) return@filter true
                    val u = units.getValue(r)!!
                    val change = abs(d - u) - abs(d) + abs(cashNeed + u) - abs(cashNeed)
                    // 차이 합이 줄면 산다. 같으면(주식 부족분이 예수금 부족분으로 옮겨갈 뿐이면) 단위 때문에 원래 몫보다
                    // 반 단위 이상 덜 산 종목이고 목표 대비 예수금보다 더 부족할 때만 산다 (비율 배분을 흐트러뜨리지 않게)
                    change < -1e-9 || (
                        abs(change) <= 1e-9 &&
                            ideal.getValue(r) - buys.getValue(r) >= u / 2 - 1e-9 &&
                            d / goal(r) > cashNeed / goal(cashRow)
                        )
                }
                .maxByOrNull { (r, d) -> d / goal(r) }
                ?: break
            val u = units.getValue(pick.first)!!
            buys[pick.first] = buys.getValue(pick.first) + u
            leftover -= u
        }
        leftover = max(0.0, leftover)
        val out = mutableListOf<Pair<AllocationRow, Double>>()
        stocks.forEach { r ->
            if (r.isGroup) {
                // 우선순위대로 나누고, 단위 때문에 못 쓴 돈은 남는 돈으로
                val (split, rest) = priorityBuy(target, r, buys.getValue(r))
                split.forEach { (m, a) -> out += m to a }
                leftover += rest
            } else {
                out += r to buys.getValue(r)
            }
        }
        return out to leftover
    }

    /**
     * 이체 묶음을 나눴을 때의 매수 (v2.24): 목표 금액은 합친 기준, 묶음마다 그 묶음 돈(넣을 돈 + 쓰는 예수금)으로
     * 그 묶음에서 살 수 있는 종목만 산다. 살 수 있는 종목이 적은 묶음부터, 앞 묶음이 산 금액은 뒤 묶음 계산에 반영.
     */
    private fun buyByPool(view: AllocationView, poolInputs: Map<Int, Double>, useCash: Boolean): BuyPlan {
        val target = view.target
        val targetSum = view.rows.sumOf { it.targetWeight }
        val cashInTotal = view.rows.any { it.isCash }
        val input = { p: AllocationPool -> max(0.0, poolInputs[p.id] ?: 0.0) }
        val cashOf = { p: AllocationPool -> if (useCash) max(0.0, p.cashKrw) else 0.0 }
        val pool = view.pools.sumOf { input(it) + cashOf(it) }
        val cashUsed = view.pools.sumOf { cashOf(it) }
        if (pool <= 0) return BuyPlan(emptyList(), 0.0)
        if (targetSum <= 0) return BuyPlan(emptyList(), pool, pool, cashUsed, leftoverByPool = view.pools.associate { it.id to input(it) + cashOf(it) })
        val newTotal = view.totalKrw + view.pools.sumOf { input(it) } + if (cashInTotal) 0.0 else cashUsed
        val goal = { r: AllocationRow -> max(1e-9, r.targetWeight / targetSum * newTotal) }
        val bought = mutableMapOf<String, Double>()
        // 예수금 줄의 지금 값: 예수금을 쓰면 0 에서 시작해 묶음마다 남긴 돈이 쌓인다
        var cashKept = if (useCash) 0.0 else view.rows.firstOrNull { it.isCash }?.valueKrw ?: 0.0
        fun valueOf(r: AllocationRow): Double = when {
            r.isCash -> cashKept
            // 자산군은 다른 묶음에서 산 종목까지 (이 묶음의 줄은 살 수 있는 종목만 남겨 둔 것이라 묶인 종목 전체로)
            r.isGroup -> r.valueKrw + r.group!!.members.sumOf { bought[it] ?: 0.0 }
            else -> r.valueKrw + (bought[r.key] ?: 0.0)
        }
        val trades = mutableListOf<TradeSuggestion>()
        val leftovers = linkedMapOf<Int, Double>()
        val order = view.pools.sortedBy { p -> buyRows(view) { it.canBuyIn(p) }.count { !it.isCash } }
        for (p in order) {
            val rows = buyRows(view) { it.canBuyIn(p) }
            val (buys, rest) = fillBuy(target, rows, goal, ::valueOf, input(p) + cashOf(p))
            buys.forEach { (r, a) ->
                if (a >= 0.5) trades += suggestion(target, r, a).copy(pool = p.id)
                bought[r.key] = (bought[r.key] ?: 0.0) + a
            }
            if (rows.any { it.isCash }) {
                // 예수금 목표가 있으면 남은 돈은 그 묶음의 예수금으로
                if (rest >= 0.5) trades += suggestion(target, rows.first { it.isCash }, rest).copy(pool = p.id)
                leftovers[p.id] = 0.0
            } else {
                leftovers[p.id] = rest
            }
            cashKept += rest
        }
        return BuyPlan(trades, leftovers.values.sum(), pool, cashUsed, leftovers)
    }

    /**
     * 채운 정도: [items] (목표 금액, 지금 금액) 에 [amount] 를 나눠 넣어 채운 정도가 낮은 것부터 올릴 때 다다르는 공통 수준 L.
     * 합(max(0, L × 목표 − 지금)) = amount 인 L. 채운 정도가 낮은 순으로 하나씩 더해 가며, 다음 것의 채운 정도에 못 미치면 멈춘다.
     */
    fun fillLevel(items: List<Pair<Double, Double>>, amount: Double): Double {
        val sorted = items.sortedBy { (g, v) -> v / g }
        var goalSum = 0.0
        var valueSum = 0.0
        var level = 0.0
        for ((i, item) in sorted.withIndex()) {
            goalSum += item.first
            valueSum += item.second
            level = (amount + valueSum) / goalSum
            val next = sorted.getOrNull(i + 1) ?: break
            if (level <= next.second / next.first) break
        }
        return level
    }

    /**
     * 사고팔아 정확히 맞추기: 종목별 목표 × 합계 − 평가금 (+ 사기, − 팔기), 매수 단위로 0 쪽 내림.
     * [tax] 가 있으면 해외 매도의 실현이익이 양도세 한도를 넘지 않게 줄인다 ([RebalancePlan.tax]).
     */
    fun rebalance(view: AllocationView, tax: TaxLimit? = null): RebalancePlan {
        val targetSum = view.rows.sumOf { it.targetWeight }
        if (targetSum <= 0) return RebalancePlan(emptyList(), null)
        if (view.split) return rebalanceByPool(view, tax, targetSum)
        val amounts = mutableMapOf<AllocationRow, Double>()
        view.rows.filter { it.key !in view.target.noBuy }.forEach { r ->
            val delta = r.targetWeight / targetSum * view.totalKrw - r.valueKrw
            if (r.isGroup) amounts += groupTrades(view.target, r, r.targetWeight / targetSum * view.totalKrw, delta)
            else amounts[r] = floorUnit(view.target, r, delta)
        }
        val result = tax?.let { limitOverseasGain(view, amounts, it) }
        val trades = amounts.map { (r, amount) -> suggestion(view.target, r, amount) }.filter { abs(it.amountKrw) >= 0.5 }
        return RebalancePlan(trades, result)
    }

    /**
     * 이체 묶음을 나눴을 때의 사고팔기 (v2.24): 합친 기준으로 팔 종목·금액을 정하고 (양도세 한도 먼저),
     * 그 종목을 가진 묶음에서 묶음별 평가금 비율로 나눠 판다. 묶음마다 판 돈(예수금이 목표보다 많으면 그 차이도)으로
     * 그 묶음에서 살 수 있는 부족 종목을 덜 채운 것부터 산다. 다 못 채운 종목·남는 돈은 따로 알린다.
     */
    private fun rebalanceByPool(view: AllocationView, tax: TaxLimit?, targetSum: Double): RebalancePlan {
        val target = view.target
        val goalOf = { r: AllocationRow -> r.targetWeight / targetSum * view.totalKrw }
        val sells = mutableMapOf<AllocationRow, Double>()
        val wants = mutableListOf<AllocationRow>()
        var cashDelta = 0.0
        view.rows.filter { it.key !in target.noBuy }.forEach { r ->
            val delta = goalOf(r) - r.valueKrw
            when {
                r.isCash -> cashDelta = delta
                delta < 0 && r.isGroup -> sells += groupTrades(target, r, goalOf(r), delta).filterValues { it < 0 }
                delta < 0 -> floorUnit(target, r, delta).takeIf { it < -0.5 }?.let { sells[r] = it }
                delta > 0.5 -> wants += r
            }
        }
        val taxResult = tax?.let { limitOverseasGain(view, sells, it) }
        // 팔기: 그 종목을 가진 묶음에서 묶음별 평가금 비율로
        val trades = mutableListOf<TradeSuggestion>()
        val budget = view.pools.associate { it.id to 0.0 }.toMutableMap()
        sells.forEach { (r, a) ->
            val held = view.pools.map { it to r.valueIn(it) }.filter { it.second > 0 }
            val sum = held.sumOf { it.second }
            if (sum <= 0) return@forEach
            held.forEach { (p, v) ->
                val part = floorUnit(target, r, a * v / sum)
                if (part < -0.5) {
                    trades += suggestion(target, r, part).copy(pool = p.id)
                    budget[p.id] = budget.getValue(p.id) - part
                }
            }
        }
        val cashRow = view.rows.firstOrNull { it.isCash }
        if (cashRow != null && cashDelta < 0) {
            // 예수금이 목표보다 많으면 그 차이를 묶음 예수금 비율로 쓸 수 있다
            val total = view.pools.sumOf { cashRow.valueIn(it) }
            if (total > 0) view.pools.forEach { p -> budget[p.id] = budget.getValue(p.id) - cashDelta * cashRow.valueIn(p) / total }
        } else if (cashDelta > 0) {
            // 예수금을 늘려야 하면 판 돈 중 그만큼은 남긴다
            val total = budget.values.sum()
            if (total > 0) budget.keys.forEach { budget[it] = budget.getValue(it) * max(0.0, 1 - cashDelta / total) }
        }
        // 사기: 살 수 있는 종목이 적은 묶음부터, 묶음마다 덜 채운 종목부터
        val bought = mutableMapOf<String, Double>()
        val remaining = wants.associateWith { goalOf(it) - it.valueKrw }.toMutableMap()
        val leftovers = linkedMapOf<Int, Double>()
        fun current(r: AllocationRow) = r.valueKrw + (bought[r.key] ?: 0.0)
        fun buy(p: AllocationPool, r: AllocationRow, want: Double): Double {
            if (want <= 0.5) return 0.0
            val parts: Map<AllocationRow, Double> = if (!r.isGroup) {
                mapOf(r to floorUnit(target, r, want))
            } else {
                val g = r.group!!
                val members = r.members.filter { it.canBuyIn(p) && it.key !in target.noBuy }
                if (g.buyBy == GroupMode.RATIO) {
                    val items = members.filter { g.ratioOf(it.key) > 0 }
                    val goal = goalOf(r)
                    val level = fillLevel(items.map { max(1e-9, goal * g.ratioOf(it.key)) to it.valueKrw + (bought[it.key] ?: 0.0) }, want)
                    items.associateWith { m -> floorUnit(target, m, max(0.0, level * goal * g.ratioOf(m.key) - m.valueKrw - (bought[m.key] ?: 0.0))) }
                } else {
                    priorityBuy(target, r.copy(members = members), want).first
                }
            }
            var spent = 0.0
            parts.forEach { (m, a) ->
                if (a < 0.5) return@forEach
                trades += suggestion(target, m, a).copy(pool = p.id)
                if (m.key != r.key) bought[m.key] = (bought[m.key] ?: 0.0) + a
                spent += a
            }
            bought[r.key] = (bought[r.key] ?: 0.0) + spent
            remaining[r] = remaining.getValue(r) - spent
            return spent
        }
        for (p in view.pools.sortedBy { p -> wants.count { it.canBuyIn(p) } }) {
            var money = budget.getValue(p.id)
            val rows = wants.filter { it.canBuyIn(p) && remaining.getValue(it) > 0.5 }
            if (rows.isNotEmpty() && money > 0.5) {
                val amount = minOf(money, rows.sumOf { remaining.getValue(it) })
                val level = fillLevel(rows.map { max(1e-9, goalOf(it)) to current(it) }, amount)
                rows.forEach { r -> money -= buy(p, r, minOf(remaining.getValue(r), max(0.0, level * goalOf(r) - current(r)), money)) }
                // 단위 때문에 남은 돈으로 한 단위씩 더 (반 단위 이상 모자란 종목, 덜 채운 것부터)
                var guard = 0
                while (guard++ < 10_000) {
                    val pick = rows.filter { !it.isGroup }
                        .mapNotNull { r -> unitOf(target, r)?.let { u -> Triple(r, u, remaining.getValue(r)) } }
                        .filter { (_, u, rem) -> u <= money + 1e-9 && rem >= u / 2 }
                        .maxByOrNull { (r, _, rem) -> rem / max(1e-9, goalOf(r)) } ?: break
                    money -= buy(p, pick.first, pick.second)
                }
            }
            leftovers[p.id] = max(0.0, money)
        }
        val unfilled = remaining.filter { (r, rem) ->
            val u = if (r.isGroup) null else unitOf(target, r)
            rem > 0.5 && (u == null || rem >= u)
        }.map { it.key to it.value }
        return RebalancePlan(trades.filter { abs(it.amountKrw) >= 0.5 }, taxResult, unfilled, leftovers)
    }

    /**
     * 자산군의 사고팔기 (v2.23): [delta] 가 + 면 매수 방식(비율: 비율 목표에 맞게 부족한 종목부터, 우선순위: 순서대로 최대한),
     * − 면 매도 방식(비율: 팔 금액을 비율로 나누고 가진 것보다 많으면 다른 종목에서, 우선순위: 순서대로 가진 만큼). 종목별 매수 단위로 0 쪽 내림.
     */
    private fun groupTrades(target: AllocationTarget, row: AllocationRow, goal: Double, delta: Double): Map<AllocationRow, Double> {
        val g = row.group!!
        val members = row.members.filter { it.key !in target.noBuy }
        if (members.isEmpty()) return emptyMap()
        val out = linkedMapOf<AllocationRow, Double>()
        if (delta >= 0) {
            if (g.buyBy == GroupMode.RATIO) {
                val items = members.filter { g.ratioOf(it.key) > 0 }
                val level = fillLevel(items.map { max(1e-9, goal * g.ratioOf(it.key)) to it.valueKrw }, delta)
                items.forEach { m -> out[m] = floorUnit(target, m, max(0.0, level * goal * g.ratioOf(m.key) - m.valueKrw)) }
            } else {
                out += priorityBuy(target, row, delta).first
            }
        } else {
            val sell = -delta
            if (g.sellBy == GroupMode.RATIO) {
                // 비율로 나누되 가진 것보다 많으면 남은 종목에 다시 나눈다
                val taken = members.associateWith { 0.0 }.toMutableMap()
                var rest = sell
                var guard = 0
                while (rest > 0.5 && guard++ < members.size + 1) {
                    val open = members.filter { g.ratioOf(it.key) > 0 && it.valueKrw - taken.getValue(it) > 0.5 }
                    val ratioSum = open.sumOf { g.ratioOf(it.key) }
                    if (open.isEmpty() || ratioSum <= 0) break
                    var used = 0.0
                    open.forEach { m ->
                        val take = minOf(rest * g.ratioOf(m.key) / ratioSum, m.valueKrw - taken.getValue(m))
                        taken[m] = taken.getValue(m) + take
                        used += take
                    }
                    rest -= used
                }
                taken.forEach { (m, a) -> if (a > 0) out[m] = floorUnit(target, m, -a) }
            } else {
                val byKey = members.associateBy { it.key }
                var rest = sell
                for (k in g.ordered(g.sellOrder)) {
                    val m = byKey[k] ?: continue
                    if (rest <= 0.5) break
                    val a = floorUnit(target, m, -minOf(rest, m.valueKrw))
                    if (a < 0) out[m] = a
                    rest += a
                }
            }
        }
        return out
    }

    /** 매수 단위로 0 쪽 내림 (단위를 모르면 그대로). */
    private fun floorUnit(target: AllocationTarget, row: AllocationRow, raw: Double): Double {
        val u = unitOf(target, row) ?: return raw
        return kotlin.math.sign(raw) * floor(abs(raw) / u + 1e-9) * u
    }

    /** 해외 매도 한 건의 실현이익 비율 (매도 금액 1원당). 원화 평균단가를 모르면 매도 금액 전체를 이익으로 본다 (보수적으로). */
    private fun gainRatio(row: AllocationRow, tax: TaxLimit): Double {
        val price = row.priceKrw?.takeIf { it > 0 } ?: return 1.0
        val average = tax.averageCostKrw[row.key] ?: return 1.0
        return 1 - average / price
    }

    /**
     * 해외 매도의 실현이익 합이 남은 한도(한도 − 올해 실현손익, 손실 매도만큼 늘어남)를 넘으면,
     * 이익 나는 해외 매도를 모두 같은 비율로 줄이고(매수 단위로 내림), 덜 판 만큼 매수(+ 금액)도 같은 비율로 줄인다.
     */
    private fun limitOverseasGain(view: AllocationView, amounts: MutableMap<AllocationRow, Double>, tax: TaxLimit): TaxResult {
        val sells = amounts.filter { (r, a) -> a < 0 && r.isForeign && !r.isCash }
        val gains = sells.mapValues { (r, a) -> -a * gainRatio(r, tax) }
        val losses = gains.values.filter { it < 0 }.sum()
        val profit = gains.values.filter { it > 0 }.sum()
        val available = tax.limitKrw - tax.realizedKrw - losses
        val reduced = mutableListOf<Pair<AllocationRow, Double>>()
        if (profit > available + 1e-6) {
            val ratio = (available / profit).coerceIn(0.0, 1.0)
            gains.filterValues { it > 0 }.keys.forEach { r ->
                val old = amounts.getValue(r)
                val new = floorUnit(view.target, r, old * ratio)
                amounts[r] = new
                if (new - old > 0.5) reduced += r to (new - old)
            }
            val cut = reduced.sumOf { it.second }
            val buys = amounts.filterValues { it > 0 }
            val buyTotal = buys.values.sum()
            if (buyTotal > 0 && cut > 0) {
                val scale = (max(0.0, buyTotal - cut) / buyTotal).coerceIn(0.0, 1.0)
                buys.forEach { (r, a) -> amounts[r] = floorUnit(view.target, r, a * scale) }
            }
        }
        val planned = amounts.filter { (r, a) -> a < 0 && r.isForeign && !r.isCash }.entries.sumOf { (r, a) -> -a * gainRatio(r, tax) }
        return TaxResult(tax.realizedKrw, planned, tax.limitKrw, reduced, tax.estimated)
    }
}
