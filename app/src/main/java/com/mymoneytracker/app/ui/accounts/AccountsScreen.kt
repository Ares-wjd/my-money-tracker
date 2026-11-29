package com.mymoneytracker.app.ui.accounts

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import com.mymoneytracker.app.ui.common.StatTile
import com.mymoneytracker.app.ui.theme.LocalMoneyColors
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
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
import com.mymoneytracker.app.ui.PortfolioViewModel
import com.mymoneytracker.app.ui.common.fabContainerColor
import com.mymoneytracker.app.ui.common.fabContentColor
import com.mymoneytracker.app.ui.common.AccountKindBadge
import com.mymoneytracker.app.ui.common.SectionCard
import com.mymoneytracker.app.ui.common.accountDescription
import com.mymoneytracker.app.ui.common.LoadingBox
import com.mymoneytracker.app.ui.common.PlaceholderContent
import com.mymoneytracker.app.ui.common.profitColor
import com.mymoneytracker.core.MoneyFormat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(
    viewModel: PortfolioViewModel,
    onOpenAccount: (String) -> Unit,
    onAddAccount: () -> Unit,
) {
    val summary by viewModel.summary.collectAsStateWithLifecycle()

    Scaffold(
        topBar = { TopAppBar(title = { Text("계좌") }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAddAccount,
                containerColor = fabContainerColor(),
                contentColor = fabContentColor(),
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("계좌 추가") },
            )
        },
    ) { padding ->
        val current = summary
        when {
            current == null -> LoadingBox(Modifier.padding(padding))
            current.accounts.isEmpty() -> PlaceholderContent(
                "투자 계좌가 없습니다",
                "계좌 추가를 눌러 증권 계좌를 등록하세요.",
                Modifier.padding(padding),
            )
            else -> LazyColumn(
                modifier = Modifier.padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            ) {
                // 스톤 테마 (v2.18): 전체 요약 카드 + 계좌마다 카드 (투자금·수익금·수익률 3칸)
                item {
                    SectionCard(highlighted = true) {
                        Text(
                            "전체 평가금 · ${current.accounts.size}개 계좌",
                            style = MaterialTheme.typography.labelLarge,
                            color = LocalMoneyColors.current.heroLabel,
                        )
                        Text(MoneyFormat.won(current.valueKrw), style = MaterialTheme.typography.headlineMedium)
                        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        TrioStats(current.investedKrw, current.profitKrw, current.returnRate)
                    }
                }
                items(current.accounts, key = { it.account.id }) { account ->
                    Spacer(Modifier.height(10.dp))
                    SectionCard(Modifier.clip(MaterialTheme.shapes.large).clickable { onOpenAccount(account.account.id) }) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            AccountKindBadge(account.account.kind)
                            Text(
                                account.account.name,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (account.brokerLinked) {
                                Text(
                                    "한투 연결",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier
                                        .border(1.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.extraSmall)
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                        Text(MoneyFormat.won(account.valueKrw), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 6.dp))
                        TrioStats(account.investedKrw, account.profitKrw, account.returnRate)
                        Text(
                            listOf(
                                accountDescription(account.account.kind.label, account.account.number),
                                "보유 ${account.holdings.count { it.position.quantity > 0 }}종목",
                            ).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

/** 투자금 · 수익금 · 수익률 3칸 (v2.18). */
@Composable
private fun TrioStats(invested: Double, profit: Double, rate: Double?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatTile("투자금", MoneyFormat.won(invested), Modifier.weight(1f), onHero = true, shortValue = MoneyFormat.shortWon(invested))
        StatTile("수익금", MoneyFormat.signedWon(profit), Modifier.weight(1f), valueColor = profitColor(profit), onHero = true, shortValue = MoneyFormat.shortWon(profit))
        StatTile("수익률", rate?.let { MoneyFormat.rate(it) } ?: "-", Modifier.weight(1f), valueColor = profitColor(rate), onHero = true)
    }
}
