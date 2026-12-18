package com.mymoneytracker.app.data

import com.mymoneytracker.core.market.MarketClock
import com.mymoneytracker.core.market.MarketKeys
import com.mymoneytracker.core.model.AssetType
import com.mymoneytracker.core.model.Holding
import com.mymoneytracker.core.model.InvestmentAccount
import com.mymoneytracker.core.model.Market
import com.mymoneytracker.core.model.Record
import com.mymoneytracker.core.model.RecordType
import com.mymoneytracker.core.portfolio.PortfolioCalculator
import java.time.LocalDate
import kotlin.math.abs

data class KisSyncResult(
    val importedTrades: Int,
    val createdHoldings: Int,
    val initialPositions: Int,
    val quantityAdjustments: Int,
    /** 체결 내역에 없는 입고로 채운 기록 수 (v2.12). */
    val inboundRecords: Int = 0,
    /** 주문 시각으로 순서를 바로잡은 기존 기록 수 (v2.12). */
    val reorderedRecords: Int = 0,
    /** 체결 중에 불러와 수량·단가가 달랐던 기록을 한투 값으로 고친 수 (v2.25). */
    val updatedRecords: Int = 0,
    /** 짝 매도 바로 앞으로 순서를 다시 맞춘 입고 기록 수 (v2.26). */
    val movedInbound: Int = 0,
    /** 수량 맞춤 매도에 잘못 붙어 지운 입고 기록 수 (v2.27). */
    val removedBadInbound: Int = 0,
    /** 필요 없어져 지운 수량 맞춤 수: 오늘 만든 것 중 더는 필요 없는 것 + 파는 수량이 0인 지난 매도 (v2.26). */
    val removedEmptyAdjustments: Int = 0,
    /** 해외 체결 내역 조회가 실패했는지 (v2.25: 이때는 마지막 불러온 날을 바꾸지 않는다). */
    val overseasFailed: Boolean = false,
    /** 한투 원화 예수금 (D+2). */
    val brokerCashKrw: Double?,
    /** 한투 달러 예수금. */
    val brokerCashUsd: Double?,
    /** 예전 버전이 자동으로 만든 예수금 조정 중 지운 개수. */
    val removedCashAdjustments: Int,
    /** 잔고에 함께 온 현재가 (시세 키 → 가격). */
    val currentPrices: Map<String, Double>,
    val warnings: List<String>,
)

/**
 * 한투 연결 계좌의 체결 내역·잔고를 불러와 앱 계좌의 기록으로 저장한다.
 *
 * - 체결 내역 → 매수·매도 기록 (문서 ID 를 주문번호로 정해 중복 저장을 막는다)
 * - 처음 연결할 때는 시작일 이전부터 갖고 있던 수량을 "초기 보유" 기록으로 채운다
 * - 이후에는 잔고 수량과 비교해 미니스탁(소수점)처럼 체결 내역에 안 잡히는 매매를 "수량 맞춤" 으로 채운다
 * - 입금·출금(투자금)은 사용자가 직접 입력한다. 예수금은 한투 값을 돌려주고, 화면 쪽에서 예수금 기록으로 남긴다.
 */
/** 연결 계좌의 예수금과 현재가 (주기적 새로고침용, 체결 내역은 받지 않는다). */
data class BrokerSnapshot(
    val cashKrw: Double?,
    val cashUsd: Double?,
    val prices: Map<String, Double>,
    val warnings: List<String>,
)

class KisSyncService(
    private val kis: KisClient,
    private val repository: PortfolioRepository,
) {
    /** 잔고 조회 2번(국내·해외)으로 실제 예수금과 현재가를 받는다. */
    suspend fun brokerSnapshot(): BrokerSnapshot {
        val warnings = mutableListOf<String>()
        val domestic = kis.domesticBalance()
        val overseas = try {
            kis.overseasPresentBalance()
        } catch (e: ApiException) {
            warnings += "해외 잔고: ${e.message}"
            null
        }
        val prices = (domestic.holdings + overseas?.holdings.orEmpty())
            .mapNotNull { h -> h.currentPrice?.takeIf { it > 0 }?.let { MarketKeys.key(h.market, h.code) to it } }
            .toMap()
        return BrokerSnapshot(domestic.settledCash, overseas?.usdCash, prices, warnings)
    }

    suspend fun sync(
        account: InvestmentAccount,
        holdings: List<Holding>,
        records: List<Record>,
        startDate: LocalDate,
        lastSync: LocalDate?,
        /** 처음부터 다시 맞추기 (v2.25): 시작일부터 체결 내역을 모두 다시 받는다 (초기 보유는 다시 만들지 않음). */
        fromStart: Boolean = false,
    ): KisSyncResult {
        val today = LocalDate.now()
        val warnings = mutableListOf<String>()
        val from = if (fromStart) startDate else lastSync?.minusDays(3)?.let { maxOf(it, startDate) } ?: startDate

        var overseasFailed = false
        val executions = buildList {
            addAll(kis.domesticExecutions(from, today))
            try {
                addAll(kis.overseasExecutions(from, today))
            } catch (e: ApiException) {
                warnings += "해외 체결 내역: ${e.message}"
                overseasFailed = true
            }
        }

        val accountHoldings = holdings.filter { it.accountId == account.id }.toMutableList()
        val existingIds = records.map { it.id }.toSet()
        val newRecords = mutableListOf<Record>()
        var createdHoldings = 0

        fun holdingFor(code: String, name: String, market: Market): Holding {
            val key = MarketKeys.key(market, code)
            accountHoldings.firstOrNull { it.code.isNotBlank() && MarketKeys.key(it.market, it.code) == key }?.let { return it }
            val created = Holding(
                accountId = account.id,
                name = name.ifBlank { code },
                code = code.uppercase(),
                market = market,
                assetType = if (name.uppercase().contains("ETF") || ETF_BRANDS.any { name.uppercase().startsWith(it) }) AssetType.ETF else AssetType.STOCK,
            )
            val id = repository.saveHolding(created)
            createdHoldings++
            return created.copy(id = id).also { accountHoldings += it }
        }

        // 같은 날 계산 순서 = 주문 시각 (v2.12). 한투는 최신순으로 주므로 받은 순서를 쓰면 매수·매도가 뒤집힐 수 있다.
        val orderTimes = orderTimes(executions)
        val reordered = mutableMapOf<String, Long>()
        // 체결 중에 불러와 수량·단가가 달라진 기록 → 한투 값으로 고친 기록 (v2.25)
        val updated = mutableMapOf<String, Record>()
        for ((index, execution) in executions.withIndex().sortedBy { orderTimes[it.index] }) {
            val id = "kis_${execution.date.toString().replace("-", "")}_${execution.orderNo}_${execution.code}".sanitizeId()
            val createdAt = orderTimes[index]
            if (id in existingIds) {
                val saved = records.firstOrNull { it.id == id } ?: continue
                if (abs(saved.quantity - execution.quantity) > QUANTITY_EPSILON || abs(saved.price - execution.price) > 1e-6) {
                    updated[id] = saved.copy(quantity = execution.quantity, price = execution.price, createdAt = createdAt)
                } else if (saved.createdAt != createdAt) {
                    // 이미 저장된 한투 기록은 입력 시각만 주문 시각으로 바로잡는다
                    reordered[id] = createdAt
                }
                continue
            }
            if (newRecords.any { it.id == id }) continue
            val holding = holdingFor(execution.code, execution.name, execution.market).let { h ->
                // 숨긴 종목을 다시 사면 다시 보이게 한다 (v2.17)
                if (execution.isBuy && h.hidden) {
                    val shown = h.copy(hidden = false)
                    repository.saveHolding(shown)
                    accountHoldings.replaceAll { if (it.id == shown.id) shown else it }
                    shown
                } else h
            }
            newRecords += Record(
                id = id,
                accountId = account.id,
                type = if (execution.isBuy) RecordType.BUY else RecordType.SELL,
                date = execution.date,
                holdingId = holding.id,
                quantity = execution.quantity,
                price = execution.price,
                externalId = "KIS:${execution.orderNo}",
                memo = "한투에서 불러옴",
                createdAt = createdAt,
            )
        }
        reordered.forEach { (id, createdAt) -> repository.setRecordCreatedAt(id, createdAt) }
        updated.values.forEach { repository.saveRecord(it) }
        val allSynced = records.map { r -> updated[r.id] ?: reordered[r.id]?.let { r.copy(createdAt = it) } ?: r }
        val allSyncedById = allSynced.associateBy { it.id }
        // 수량 맞춤 매도에 붙어 생긴 입고는 지운다 (v2.27): 입고는 한투 체결 매도에만 붙는다
        val badInbound = allSynced.filter { r ->
            r.accountId == account.id && r.externalId == "KIS:in" && r.id.startsWith(INBOUND_PREFIX) &&
                (r.id.startsWith(INBOUND_PREFIX + ADJUST_PREFIX) || allSyncedById[r.id.removePrefix(INBOUND_PREFIX)]?.externalId == "KIS:adjust")
        }.map { it.id }.toSet()
        badInbound.forEach { repository.deleteRecord(it) }
        val synced = allSynced.filter { it.id !in badInbound }
        // 입고 기록은 짝 매도 바로 앞 (v2.26): 만들 때 한 번만 정하면, 뒤에 매도 시각이 바뀌었을 때 입고가 매도 뒤로 밀린다
        val syncedById = synced.associateBy { it.id }
        val movedInbound = synced.mapNotNull { r ->
            if (r.accountId != account.id || r.externalId != "KIS:in" || !r.id.startsWith(INBOUND_PREFIX)) return@mapNotNull null
            val sell = syncedById[r.id.removePrefix(INBOUND_PREFIX)]?.takeIf { it.type == RecordType.SELL } ?: return@mapNotNull null
            val at = maxOf(1L, sell.createdAt - 1)
            if (r.createdAt == at) null else r.id to at
        }.toMap()
        movedInbound.forEach { (id, at) -> repository.setRecordCreatedAt(id, at) }
        val current = synced.map { r -> movedInbound[r.id]?.let { r.copy(createdAt = it) } ?: r }

        // 체결 내역에 없는 입고 (이벤트·이전 등, v2.12): 보유 수량이 모자란 한투 매도 중 같은 날 뒤에 매수가 없는 것 → 그 앞에 0원 입고
        var inbound = 0
        val accountHoldingIds = accountHoldings.map { it.id }.toSet()
        PortfolioCalculator.shortSells((current + newRecords).filter { it.holdingId in accountHoldingIds }).forEach { short ->
            val sell = short.record
            if (sell.accountId != account.id || sell.externalId?.startsWith("KIS:") != true) return@forEach
            // 수량 맞춤 매도에는 입고를 붙이지 않는다 (v2.27, 잔고 차이는 수량 맞춤이 따로 메운다)
            if (sell.externalId == "KIS:adjust") return@forEach
            if (PortfolioCalculator.buyFirstOrder(current + newRecords, sell) != null) return@forEach
            val id = "$INBOUND_PREFIX${sell.id}".sanitizeId()
            val shortfall = sell.quantity - short.held
            if (id in existingIds || shortfall <= QUANTITY_EPSILON) return@forEach
            newRecords += Record(
                id = id,
                accountId = account.id,
                type = RecordType.BUY,
                date = sell.date,
                holdingId = sell.holdingId,
                quantity = shortfall,
                price = 0.0,
                externalId = "KIS:in",
                memo = "한투 체결 내역에 없는 입고 (이벤트·이전 등)",
                createdAt = maxOf(1L, sell.createdAt - 1),
            )
            inbound++
        }

        // 잔고 수량 맞추기
        // - 처음 연결: 시작일 이전부터 보유하던 수량을 "초기 보유" 로 채운다.
        // - 이후: 체결 내역으로 잡히지 않는 미니스탁(소수점) 매매·누락분을 오늘 날짜 "수량 맞춤" 으로 채운다.
        var initialPositions = 0
        var quantityAdjustments = 0
        val todayKey = today.toString().replace("-", "")
        val domesticBalance = kis.domesticBalance()
        val overseasBalance = try {
            kis.overseasPresentBalance()
        } catch (e: ApiException) {
            warnings += "해외 잔고: ${e.message}"
            null
        }
        for (real in domesticBalance.holdings + overseasBalance?.holdings.orEmpty()) {
            val holding = holdingFor(real.code, real.name, real.market)
            val adjustId = "$ADJUST_PREFIX${todayKey}_${holding.id}".sanitizeId()
            val related = (current + newRecords).filter { it.holdingId == holding.id && it.id != adjustId }
            val position = PortfolioCalculator.position(holding, related)
            val missing = real.quantity - position.quantity
            if (kotlin.math.abs(missing) <= QUANTITY_EPSILON) continue

            if (lastSync == null && missing > 0) {
                newRecords += Record(
                    id = "kis_init_${holding.id}".sanitizeId(),
                    accountId = account.id,
                    type = RecordType.BUY,
                    date = startDate.minusDays(1),
                    holdingId = holding.id,
                    quantity = missing,
                    price = real.averagePrice,
                    initial = true,
                    externalId = "KIS:init",
                    memo = "한투 잔고 기준 초기 보유 (평균단가 기준)",
                    createdAt = 0L,
                )
                initialPositions++
            } else if (lastSync == null) {
                warnings += "${holding.name}: 앱 수량이 한투 잔고보다 ${-missing}주 많습니다. 기록을 확인하세요."
            } else if (missing > 0) {
                // 앱의 평균단가가 한투 평균단가와 같아지도록 단가를 정한다.
                val cost = real.quantity * real.averagePrice - position.quantity * position.averagePrice
                newRecords += Record(
                    id = adjustId,
                    accountId = account.id,
                    type = RecordType.BUY,
                    date = today,
                    holdingId = holding.id,
                    quantity = missing,
                    price = (cost / missing).takeIf { it > 0 } ?: real.averagePrice,
                    externalId = "KIS:adjust",
                    memo = "한투 잔고 기준 수량 맞춤 (소수점·누락 체결)",
                    createdAt = System.currentTimeMillis(),
                )
                quantityAdjustments++
            } else {
                newRecords += Record(
                    id = adjustId,
                    accountId = account.id,
                    type = RecordType.SELL,
                    date = today,
                    holdingId = holding.id,
                    quantity = -missing,
                    price = real.currentPrice?.takeIf { it > 0 } ?: position.averagePrice,
                    externalId = "KIS:adjust",
                    memo = "한투 잔고 기준 수량 맞춤 (소수점·누락 체결)",
                    createdAt = System.currentTimeMillis(),
                )
                quantityAdjustments++
            }
        }
        val balanceKeys = (domesticBalance.holdings + overseasBalance?.holdings.orEmpty())
            .map { MarketKeys.key(it.market, it.code) }.toSet()
        // 한투 잔고에 없는 종목(전량 매도)인데 앱에 수량이 남았으면 0주로 맞춘다 (v2.25, 예전에는 안내만 해서 차이가 남았다)
        accountHoldings.filter { it.code.isNotBlank() && MarketKeys.key(it.market, it.code) !in balanceKeys }.forEach { holding ->
            if (holding.market != Market.KR && overseasBalance == null) return@forEach
            val adjustId = "$ADJUST_PREFIX${todayKey}_${holding.id}".sanitizeId()
            val related = (current + newRecords).filter { it.holdingId == holding.id && it.id != adjustId }
            val position = PortfolioCalculator.position(holding, related)
            if (position.quantity <= QUANTITY_EPSILON) return@forEach
            if (lastSync == null) {
                warnings += "${holding.name}: 한투 잔고에는 없는데 앱에는 ${position.quantity}주가 있습니다. 기록을 확인하세요."
                return@forEach
            }
            // 단가 = 그 종목의 마지막 한투 매도 단가 (없으면 앱 평균단가 → 이 매도로는 손익이 생기지 않음)
            val lastSell = related.filter { it.type == RecordType.SELL && it.externalId?.startsWith("KIS:") == true }
                .maxWithOrNull(compareBy({ it.date }, { it.createdAt }))
            newRecords += Record(
                id = adjustId,
                accountId = account.id,
                type = RecordType.SELL,
                date = today,
                holdingId = holding.id,
                quantity = position.quantity,
                price = lastSell?.price?.takeIf { it > 0 } ?: position.averagePrice,
                externalId = "KIS:adjust",
                memo = "한투 잔고 기준 수량 맞춤 (전량 매도·누락 체결)",
                createdAt = System.currentTimeMillis(),
            )
            quantityAdjustments++
        }

        newRecords.forEach { repository.saveRecord(it) }
        // 오늘 만든 수량 맞춤이 더는 필요 없으면 지운다 (예: 처음부터 다시 맞추기로 실제 기록이 고쳐짐, v2.25).
        // 해외 잔고를 받지 못했으면 해외 종목은 건드리지 않는다.
        val byId = accountHoldings.associateBy { it.id }
        val staleAdjustments = records.filter { r ->
            r.accountId == account.id && r.id.startsWith("$ADJUST_PREFIX${todayKey}_") && newRecords.none { it.id == r.id } &&
                byId[r.holdingId]?.let { it.market == Market.KR || overseasBalance != null } == true
        }.also { stale -> stale.forEach { repository.deleteRecord(it.id) } }
            .map { it.id }.toSet()

        // 파는 수량이 0인 지난 수량 맞춤 매도는 지운다 (v2.26, 예: 입고 순서가 바로잡혀 필요 없어짐). 지워도 수량·손익은 같다.
        // 해외 체결·잔고를 받지 못했으면 해외 종목은 건드리지 않는다.
        val newIds = newRecords.map { it.id }.toSet()
        val finalRecords = (current.filter { it.id !in newIds } + newRecords)
            .filter { it.accountId == account.id && it.id !in staleAdjustments }
        val emptyAdjustments = PortfolioCalculator.shortSells(finalRecords)
            .filter { short ->
                val r = short.record
                r.externalId == "KIS:adjust" && r.id !in newIds && short.held <= QUANTITY_EPSILON &&
                    byId[r.holdingId]?.let { it.market == Market.KR || (overseasBalance != null && !overseasFailed) } == true
            }
            .map { it.record }
        emptyAdjustments.forEach { repository.deleteRecord(it.id) }

        // 예전 버전이 자동으로 만든 예수금 조정 기록은 지운다 (예수금은 이제 한투 값을 그대로 쓴다).
        val legacyCashAdjustments = records.filter { it.accountId == account.id && it.externalId == "KIS:cash" }
        legacyCashAdjustments.forEach { repository.deleteRecord(it.id) }

        return KisSyncResult(
            importedTrades = newRecords.count { it.externalId?.startsWith("KIS:") == true && it.externalId !in setOf("KIS:init", "KIS:adjust", "KIS:in") },
            inboundRecords = inbound,
            reorderedRecords = reordered.size,
            updatedRecords = updated.size,
            movedInbound = movedInbound.size,
            removedBadInbound = badInbound.size,
            removedEmptyAdjustments = staleAdjustments.size + emptyAdjustments.size,
            overseasFailed = overseasFailed,
            createdHoldings = createdHoldings,
            initialPositions = initialPositions,
            quantityAdjustments = quantityAdjustments,
            brokerCashKrw = domesticBalance.settledCash,
            brokerCashUsd = overseasBalance?.usdCash,
            removedCashAdjustments = legacyCashAdjustments.size,
            currentPrices = (domesticBalance.holdings + overseasBalance?.holdings.orEmpty())
                .mapNotNull { h -> h.currentPrice?.takeIf { it > 0 }?.let { MarketKeys.key(h.market, h.code) to it } }
                .toMap(),
            warnings = warnings,
        )
    }

    /**
     * 체결마다 입력 시각: 주문일 + 주문시각 (한국 시간 기준 밀리초). 주문시각이 같거나 없으면 그날 안에서 오래된 주문(한투 목록의 뒤쪽)부터 차례로.
     */
    private fun orderTimes(executions: List<KisExecution>): List<Long> {
        // 순서 값은 같은 날·같은 시장(국내/해외)·같은 주문 시각끼리만 센다 (v2.26).
        // 그날 전체 건수로 세면 해외 조회가 실패한 날 국내 기록의 시각이 앞당겨져, 불러올 때마다 시각이 달라졌다.
        fun groupOf(e: KisExecution) = Triple(e.date, e.market == Market.KR, e.time)
        val inGroup = mutableMapOf<Triple<LocalDate, Boolean, java.time.LocalTime?>, Int>()
        val counts = executions.groupingBy { groupOf(it) }.eachCount()
        return executions.map { e ->
            val group = groupOf(e)
            val position = inGroup.merge(group, 1, Int::plus)!! - 1
            val base = e.date.atTime(e.time ?: java.time.LocalTime.MIDNIGHT).atZone(MarketClock.KST).toInstant().toEpochMilli()
            base + (counts.getValue(group) - 1 - position)
        }
    }

    private fun String.sanitizeId(): String = replace(Regex("[^A-Za-z0-9_\\-]"), "_").take(140)

    private companion object {
        const val QUANTITY_EPSILON = 1e-6
        const val INBOUND_PREFIX = "kis_in_"
        const val ADJUST_PREFIX = "kis_adj_"
        val ETF_BRANDS = listOf("KODEX", "TIGER", "ACE", "SOL", "RISE", "KBSTAR", "HANARO", "ARIRANG", "KOSEF", "PLUS", "TIMEFOLIO")
    }
}
