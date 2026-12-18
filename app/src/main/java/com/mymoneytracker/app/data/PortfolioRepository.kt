package com.mymoneytracker.app.data

import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.mymoneytracker.core.model.AccountKind
import com.mymoneytracker.core.model.AssetType
import com.mymoneytracker.core.model.Currency
import com.mymoneytracker.core.model.Holding
import com.mymoneytracker.core.model.InvestmentAccount
import com.mymoneytracker.core.model.Market
import com.mymoneytracker.core.model.Record
import com.mymoneytracker.core.model.RecordType
import com.mymoneytracker.core.portfolio.AllocationGroup
import com.mymoneytracker.core.portfolio.AllocationTarget
import com.mymoneytracker.core.portfolio.GroupMode
import com.mymoneytracker.core.portfolio.ToleranceRule
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.time.LocalDate

/** 사용자별 앱 설정 (클라우드에 저장되는 것만). */
data class AppSettings(
    /** 환율 API 연결 전까지 쓰는, 직접 입력한 원/달러 환율. */
    val manualUsdKrw: Double? = null,
    /** 데이터 점검에서 무시한 항목 키 (폰·PC 공유, v2.9). */
    val ignoredChecks: Set<String> = emptySet(),
)

/**
 * 투자 자산 데이터를 Firestore 에 저장한다.
 *
 * users/{uid}/accounts/{id}   투자 계좌
 * users/{uid}/holdings/{id}   보유 종목 (accountId 로 계좌와 연결)
 * users/{uid}/records/{id}    입출금·이체·매매·배당·예수금 기록
 * users/{uid}/settings/app    설정
 *
 * 쓰기는 기다리지 않는다. Firestore 가 로컬 캐시에 먼저 반영하고 온라인이 되면 동기화한다.
 */
class PortfolioRepository(
    private val db: FirebaseFirestore,
    uid: String,
    private val onError: (String) -> Unit,
) {
    private val userDoc = db.collection("users").document(uid)
    private val accountsCol = userDoc.collection("accounts")
    private val holdingsCol = userDoc.collection("holdings")
    private val recordsCol = userDoc.collection("records")
    private val targetsCol = userDoc.collection("allocationTargets")
    private val settingsDoc = userDoc.collection("settings").document("app")

    fun accounts(): Flow<List<InvestmentAccount>> = accountsCol.orderBy(F_CREATED_AT).listen { it.toAccount() }

    fun holdings(): Flow<List<Holding>> = holdingsCol.orderBy(F_CREATED_AT).listen { it.toHolding() }

    fun records(): Flow<List<Record>> = recordsCol.listen { it.toRecord() }

    /** 비중 설정 (종목·계좌 문서와 분리해 동기화·편집이 덮어쓰지 않게). */
    fun allocationTargets(): Flow<List<AllocationTarget>> = targetsCol.orderBy(F_CREATED_AT).listen { it.toAllocationTarget() }

    fun saveAllocationTarget(target: AllocationTarget): String {
        val doc = if (target.id.isEmpty()) targetsCol.document() else targetsCol.document(target.id)
        doc.set(
            mapOf(
                "name" to target.name,
                "accountIds" to target.accountIds,
                "targets" to target.targets,
                "includeCash" to target.includeCash,
                "threshold" to target.threshold,
                "relative" to target.relative,
                "upper" to target.upper?.let { mapOf("threshold" to it.threshold, "relative" to it.relative) },
                "excluded" to target.excluded,
                "names" to target.names,
                "units" to target.units,
                "prices" to target.prices,
                "noBuy" to target.noBuy,
                F_CREATED_AT to if (target.createdAt > 0) target.createdAt else System.currentTimeMillis(),
            ) + listOfNotNull(
                // 자산군 (v2.23): 있을 때만
                target.groups.takeIf { it.isNotEmpty() }?.let { gs ->
                    "groups" to gs.associate { g ->
                        g.id to mapOf(
                            "name" to g.name,
                            "members" to g.members,
                            "ratios" to g.ratios,
                            "buyMode" to g.buyMode.name,
                            "buyOrder" to g.buyOrder,
                            "sellMode" to g.sellMode.name,
                            "sellOrder" to g.sellOrder,
                        )
                    }
                },
                // 계좌 간 이체 묶음·살 수 있는 계좌 (v2.24): 정했을 때만
                target.pools.takeIf { it.isNotEmpty() }?.let { "pools" to it },
                target.buyIn.takeIf { it.isNotEmpty() }?.let { "buyIn" to it },
            ),
        ).logFailure("비중 설정 저장")
        return doc.id
    }

    fun deleteAllocationTarget(id: String) {
        targetsCol.document(id).delete().logFailure("비중 설정 삭제")
    }

    fun settings(): Flow<AppSettings> = callbackFlow {
        val registration = settingsDoc.addSnapshotListener { snapshot, error ->
            if (error != null) {
                report("설정 불러오기", error)
                return@addSnapshotListener
            }
            trySend(
                AppSettings(
                    manualUsdKrw = snapshot?.getDouble("manualUsdKrw"),
                    ignoredChecks = (snapshot?.get("ignoredChecks") as? List<*>).orEmpty().filterIsInstance<String>().toSet(),
                ),
            )
        }
        awaitClose { registration.remove() }
    }

    /** 계좌를 저장하고 문서 ID 를 돌려준다. */
    fun saveAccount(account: InvestmentAccount): String {
        val doc = if (account.id.isEmpty()) accountsCol.document() else accountsCol.document(account.id)
        val data = mapOf(
            "name" to account.name,
            "kind" to account.kind.name,
            "number" to account.number,
            "memo" to account.memo,
            F_CREATED_AT to if (account.createdAt > 0) account.createdAt else System.currentTimeMillis(),
        )
        doc.set(data).logFailure("계좌 저장")
        return doc.id
    }

    /** 계좌와 그 계좌의 종목·기록(이 계좌가 받는 이체 포함)을 함께 삭제한다. */
    fun deleteAccount(accountId: String, holdings: List<Holding>, records: List<Record>) {
        val batch = db.batch()
        batch.delete(accountsCol.document(accountId))
        holdings.filter { it.accountId == accountId }.forEach { batch.delete(holdingsCol.document(it.id)) }
        records.filter { it.accountId == accountId || it.toAccountId == accountId }
            .forEach { batch.delete(recordsCol.document(it.id)) }
        batch.commit().logFailure("계좌 삭제")
    }

    /** 종목을 저장하고 문서 ID 를 돌려준다. */
    fun saveHolding(holding: Holding): String {
        val doc = if (holding.id.isEmpty()) holdingsCol.document() else holdingsCol.document(holding.id)
        doc.set(holdingData(holding)).logFailure("종목 저장")
        return doc.id
    }

    private fun holdingData(holding: Holding): Map<String, Any?> = mapOf(
            "accountId" to holding.accountId,
            "name" to holding.name,
            "code" to holding.code,
            "market" to holding.market.name,
            "assetType" to holding.assetType.name,
            "manualPrice" to holding.manualPrice,
            "manualPriceDate" to holding.manualPriceDate?.toString(),
            F_CREATED_AT to if (holding.createdAt > 0) holding.createdAt else System.currentTimeMillis(),
        ) + if (holding.hidden) mapOf("hidden" to true) else emptyMap() // 숨김 (v2.17): 보이면 필드를 두지 않는다

    /** 종목과 그 종목의 매매·배당 기록을 함께 삭제한다. */
    fun deleteHolding(holdingId: String, records: List<Record>) {
        val batch = db.batch()
        batch.delete(holdingsCol.document(holdingId))
        records.filter { it.holdingId == holdingId }.forEach { batch.delete(recordsCol.document(it.id)) }
        batch.commit().logFailure("종목 삭제")
    }

    fun saveRecord(record: Record) {
        val doc = if (record.id.isEmpty()) recordsCol.document() else recordsCol.document(record.id)
        doc.set(recordData(record)).logFailure("기록 저장")
    }

    /**
     * 표로 일괄 입력: 새 종목과 매매 기록을 한꺼번에 저장한다. [records] 의 holdingId 가 [newHoldings] 의 키면 새 종목 id 로 바꾼다.
     * 한 번에 쓸 수 있는 개수(500) 아래로 나눠 저장한다.
     */
    fun importTrades(newHoldings: Map<String, Holding>, records: List<Record>) {
        val ids = newHoldings.mapValues { holdingsCol.document().id }
        // 같은 날 기록의 계산 순서가 표의 줄 순서와 같도록 입력 시각을 줄마다 1씩 늘린다
        val base = System.currentTimeMillis()
        val writes = newHoldings.map { (key, h) -> holdingsCol.document(ids.getValue(key)) to holdingData(h) } +
            records.mapIndexed { i, r ->
                recordsCol.document() to recordData(
                    r.copy(holdingId = ids[r.holdingId] ?: r.holdingId, createdAt = if (r.createdAt > 0) r.createdAt else base + i),
                )
            }
        writes.chunked(400).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { (doc, data) -> batch.set(doc, data) }
            batch.commit().logFailure("일괄 입력 저장")
        }
    }

    private fun recordData(record: Record): Map<String, Any?> = mapOf(
            "accountId" to record.accountId,
            "type" to record.type.name,
            "date" to record.date.toString(),
            "currency" to record.currency.name,
            "amount" to record.amount,
            "krwAmount" to record.krwAmount,
            "toAccountId" to record.toAccountId,
            "holdingId" to record.holdingId,
            "quantity" to record.quantity,
            "price" to record.price,
            "fee" to record.fee,
            "tax" to record.tax,
            "cost" to record.cost,
            "initial" to record.initial,
            "externalId" to record.externalId,
            "memo" to record.memo,
            F_CREATED_AT to if (record.createdAt > 0) record.createdAt else System.currentTimeMillis(),
        ) + listOfNotNull(
            // 체결금액·정산금액 (v2.21): 쓴 기록만 넣는다
            record.tradeAmount?.let { "tradeAmount" to it },
            record.settleAmount?.let { "settleAmount" to it },
            if (record.costConfirmed) "costConfirmed" to true else null,
        )

    /** 기록의 입력 시각(같은 날 계산 순서)만 바꾼다: 한투 주문 시각으로 바로잡기, 데이터 점검 [매수 먼저 계산] (v2.12). */
    fun setRecordCreatedAt(recordId: String, createdAt: Long) {
        recordsCol.document(recordId).update(F_CREATED_AT, createdAt).logFailure("기록 순서 저장")
    }

    fun deleteRecord(recordId: String) {
        recordsCol.document(recordId).delete().logFailure("기록 삭제")
    }

    fun saveManualUsdKrw(rate: Double?) {
        settingsDoc.set(mapOf("manualUsdKrw" to rate), SetOptions.merge()).logFailure("환율 저장")
    }

    /** 데이터 점검 항목을 무시하거나([ignored]) 다시 본다. */
    fun setCheckIgnored(key: String, ignored: Boolean) {
        val change = if (ignored) FieldValue.arrayUnion(key) else FieldValue.arrayRemove(key)
        settingsDoc.set(mapOf("ignoredChecks" to change), SetOptions.merge()).logFailure("점검 무시 저장")
    }

    private fun <T> Query.listen(mapper: (DocumentSnapshot) -> T?): Flow<List<T>> = callbackFlow {
        val registration = addSnapshotListener { snapshot, error ->
            if (error != null) {
                report("데이터 불러오기", error)
                return@addSnapshotListener
            }
            if (snapshot != null) trySend(snapshot.documents.mapNotNull(mapper))
        }
        awaitClose { registration.remove() }
    }

    private fun Task<*>.logFailure(action: String) {
        addOnFailureListener { report(action, it) }
    }

    private fun report(action: String, error: Exception) {
        Log.w(TAG, "$action 실패", error)
        onError("$action 실패: ${error.localizedMessage}")
    }

    private fun DocumentSnapshot.toAccount(): InvestmentAccount? {
        val name = getString("name") ?: return null
        return InvestmentAccount(
            id = id,
            name = name,
            kind = enumOf(getString("kind"), AccountKind.GENERAL),
            number = getString("number").orEmpty(),
            memo = getString("memo").orEmpty(),
            createdAt = getLong(F_CREATED_AT) ?: 0L,
        )
    }

    private fun DocumentSnapshot.toHolding(): Holding? {
        val accountId = getString("accountId") ?: return null
        return Holding(
            id = id,
            accountId = accountId,
            name = getString("name").orEmpty(),
            code = getString("code").orEmpty(),
            market = enumOf(getString("market"), Market.KR),
            assetType = enumOf(getString("assetType"), AssetType.STOCK),
            manualPrice = getDouble("manualPrice"),
            manualPriceDate = getString("manualPriceDate")?.let(::parseDate),
            createdAt = getLong(F_CREATED_AT) ?: 0L,
            hidden = getBoolean("hidden") == true,
        )
    }

    private fun DocumentSnapshot.toRecord(): Record? {
        val accountId = getString("accountId") ?: return null
        val type = getString("type")?.let { name -> RecordType.entries.firstOrNull { it.name == name } } ?: return null
        val date = getString("date")?.let(::parseDate) ?: return null
        return Record(
            id = id,
            accountId = accountId,
            type = type,
            date = date,
            currency = enumOf(getString("currency"), Currency.KRW),
            amount = getDouble("amount") ?: 0.0,
            krwAmount = getDouble("krwAmount") ?: 0.0,
            toAccountId = getString("toAccountId"),
            holdingId = getString("holdingId"),
            quantity = getDouble("quantity") ?: 0.0,
            price = getDouble("price") ?: 0.0,
            fee = getDouble("fee") ?: 0.0,
            tax = getDouble("tax") ?: 0.0,
            cost = getDouble("cost"),
            initial = getBoolean("initial") ?: false,
            externalId = getString("externalId"),
            memo = getString("memo").orEmpty(),
            createdAt = getLong(F_CREATED_AT) ?: 0L,
            tradeAmount = getDouble("tradeAmount"),
            settleAmount = getDouble("settleAmount"),
            costConfirmed = getBoolean("costConfirmed") ?: false,
        )
    }

    /** { 키: 숫자 } 맵 (숫자가 아닌 값은 버린다). */
    private fun numberMap(value: Any?): Map<String, Double> =
        (value as? Map<*, *>)?.mapNotNull { (k, v) ->
            val key = k as? String ?: return@mapNotNull null
            val number = (v as? Number)?.toDouble() ?: return@mapNotNull null
            key to number
        }?.toMap().orEmpty()

    private fun DocumentSnapshot.toAllocationTarget(): AllocationTarget? {
        val name = getString("name") ?: return null
        val targets = (get("targets") as? Map<*, *>)?.mapNotNull { (k, v) ->
            val key = k as? String ?: return@mapNotNull null
            val value = (v as? Number)?.toDouble() ?: return@mapNotNull null
            key to value
        }?.toMap().orEmpty()
        return AllocationTarget(
            id = id,
            name = name,
            accountIds = (get("accountIds") as? List<*>)?.filterIsInstance<String>().orEmpty(),
            targets = targets,
            includeCash = getBoolean("includeCash") ?: false,
            threshold = getDouble("threshold") ?: 3.0,
            createdAt = getLong(F_CREATED_AT) ?: 0L,
            excluded = (get("excluded") as? List<*>)?.filterIsInstance<String>().orEmpty(),
            names = (get("names") as? Map<*, *>)?.mapNotNull { (k, v) ->
                val key = k as? String ?: return@mapNotNull null
                val value = v as? String ?: return@mapNotNull null
                key to value
            }?.toMap().orEmpty(),
            units = numberMap(get("units")),
            prices = numberMap(get("prices")),
            noBuy = (get("noBuy") as? List<*>)?.filterIsInstance<String>().orEmpty(),
            // 예전 설정에는 상대 기준이 없다 (절대 기준만)
            relative = getDouble("relative"),
            // 상단 기준을 따로 쓸 때만 있다
            upper = (get("upper") as? Map<*, *>)?.let { m ->
                (m["threshold"] as? Number)?.let { ToleranceRule(it.toDouble(), (m["relative"] as? Number)?.toDouble()) }
            },
            groups = readGroups(get("groups")),
            pools = (get("pools") as? Map<*, *>).orEmpty().mapNotNull { (k, v) ->
                val id = k as? String ?: return@mapNotNull null
                val n = (v as? Number)?.toInt() ?: return@mapNotNull null
                id to n
            }.toMap(),
            buyIn = (get("buyIn") as? Map<*, *>).orEmpty().mapNotNull { (k, v) ->
                val key = k as? String ?: return@mapNotNull null
                key to (v as? List<*>)?.filterIsInstance<String>().orEmpty()
            }.toMap(),
        )
    }

    /** 자산군 (v2.23): { id: { name, members, ratios, buyMode, buyOrder, sellMode, sellOrder } } → id 순. */
    private fun readGroups(value: Any?): List<AllocationGroup> =
        (value as? Map<*, *>).orEmpty().mapNotNull { (k, v) ->
            val id = k as? String ?: return@mapNotNull null
            val m = v as? Map<*, *> ?: return@mapNotNull null
            val strings = { f: String -> (m[f] as? List<*>)?.filterIsInstance<String>().orEmpty() }
            val mode = { f: String -> GroupMode.entries.firstOrNull { it.name == m[f] } ?: GroupMode.PRIORITY }
            AllocationGroup(
                id = id,
                name = m["name"] as? String ?: return@mapNotNull null,
                members = strings("members"),
                ratios = numberMap(m["ratios"]),
                buyMode = mode("buyMode"),
                buyOrder = strings("buyOrder"),
                sellMode = mode("sellMode"),
                sellOrder = strings("sellOrder"),
            )
        }.sortedBy { it.id }

    private fun parseDate(text: String): LocalDate? = runCatching { LocalDate.parse(text) }.getOrNull()

    private inline fun <reified E : Enum<E>> enumOf(name: String?, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default

    private companion object {
        const val TAG = "PortfolioRepository"
        const val F_CREATED_AT = "createdAt"
    }
}
