package com.mymoneytracker.app.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.ui.text.font.FontWeight
import com.mymoneytracker.app.ui.theme.LocalMoneyColors
import java.time.LocalDate
import com.mymoneytracker.core.portfolio.Dividends
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mymoneytracker.app.data.KisClient
import com.mymoneytracker.app.ui.ApiStatus
import com.mymoneytracker.app.ui.ChartState
import com.mymoneytracker.app.ui.PortfolioData
import com.mymoneytracker.app.ui.PortfolioViewModel
import com.mymoneytracker.app.ui.RefreshState
import com.mymoneytracker.app.ui.common.AccountKindBadge
import com.mymoneytracker.app.ui.common.AppLogo
import com.mymoneytracker.app.ui.common.ProfitPill
import com.mymoneytracker.app.ui.common.StatTile
import com.mymoneytracker.app.ui.common.accountDescription
import com.mymoneytracker.app.ui.common.ListRow
import com.mymoneytracker.app.ui.common.LoadingBox
import com.mymoneytracker.app.ui.common.SectionCard
import com.mymoneytracker.app.ui.common.WarningText
import com.mymoneytracker.app.ui.common.formatDate
import com.mymoneytracker.app.ui.common.profitColor
import com.mymoneytracker.core.MoneyFormat
import com.mymoneytracker.core.portfolio.TodayChange
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: PortfolioViewModel,
    onOpenAccount: (String) -> Unit,
    onAddAccount: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenToday: () -> Unit,
    onOpenPeriod: () -> Unit,
    onOpenDataCheck: () -> Unit = {},
    alertsBlocked: Boolean = false,
    onOpenAlerts: () -> Unit = {},
    onOpenDividends: () -> Unit = {},
) {
    val data by viewModel.data.collectAsStateWithLifecycle()
    val todayChange by viewModel.todayChange.collectAsStateWithLifecycle()
    val refresh by viewModel.refresh.collectAsStateWithLifecycle()
    val chart by viewModel.chart.collectAsStateWithLifecycle()
    val apiStatus by viewModel.apiStatus.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AppLogo(30.dp)
                        Text("Money Tracker", style = MaterialTheme.typography.titleLarge)
                    }
                },
                actions = {
                    if (refresh.running) {
                        CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                    } else {
                        IconButton(onClick = { viewModel.refreshQuotes() }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "시세 새로고침")
                        }
                    }
                },
            )
        },
    ) { padding ->
        val current = data
        if (current == null) {
            LoadingBox(Modifier.padding(padding))
        } else {
            HomeContent(
                current = current,
                refresh = refresh,
                chart = chart,
                apiStatus = apiStatus,
                padding = padding,
                viewModel = viewModel,
                onOpenAccount = onOpenAccount,
                onAddAccount = onAddAccount,
                onOpenSettings = onOpenSettings,
                todayChange = todayChange,
                onOpenToday = onOpenToday,
                onOpenPeriod = onOpenPeriod,
                onOpenDataCheck = onOpenDataCheck,
                alertsBlocked = alertsBlocked,
                onOpenAlerts = onOpenAlerts,
                onOpenDividends = onOpenDividends,
            )
        }
    }
}

@Composable
private fun HomeContent(
    current: PortfolioData,
    refresh: RefreshState,
    chart: ChartState,
    apiStatus: ApiStatus,
    padding: PaddingValues,
    viewModel: PortfolioViewModel,
    onOpenAccount: (String) -> Unit,
    onAddAccount: () -> Unit,
    onOpenSettings: () -> Unit,
    todayChange: TodayChange?,
    onOpenToday: () -> Unit,
    onOpenPeriod: () -> Unit,
    onOpenDataCheck: () -> Unit,
    alertsBlocked: Boolean = false,
    onOpenAlerts: () -> Unit = {},
    onOpenDividends: () -> Unit = {},
) {
    val kisToken by viewModel.kisTokenState.collectAsStateWithLifecycle()
    val summary = current.summary
    // 올해·연평균 수익률 (그래프 일별 값으로 계산, 계산 중이면 숨김)
    val stored by viewModel.storedCharts.collectAsStateWithLifecycle()
    val periodText = remember(current, stored) { periodLine(current, stored, null) }
    LazyColumn(
        modifier = Modifier.padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        apiStatus.daysUntilKisExpiry()?.let { days ->
            if (days <= 30) {
                item {
                    SectionCard {
                        WarningText(
                            if (days < 0) {
                                "한국투자증권 Open API 서비스가 만료되었습니다. KIS Developers 에서 갱신하세요."
                            } else {
                                "한국투자증권 Open API 서비스가 ${days}일 뒤 만료됩니다. KIS Developers 에서 갱신하세요 (만료 30일 전부터 가능)."
                            },
                        )
                    }
                }
            }
        }

        if (current.accounts.isEmpty()) {
            item {
                SectionCard(title = "첫 투자 계좌를 등록해 보세요") {
                    Text(
                        "계좌를 만들고 입금·매수 기록을 남기면 투자금과 수익률이 자동으로 계산됩니다.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onClick = onAddAccount) { Text("계좌 추가") }
                }
            }
            return@LazyColumn
        }

        item {
            SectionCard(highlighted = true) {
                // 스톤 테마 (v2.18, 시안 홈): 총 평가금 · 수익 · 투자금 · 오늘
                val heroLabel = LocalMoneyColors.current.heroLabel
                Text("총 평가금", style = MaterialTheme.typography.labelLarge, color = heroLabel)
                Text(
                    MoneyFormat.won(summary.valueKrw),
                    style = MaterialTheme.typography.headlineMedium,
                )
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        // 수익률을 계산할 수 없으면(투자금 0) 수익금만
                        MoneyFormat.signedWon(summary.profitKrw) + (summary.returnRate?.let { " " + MoneyFormat.rate(it) } ?: ""),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = profitColor(summary.profitKrw),
                    )
                    Text("투자금 ${MoneyFormat.won(summary.investedKrw)}", style = MaterialTheme.typography.bodySmall, color = heroLabel)
                }
                Text(
                    "배당 미포함 ${MoneyFormat.rate(summary.returnRateExDividends)} · 누적 배당 ${MoneyFormat.won(summary.dividendsKrw)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = heroLabel,
                )
                todayChange?.let { change ->
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth().clickable(onClick = onOpenToday), verticalAlignment = Alignment.CenterVertically) {
                        Text("오늘", style = MaterialTheme.typography.bodyMedium, color = heroLabel, modifier = Modifier.weight(1f))
                        val todayColor = if (change.live) profitColor(change.totalKrw) else heroLabel
                        Text(
                            MoneyFormat.signedWon(change.totalKrw) + (change.rate?.let { " " + MoneyFormat.rate(it) } ?: ""),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = todayColor,
                        )
                    }
                }
                if (periodText.isNotEmpty()) {
                    Text(
                        "$periodText ›",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(top = 6.dp).clickable(onClick = onOpenPeriod),
                    )
                }
                val footnote = listOfNotNull(
                    current.usdKrw?.let { rate ->
                        "환율 ${MoneyFormat.decimal(rate, 2)}원" +
                            (current.usdKrwDate?.let { " (${listOfNotNull(formatDate(it), current.usdKrwSource).joinToString(" · ")})" } ?: " (직접 입력)")
                    },
                    refresh.lastRefreshedAt?.let { "시세 " + SimpleDateFormat("M/d HH:mm", Locale.KOREA).format(Date(it)) },
                ).joinToString(" · ")
                if (footnote.isNotEmpty()) {
                    Text(
                        footnote,
                        style = MaterialTheme.typography.labelMedium,
                        color = LocalMoneyColors.current.heroLabel,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }

        // 알림을 켰는데 필수 설정(알림 권한·배터리 최적화 제외)이 꺼졌으면 (v2.11)
        if (alertsBlocked) {
            item {
                SectionCard(Modifier.clickable(onClick = onOpenAlerts)) {
                    Text("⚠ 알림이 멈췄어요 · 설정 필요 ›", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }

        // 데이터 점검: 무시하지 않은 🔴·🟠 가 있을 때만
        if (current.checkAlerts > 0) {
            item {
                SectionCard(Modifier.clickable(onClick = onOpenDataCheck)) {
                    Text(
                        "⚠ 데이터 점검 ${current.checkAlerts}건 ›",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        // 오전 9시까지 토큰을 기다리는 중 (v2.16): 오류가 아니라 회색 안내
        if (kisToken.waiting) {
            item {
                Text(
                    KisClient.WAIT_MESSAGE,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }

        if (summary.missingFx || summary.missingPrice || refresh.errors.isNotEmpty()) {
            item {
                SectionCard {
                    if (summary.missingFx) {
                        WarningText("달러 자산이 있지만 환율이 없어 원화 합계에서 빠져 있습니다.")
                    }
                    if (summary.missingPrice) {
                        WarningText("현재가가 없는 종목이 있어 평가금에서 빠져 있습니다. 종목 화면에서 가격을 입력하세요.")
                    }
                    refresh.errors.take(4).forEach { WarningText(it) }
                    // 일시적인 호출 한도 오류만 있으면 설정을 열 필요가 없다
                    if (summary.missingFx || refresh.errors.any { it != KisClient.RATE_LIMIT_MESSAGE && !it.endsWith(KisClient.RATE_LIMIT_MESSAGE) }) {
                        TextButton(onClick = onOpenSettings) { Text("설정 열기") }
                    }
                }
            }
        }

        // 오늘 변동 (시세가 있는 종목이 하나라도 있으면)
        todayChange?.let { change ->
            item { TodayChangeCard(change, rememberNow(), onOpenToday) }
        }

        item {
            val chosen by viewModel.chartBenchmarks.collectAsStateWithLifecycle()
            val chartToday = LocalDate.now()
            val series = remember(current, stored, chart.selection.accountId) { flowSeries(current, stored, chart.selection.accountId, chartToday) }
            val rangeStart = chart.selection.range.start(chartToday)
            val lines = remember(current, series, chart.points, chosen, rangeStart) { benchmarkLines(current, series, chart.points, chosen, chartToday, rangeStart) }
            AssetChartCard(
                state = chart,
                accounts = current.accounts,
                onSelectInterval = viewModel::selectChartInterval,
                onSelectAccount = viewModel::selectChartAccount,
                onSelectRange = viewModel::selectChartRange,
                benchmarks = lines,
                chosenBenchmarks = chosen,
                benchmarkComputing = series == null,
                onToggleBenchmark = { index -> viewModel.setChartBenchmarks(if (index in chosen) chosen - index else chosen + index) },
            )
        }

        item {
            SectionCard(title = "계좌") {
                summary.accounts.forEachIndexed { index, account ->
                    if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    ListRow(
                        title = account.account.name,
                        subtitle = accountDescription(account.account.kind.label, account.account.number).ifBlank { null },
                        value = MoneyFormat.won(account.valueKrw),
                        subValue = account.returnRate?.let { MoneyFormat.rate(it) },
                        subValueColor = profitColor(account.returnRate),
                        onClick = { onOpenAccount(account.account.id) },
                        leading = { AccountKindBadge(account.account.kind) },
                    )
                }
            }
        }

        // 배당 (v2.13, 맨 아래 v2.14): 배당 기록이나 예정이 있을 때만, 항상 전체 계좌
        item {
            val today = LocalDate.now()
            val div = remember(current) { dividendData(current, today) }
            if (!div.isEmpty) {
                val home = remember(div) { Dividends.home(div.received, div.planned, today) }
                DividendCard(home, onOpenDividends)
            }
        }
    }
}
