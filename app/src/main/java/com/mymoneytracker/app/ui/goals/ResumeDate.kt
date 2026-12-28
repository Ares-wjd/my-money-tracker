package com.mymoneytracker.app.ui.goals

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import com.mymoneytracker.app.ui.common.DateField
import java.time.LocalDate

/** 쉬는 목표의 "모으기 시작할 날" (v2.29, 선택). null 이면 직접 켤 때까지 쉰다. */
@Composable
internal fun ResumeDateField(date: LocalDate?, onChange: (LocalDate?) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = date != null,
                // 처음 켜면 내년 1월 1일
                onCheckedChange = { onChange(if (it) LocalDate.of(LocalDate.now().year + 1, 1, 1) else null) },
            )
            Text("시작할 날 정하기", style = MaterialTheme.typography.bodyMedium)
        }
        if (date != null) DateField("모으기 시작할 날", date, onChange)
        Text(
            if (date != null) "이날부터 저절로 다시 계산에 들어갑니다." else "직접 [다시 모으기]를 누를 때까지 쉽니다.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 시작할 날이 맞는지: 내일 이후, 목표일([due], 구독은 null)보다 앞. */
internal fun resumeProblem(date: LocalDate?, due: LocalDate?): String? = when {
    date == null -> null
    !date.isAfter(LocalDate.now()) -> "모으기 시작할 날은 내일 이후로 고르세요."
    due != null && !date.isBefore(due) -> "모으기 시작할 날은 목표일보다 앞이어야 합니다."
    else -> null
}
