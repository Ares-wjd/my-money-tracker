package com.mymoneytracker.app.ui.goals

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.Alignment
import com.mymoneytracker.app.ui.common.fabContainerColor
import com.mymoneytracker.app.ui.common.fabContentColor
import com.mymoneytracker.app.ui.common.GoalProgressBar
import com.mymoneytracker.app.ui.common.InkCard
import com.mymoneytracker.app.ui.common.appCardColors
import com.mymoneytracker.app.ui.common.cardTitleStyle
import com.mymoneytracker.app.ui.theme.LocalMoneyColors
import com.mymoneytracker.app.ui.common.appCardBorder
import com.mymoneytracker.core.goals.GoalUnit
import com.mymoneytracker.core.model.SavingsGoal
import com.mymoneytracker.core.goals.SubscriptionStatus
import com.mymoneytracker.core.goals.SavingsSummary
import kotlin.math.roundToLong
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mymoneytracker.app.ui.common.LoadingBox
import com.mymoneytracker.app.ui.common.PlaceholderContent
import com.mymoneytracker.core.MoneyFormat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoalsScreen(
    viewModel: GoalsViewModel,
    onOpenAccount: (String) -> Unit,
    onAddAccount: () -> Unit,
) {
    val data by viewModel.data.collectAsStateWithLifecycle()

    Scaffold(
        topBar = { TopAppBar(title = { Text("목표") }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAddAccount,
                containerColor = fabContainerColor(),
                contentColor = fabContentColor(),
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("목적통장 추가") },
            )
        },
    ) { padding ->
        val current = data
        when {
            current == null -> LoadingBox(Modifier.padding(padding))
            current.accounts.isEmpty() -> PlaceholderContent(
                "목적통장이 없습니다",
                "IT기기금, 지출 통장처럼 목적별 통장을 만들고 목표를 등록하면\n매달 넣어야 할 금액을 계산해 드립니다.",
                Modifier.padding(padding),
            )
            else -> LazyColumn(
                modifier = Modifier.padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    // 스톤 테마 (v2.18, 시안 목표): 요약 카드에 잔액 합계 · 이번 달 넣을 금액을 같은 크기로
                    InkCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text("통장 잔액 합계", style = MaterialTheme.typography.labelLarge, color = LocalMoneyColors.current.heroLabel)
                                Text(MoneyFormat.won(current.accounts.sumOf { it.balance }), style = MaterialTheme.typography.headlineSmall)
                            }
                            Column(Modifier.weight(1f)) {
                                Text("이번 달 넣을 금액", style = MaterialTheme.typography.labelLarge, color = LocalMoneyColors.current.heroLabel)
                                Text(MoneyFormat.won(current.summaries.sumOf { it.totalMonthlyPayment }), style = MaterialTheme.typography.headlineSmall)
                            }
                        }
                    }
                }
                items(current.summaries, key = { it.account.id }) { summary ->
                    SavingsSummaryCard(summary, onClick = { onOpenAccount(summary.account.id) })
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SavingsSummaryCard(summary: SavingsSummary, onClick: () -> Unit) {
    val account = summary.account
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, colors = appCardColors(), border = appCardBorder()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(account.name, style = cardTitleStyle())
                    // 잔액을 크게 (v2.18)
                    Text(MoneyFormat.won(account.balance), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 4.dp))
                    Text(
                        "연 ${MoneyFormat.decimal(account.annualRate * 100, 2)}%" +
                            (account.balanceDate?.let { " · ${it.monthValue}.${it.dayOfMonth} 기준" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "월 ${MoneyFormat.won(summary.totalMonthlyPayment)}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (account.subAccounts.size > 1 || account.subAccounts.any { it.number.isNotBlank() }) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    account.subAccounts.forEach { sub ->
                        Text(
                            "${sub.name} ${MoneyFormat.won(sub.balance).removeSuffix("원")}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(50))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            // 목표 하나 또는 그룹 하나씩 (하나로 계산하는 그룹은 합계로)
            summary.units.forEach { unit ->
                when (unit) {
                    is GoalUnit.Single -> unit.progress.subscription?.let { s -> SubscriptionLine(unit.progress.goal, s, unit.progress.monthlyPayment) }
                        ?: GoalLine(unit.progress.goal.name, unit.progress.achievedRate, unit.progress.allocated, unit.progress.goal.amount, unit.progress.monthlyPayment)
                    is GoalUnit.Group -> {
                        val c = unit.combined
                        if (c != null) {
                            GoalLine("${unit.group.name} (그룹)", c.achievedRate, c.allocated, c.amount, c.monthlyPayment)
                        } else {
                            unit.members.forEach { m -> GoalLine(m.goal.name, m.achievedRate, m.allocated, m.goal.amount, m.monthlyPayment) }
                        }
                    }
                }
            }
            if (summary.paused.isNotEmpty()) {
                Text(
                    "쉬는 목표 ${summary.paused.size}개: " + summary.paused.joinToString(", ") { it.goal.name },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun GoalLine(name: String, rate: Double, allocated: Double, amount: Double, monthly: Double) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1)
            Text("${(rate * 100).roundToLong()}%", style = MaterialTheme.typography.labelLarge)
        }
        GoalProgressBar(rate.toFloat())
        Row {
            Text(
                "${MoneyFormat.shortWon(allocated).removeSuffix("원")} / ${MoneyFormat.shortWon(amount)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text("월 ${MoneyFormat.won(monthly)}", style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** 구독 목표 한 줄 (v2.19): 이름 · "구독" · 기간 막대 · "월 12만원 · 2030.11까지 · 남은 46회" · 이번 달 넣을 금액. */
@Composable
private fun SubscriptionLine(goal: SavingsGoal, s: SubscriptionStatus, monthly: Double) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(goal.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1)
            Text("구독", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        if (goal.intervalMonths > 0) GoalProgressBar((s.paid.toDouble() / goal.intervalMonths).toFloat())
        Row {
            Text(
                "월 ${MoneyFormat.shortWon(goal.amount)} · " +
                    (s.lastDate?.let { "${it.year}.${it.monthValue}까지 · 남은 ${s.paymentsLeft}회" } ?: "끝 없음") +
                    if (!s.active) " · 시작 전" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text("월 ${MoneyFormat.won(monthly)}", style = MaterialTheme.typography.labelMedium)
        }
    }
}
