package com.mymoneytracker.app.data

import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.SetOptions
import com.mymoneytracker.app.data.MarketDocs.PRICE_PREFIX
import com.mymoneytracker.app.data.MarketDocs.parseDate
import com.mymoneytracker.core.market.HistoryRanges
import com.mymoneytracker.core.model.AssetType
import com.mymoneytracker.core.model.Market
import com.mymoneytracker.core.portfolio.BenchmarkIndex
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * 종목의 과거 일별 종가를 받아 marketData 의 price_{키} 문서(closes, historyFrom·historyTo)에 저장한다.
 * 받은 기간을 기억해 이미 받은 기간은 다시 받지 않는다. [awaitLoaded] 는 저장된 시세를 한 번 읽을 때까지 기다린다.
 */
class PriceHistorySync(
    private val col: CollectionReference,
    private val kis: KisClient,
    private val awaitLoaded: suspend () -> Unit,
) {
    /** 종목 키 → 이미 받은 기간 (historyFrom, historyTo). */
    private val docMeta = mutableMapOf<String, Pair<LocalDate?, LocalDate?>>()

    /** 지수 키 → 받은 기간 안에서 종가가 비어 있는 구간 (v2.22, 예전 방식으로 받아 중간이 빈 곳). */
    private val indexGaps = mutableMapOf<String, List<Pair<LocalDate, LocalDate>>>()

    /** Firestore 에서 읽은 시세 문서의 받은 기간을 기억한다. 지수는 종가가 빈 구간도 찾아 둔다. */
    fun read(key: String, doc: DocumentSnapshot) {
        docMeta[key] = doc.getString("historyFrom")?.let(::parseDate) to doc.getString("historyTo")?.let(::parseDate)
        if (BenchmarkIndex.entries.any { it.key == key }) {
            val dates = (doc.get("closes") as? Map<*, *>).orEmpty().keys.mapNotNull { (it as? String)?.let(::parseDate) }.sorted()
            indexGaps[key] = dates.zipWithNext().filter { (a, b) -> ChronoUnit.DAYS.between(a, b) > MAX_CLOSED_DAYS }
                .map { (a, b) -> a.plusDays(1) to b.minusDays(1) }
        }
    }

    /**
     * 보유 기간의 일별 종가를 받아 저장한다 ([HistoryRanges.prices]). 이미 받은 기간은 건너뛰고, 오늘은 현재가를 쓰므로 어제까지만.
     * 받은 종가는 Firestore 에 저장되어 그래프(폰·PC 웹)가 다시 조회하지 않고 쓴다.
     */
    suspend fun ensureHistory(ranges: List<HistoryRanges.Range>): List<String> {
        if (ranges.isEmpty()) return emptyList()
        if (!kis.hasCredentials) return listOf("한국투자증권 API 키가 없어 과거 시세를 받지 못했습니다.")
        awaitLoaded()
        val errors = mutableListOf<String>()
        val yesterday = LocalDate.now().minusDays(1)
        ranges.forEach { range ->
            val holding = range.holding
            val key = range.key
            val from = range.from
            val end = minOf(range.to, yesterday)
            if (end.isBefore(from)) return@forEach
            val (coveredFrom, coveredTo) = docMeta[key] ?: (null to null)
            // 아직 받지 않은 앞·뒤 기간만
            val missing = mutableListOf<Pair<LocalDate, LocalDate>>()
            if (coveredFrom == null || coveredTo == null) {
                missing += from to end
            } else {
                if (from.isBefore(coveredFrom)) missing += from to coveredFrom.minusDays(1)
                // 마지막으로 받은 날도 다시 받는다 (예전 버전은 장중에 오늘 종가를 저장했을 수 있어서)
                if (end.isAfter(coveredTo)) missing += coveredTo to end
            }
            if (missing.isEmpty()) return@forEach
            // 뒤에서 받는 작업이라 종목 사이마다 잠깐 쉬어, 잔고·현재가 새로고침이 먼저 나가게 한다
            delay(HISTORY_GAP_MS)
            try {
                val closes = mutableMapOf<String, Double>()
                // 금현물: 기간별 일봉이 안 되면 최근 30 영업일 종가만 쓴다 (한 번만 받음)
                var recent: List<DailyClose>? = null
                for ((rangeFrom, rangeTo) in missing) {
                    if (holding.assetType == AssetType.GOLD) {
                        val rows = runCatching { kis.domesticDaily(holding.code, rangeFrom, rangeTo) }.getOrNull()
                        val usable = if (rows.isNullOrEmpty()) {
                            (recent ?: kis.domesticRecentDaily(holding.code).also { recent = it })
                                .filter { !it.date.isBefore(rangeFrom) && !it.date.isAfter(rangeTo) }
                        } else {
                            rows
                        }
                        usable.forEach { closes[it.date.toString()] = it.close }
                    } else if (holding.market == Market.KR) {
                        var chunkEnd = rangeTo
                        while (!chunkEnd.isBefore(rangeFrom)) {
                            val chunkStart = maxOf(rangeFrom, chunkEnd.minusDays(130)) // 한 번에 최대 100 영업일
                            kis.domesticDaily(holding.code, chunkStart, chunkEnd).forEach { closes[it.date.toString()] = it.close }
                            chunkEnd = chunkStart.minusDays(1)
                        }
                    } else {
                        var cursor = rangeTo
                        var guard = 0
                        while (!cursor.isBefore(rangeFrom) && guard++ < 40) {
                            val rows = kis.overseasDaily(holding.market, holding.code, cursor)
                            if (rows.isEmpty()) break
                            rows.filter { !it.date.isBefore(rangeFrom) && !it.date.isAfter(rangeTo) }
                                .forEach { closes[it.date.toString()] = it.close }
                            val earliest = rows.minOf { it.date }
                            if (!earliest.isBefore(cursor)) break
                            cursor = earliest.minusDays(1)
                        }
                    }
                }
                val newFrom = listOfNotNull(coveredFrom, from).min()
                val newTo = listOfNotNull(coveredTo, end).max()
                col.document(PRICE_PREFIX + key).set(
                    mapOf("closes" to closes, "historyFrom" to newFrom.toString(), "historyTo" to newTo.toString()),
                    SetOptions.merge(),
                )
                docMeta[key] = newFrom to newTo
            } catch (e: ApiException) {
                errors += if (e.message == KisClient.RATE_LIMIT_MESSAGE) KisClient.RATE_LIMIT_MESSAGE else "${holding.name}: ${e.message}"
            } catch (e: Exception) {
                errors += "${holding.name}: 네트워크 오류"
            }
        }
        return errors
    }

    /**
     * 지수 비교용 지수 시세 (v2.11): S&P500·나스닥·KOSPI 의 [from] ~ 어제 일별 종가 (아직 받지 않은 앞·뒤 기간만)와
     * 현재 지수. 최근 10일은 늘 다시 받아 현재가(latest)와 함께 저장한다 (장중에 받은 어제 값도 바로잡힘).
     */
    suspend fun ensureIndices(from: LocalDate): List<String> {
        if (!kis.hasCredentials) return emptyList()
        awaitLoaded()
        val errors = mutableListOf<String>()
        val today = LocalDate.now()
        val yesterday = today.minusDays(1)
        for (index in BenchmarkIndex.entries) {
            val key = index.key
            val (coveredFrom, coveredTo) = docMeta[key] ?: (null to null)
            val missing = mutableListOf<Pair<LocalDate, LocalDate>>()
            if (coveredFrom == null || coveredTo == null) {
                if (!yesterday.isBefore(from)) missing += from to yesterday
            } else {
                if (from.isBefore(coveredFrom)) missing += from to coveredFrom.minusDays(1)
                if (yesterday.isAfter(coveredTo)) missing += coveredTo to yesterday
                // 받은 기간 안인데 종가가 빈 구간 (예전에 130일씩 끊어 받아 앞쪽이 빠진 곳, v2.22)
                missing += indexGaps[key].orEmpty()
            }
            delay(HISTORY_GAP_MS)
            try {
                val closes = mutableMapOf<String, Double>()
                for ((rangeFrom, rangeTo) in missing) {
                    // 한 번에 받는 건수가 정해져 있어 (요청 기간보다 적을 수 있음) 받은 가장 앞 날짜 전날까지로 이어서 받는다 (v2.22)
                    var cursor = rangeTo
                    var guard = 0
                    while (!cursor.isBefore(rangeFrom) && guard++ < 200) {
                        val rows = kis.indexDaily(index, rangeFrom, cursor).closes
                            .filter { !it.date.isBefore(rangeFrom) && !it.date.isAfter(cursor) }
                        rows.filter { !it.date.isAfter(yesterday) }.forEach { closes[it.date.toString()] = it.close }
                        delay(HISTORY_GAP_MS)
                        if (rows.isEmpty()) break
                        cursor = rows.minOf { it.date }.minusDays(1)
                    }
                }
                val recent = kis.indexDaily(index, today.minusDays(10), today)
                recent.closes.filter { !it.date.isAfter(yesterday) && !it.date.isBefore(from) }.forEach { closes[it.date.toString()] = it.close }
                val newFrom = listOfNotNull(coveredFrom, from).min()
                val newTo = listOfNotNull(coveredTo, yesterday).max()
                val fields = mutableMapOf<String, Any?>("closes" to closes, "historyFrom" to newFrom.toString(), "historyTo" to newTo.toString())
                recent.current?.let {
                    fields["latest"] = it
                    fields["latestDate"] = today.toString()
                    fields["prevClose"] = recent.prevClose
                }
                col.document(PRICE_PREFIX + key).set(fields, SetOptions.merge())
                docMeta[key] = newFrom to newTo
                // 다시 받아도 비는 구간 (긴 휴장 등)은 같은 실행에서 또 받지 않는다. 다음 읽기 때 다시 찾는다.
                indexGaps[key] = emptyList()
            } catch (e: ApiException) {
                errors += if (e.message == KisClient.RATE_LIMIT_MESSAGE) KisClient.RATE_LIMIT_MESSAGE else "${index.label} 지수: ${e.message}"
            } catch (e: Exception) {
                errors += "${index.label} 지수: 네트워크 오류"
            }
        }
        return errors
    }

    private companion object {
        const val HISTORY_GAP_MS = 500L

        /** 지수 종가 사이가 이 일수보다 벌어지면 (휴장으로는 생기지 않는 길이) 빈 구간으로 보고 다시 받는다 (v2.22). */
        const val MAX_CLOSED_DAYS = 10L
    }
}
