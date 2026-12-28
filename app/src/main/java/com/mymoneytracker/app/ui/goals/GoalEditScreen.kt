package com.mymoneytracker.app.ui.goals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mymoneytracker.app.ui.common.formatDate
import com.mymoneytracker.app.ui.common.WarningText
import com.mymoneytracker.app.ui.common.MoneyField
import com.mymoneytracker.app.ui.common.DeleteButton
import com.mymoneytracker.app.ui.common.ChipSelector
import com.mymoneytracker.app.ui.common.ConfirmDialog
import com.mymoneytracker.app.ui.common.DateField
import com.mymoneytracker.app.ui.common.LoadingBox
import com.mymoneytracker.app.ui.common.NumberField
import com.mymoneytracker.app.ui.common.TextInput
import com.mymoneytracker.core.MoneyFormat
import com.mymoneytracker.core.goals.GoalCalculator
import com.mymoneytracker.core.model.GoalType
import com.mymoneytracker.core.model.SavingsGoal
import java.time.LocalDate
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoalEditScreen(
    viewModel: GoalsViewModel,
    accountId: String,
    goalId: String?,
    onBack: () -> Unit,
    onDone: () -> Unit,
) {
    val data by viewModel.data.collectAsStateWithLifecycle()
    val existing = goalId?.let { data?.goal(it) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (goalId == null) "목표 추가" else "목표 편집") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") }
                },
            )
        },
    ) { padding ->
        if (goalId != null && existing == null) {
            LoadingBox(Modifier.padding(padding))
        } else {
            GoalForm(
                accountId = existing?.accountId ?: accountId,
                initial = existing,
                modifier = Modifier.padding(padding),
                onSave = {
                    viewModel.saveGoal(it)
                    onDone()
                },
                onDelete = existing?.let { goal ->
                    {
                        viewModel.deleteGoal(goal.id)
                        onDone()
                    }
                },
            )
        }
    }
}

@Composable
private fun GoalForm(
    accountId: String,
    initial: SavingsGoal?,
    modifier: Modifier,
    onSave: (SavingsGoal) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var name by rememberSaveable { mutableStateOf(initial?.name.orEmpty()) }
    var type by rememberSaveable { mutableStateOf(initial?.type ?: GoalType.ONE_TIME) }
    var amountText by rememberSaveable { mutableStateOf(initial?.amount?.roundToLong()?.toString().orEmpty()) }
    // 반복 목표는 지금 계산된 다음 지출일을 보여준다
    var day by rememberSaveable {
        mutableLongStateOf((initial?.let { GoalCalculator.nextDueDate(it, LocalDate.now()) } ?: LocalDate.now().plusYears(1)).toEpochDay())
    }
    var intervalText by rememberSaveable {
        mutableStateOf((initial?.intervalMonths?.takeIf { it > 0 } ?: if (initial?.type == GoalType.SUBSCRIPTION) 12 else initial?.intervalMonths ?: 12).toString())
    }
    // 구독 (v2.19): 끝 없음이면 기간 0
    var endless by rememberSaveable { mutableStateOf(initial?.type == GoalType.SUBSCRIPTION && initial.intervalMonths == 0) }
    val subscription = type == GoalType.SUBSCRIPTION
    // 쉬는 목표 (v2.29): 시작할 날이 지나 저절로 켜진 목표는 꺼진 스위치로 보여준다
    var paused by rememberSaveable { mutableStateOf(initial?.isPaused(LocalDate.now()) == true) }
    var resumeDay by rememberSaveable { mutableStateOf(initial?.takeIf { it.isPaused(LocalDate.now()) }?.resumeDate?.toEpochDay()) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    val amount = MoneyFormat.parseDecimal(amountText)
    val interval = intervalText.toIntOrNull()
    // 저장 버튼이 꺼져 있으면 무엇을 입력해야 하는지 보여준다
    val problem = when {
        name.isBlank() -> "목표 이름을 입력하세요."
        amount == null || amount <= 0 -> if (subscription) "월 금액을 입력하세요." else "목표 금액을 입력하세요."
        type == GoalType.RECURRING && (interval == null || interval !in 1..600) -> "반복 주기(1~600개월)를 입력하세요."
        subscription && !endless && (interval == null || interval !in 1..600) -> "구독 기간(1~600개월)을 입력하세요."
        paused -> resumeProblem(resumeDay?.let(LocalDate::ofEpochDay), LocalDate.ofEpochDay(day).takeIf { !subscription })
        else -> null
    }
    val valid = problem == null

    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TextInput("목표 이름 (예: 노트북, 휴대폰)", name, { name = it }, maxLength = 40)
        ChipSelector("종류", GoalType.entries, type, { it.label }, { type = it })
        MoneyField(if (subscription) "월 금액 (원)" else "목표 금액 (원)", amountText, { amountText = it }, quick = true)
        DateField(
            when (type) {
                GoalType.ONE_TIME -> "목표일"
                GoalType.RECURRING -> "다음 지출일"
                GoalType.SUBSCRIPTION -> "첫 결제일"
            },
            LocalDate.ofEpochDay(day),
            { day = it.toEpochDay() },
        )
        if (subscription) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = endless, onCheckedChange = { endless = it })
                Text("끝 없음 (해지할 때까지 계속)", style = MaterialTheme.typography.bodyMedium)
            }
            if (!endless) {
                NumberField(
                    "구독 기간 (개월, 예: 48 = 4년)",
                    intervalText,
                    { intervalText = it },
                    allowDecimal = false,
                    preview = { v -> if (v >= 12 && v % 12 == 0.0) "${(v / 12).toInt()}년" else "${v.toInt()}개월" },
                )
            }
            val first = LocalDate.ofEpochDay(day)
            Text(
                buildString {
                    append("매달 ${first.dayOfMonth}일 결제")
                    if (!endless && interval != null && interval in 1..600) {
                        val last = first.plusMonths(interval - 1L)
                        append(" · 마지막 ${last.year}.${last.monthValue}")
                        amount?.let { append(" · 총 ${MoneyFormat.won(it * interval)}") }
                    }
                    append("\n구독 중인 달에는 \"이번 달 넣을 금액\"에 월 금액을 그대로 더합니다. 미리 모으지 않아 통장 잔액 배분에서는 빠집니다.")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (type == GoalType.RECURRING) {
            NumberField(
                "반복 주기 (개월, 예: 24 = 2년마다)",
                intervalText,
                { intervalText = it },
                allowDecimal = false,
                preview = { v -> if (v >= 12 && v % 12 == 0.0) "${(v / 12).toInt()}년마다" else "${v.toInt()}개월마다" },
            )
            Text(
                "실제로 사면 목표 카드의 [소비 기록]을 누르세요. 그날부터 주기를 다시 셉니다. 예정일이 지나도 날짜는 저절로 넘어가지 않습니다." +
                    (initial?.spentDates?.takeIf { it.isNotEmpty() }?.let { dates ->
                        "\n지난 소비: " + dates.takeLast(5).reversed().joinToString(", ") { formatDate(it) }
                    } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("지금은 모으지 않기", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "이번 달 넣을 금액과 잔액 배분에서 빼고 \"쉬는 목표\"에 모아 둡니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = paused, onCheckedChange = { paused = it }, modifier = Modifier.padding(start = 8.dp))
        }
        if (paused) ResumeDateField(resumeDay?.let(LocalDate::ofEpochDay), { resumeDay = it?.toEpochDay() })
        problem?.let { WarningText(it) }
        Button(
            onClick = {
                onSave(
                    SavingsGoal(
                        id = initial?.id.orEmpty(),
                        accountId = accountId,
                        name = name.trim(),
                        type = type,
                        amount = amount ?: 0.0,
                        // 반복 목표에 지난 날짜를 넣으면 주기만큼 더한 날짜로 저장한다
                        dueDate = LocalDate.ofEpochDay(day).let { date ->
                            if (type == GoalType.RECURRING && date.isBefore(LocalDate.now())) {
                                GoalCalculator.advancePast(date, interval ?: 12, LocalDate.now())
                            } else {
                                date
                            }
                        },
                        intervalMonths = if (subscription && endless) 0 else interval ?: 12,
                        createdAt = initial?.createdAt ?: 0L,
                        // 그룹·구매 완료는 1회성만, 소비 기록은 반복만
                        groupId = if (type == GoalType.ONE_TIME) initial?.groupId else null,
                        completedDate = if (type == GoalType.ONE_TIME) initial?.completedDate else null,
                        lastSpentDate = if (type == GoalType.RECURRING) initial?.lastSpentDate else null,
                        spentDates = if (type == GoalType.RECURRING) initial?.spentDates.orEmpty() else emptyList(),
                        paused = paused,
                        resumeDate = if (paused) resumeDay?.let(LocalDate::ofEpochDay) else null,
                    ),
                )
            },
            enabled = valid,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("저장") }
        if (onDelete != null) {
            DeleteButton("목표 삭제", onClick = { confirmDelete = true })
        }
    }

    if (confirmDelete && onDelete != null) {
        ConfirmDialog(
            title = "목표 삭제",
            text = "이 목표를 삭제할까요?",
            confirmLabel = "삭제",
            onConfirm = onDelete,
            onDismiss = { confirmDelete = false },
        )
    }
}
