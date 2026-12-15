package com.mymoneytracker.app.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.mymoneytracker.app.ui.ChartState
import com.mymoneytracker.app.ui.common.ChipSelector
import com.mymoneytracker.app.ui.common.LabeledValue
import com.mymoneytracker.app.ui.common.SectionCard
import com.mymoneytracker.app.ui.common.SegmentedPills
import com.mymoneytracker.app.ui.common.WarningText
import com.mymoneytracker.app.ui.common.formatDate
import com.mymoneytracker.app.ui.common.profitColor
import com.mymoneytracker.core.MoneyFormat
import com.mymoneytracker.core.chart.ChartCalculator
import com.mymoneytracker.core.chart.ChartInterval
import com.mymoneytracker.core.chart.ChartRange
import com.mymoneytracker.core.chart.ChartPoint
import com.mymoneytracker.core.model.InvestmentAccount
import com.mymoneytracker.core.portfolio.BenchmarkIndex
import com.mymoneytracker.app.ui.theme.LocalDarkTheme
import com.mymoneytracker.app.ui.theme.LocalMoneyColors

/** 자산 추이 그래프: 평가금(진녹색 실선)과 투자금(황색 점선). 그래프를 누르거나 끌면 그 날짜의 값을 보여준다. */
@Composable
fun AssetChartCard(
    state: ChartState,
    accounts: List<InvestmentAccount>,
    onSelectInterval: (ChartInterval) -> Unit,
    onSelectAccount: (String?) -> Unit,
    onSelectRange: ((ChartRange) -> Unit)? = null,
    benchmarks: List<BenchmarkLine> = emptyList(),
    chosenBenchmarks: Set<BenchmarkIndex> = emptySet(),
    benchmarkComputing: Boolean = false,
    onToggleBenchmark: ((BenchmarkIndex) -> Unit)? = null,
) {
    SectionCard(title = "자산 추이") {
        // 보는 기간 (v2.14) · 그 기간에 맞는 보기 단위만
        onSelectRange?.let { SegmentedPills(ChartRange.entries, state.selection.range, { it.label }, it) }
        SegmentedPills(state.selection.range.intervals, state.selection.interval, { it.label }, onSelectInterval)
        if (accounts.size > 1) {
            ChipSelector(
                "계좌",
                listOf<String?>(null) + accounts.map { it.id },
                state.selection.accountId,
                { id -> if (id == null) "전체" else accounts.firstOrNull { it.id == id }?.name.orEmpty() },
                onSelectAccount,
            )
        }
        if (state.points.size < 2) {
            Text(
                when {
                    state.loading -> "과거 시세를 받는 중입니다..."
                    state.computing -> "그래프를 계산하는 중입니다..."
                    else -> "기록이 쌓이면 그래프가 표시됩니다."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LineChart(state.points, benchmarks, valueDots = state.selection.range.valueDots(state.selection.interval))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Legend(chartValueColor(), dashed = false, label = "평가금")
            Legend(chartInvestedColor(), dashed = false, label = "투자금")
            if (state.loading || state.computing) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    if (state.loading) "과거 시세를 받는 중" else "그래프 계산 중",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        state.errors.take(3).forEach { WarningText(it) }
        if (onToggleBenchmark != null && state.points.size >= 2) {
            BenchmarkSection(chosenBenchmarks, benchmarks, benchmarkComputing, onToggleBenchmark)
        }
    }
}

/** 그래프 색 (웹과 같은 값, 색각 이상 구분 검사 통과): 평가금 진녹색, 투자금 황색. */
@Composable
private fun chartValueColor(): Color = MaterialTheme.colorScheme.primary

@Composable
private fun chartInvestedColor(): Color = LocalMoneyColors.current.gold

/** 범례: 그래프와 같은 선 모양(실선/점선)으로 보여준다. */
@Composable
private fun Legend(color: Color, dashed: Boolean, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(width = 22.dp, height = 8.dp)) {
            drawLine(
                color,
                Offset(2f, size.height / 2),
                Offset(size.width - 2f, size.height / 2),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())) else null,
            )
        }
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun LineChart(points: List<ChartPoint>, benchmarks: List<BenchmarkLine> = emptyList(), valueDots: Boolean = false) {
    var selected by remember(points) { mutableStateOf(points.lastIndex) }
    val valueColor = chartValueColor()
    val investedColor = chartInvestedColor()
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val markerColor = MaterialTheme.colorScheme.onSurface

    val benchValues = benchmarks.flatMap { b -> b.values.filterNotNull() }
    val maxValue = maxOf(points.maxOf { maxOf(it.valueKrw, it.investedKrw) }, benchValues.maxOrNull() ?: Double.NEGATIVE_INFINITY)
    val minValue = minOf(points.minOf { minOf(it.valueKrw, it.investedKrw) }, benchValues.minOrNull() ?: Double.POSITIVE_INFINITY)
    val benchColors = benchmarks.map { benchmarkColor(it.index) }
    // 금액 보조선 (웹과 같은 규칙): 위아래 끝 = 첫·마지막 보조선
    val ticks = remember(minValue, maxValue) { ChartCalculator.niceTicks(minValue, maxValue) }
    val top = ticks.last()
    val bottom = ticks.first()
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val labels = ticks.map { textMeasurer.measure(ChartCalculator.axisLabel(it), labelStyle) }
    val density = LocalDensity.current
    // 왼쪽 금액 칸 폭, 위아래로 글자 절반만큼 여유 (맨 위·아래 보조선 글자가 잘리지 않게)
    val labelWidth = labels.maxOf { it.size.width } + with(density) { 6.dp.toPx() }
    val labelHalf = labels.maxOf { it.size.height } / 2f

    Column {
        val point = points[selected.coerceIn(0, points.lastIndex)]
        Text(formatDate(point.date), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LabeledValue("평가금", MoneyFormat.won(point.valueKrw), bold = true)
        LabeledValue("투자금", MoneyFormat.won(point.investedKrw))
        LabeledValue(
            "수익금",
            MoneyFormat.signedWon(point.profitKrw) +
                (if (point.investedKrw > 0) " · ${MoneyFormat.rate(point.profitKrw / point.investedKrw)}" else ""),
            valueColor = profitColor(point.profitKrw),
        )
        val pointIndex = selected.coerceIn(0, points.lastIndex)
        benchmarks.forEachIndexed { k, b ->
            val v = b.values.getOrNull(pointIndex) ?: return@forEachIndexed
            LabeledValue(
                "${b.index.label}이면",
                MoneyFormat.shortWon(v) + " (" + signedShortWon(point.valueKrw - v) + ")",
                valueColor = benchColors[k],
            )
        }
        Spacer(Modifier.height(8.dp))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(180.dp)
                .pointerInput(points, labelWidth) {
                    detectTapGestures { offset -> selected = indexAt(offset.x - labelWidth, size.width - labelWidth, points.size) }
                }
                .pointerInput(points, labelWidth) {
                    detectDragGestures { change, _ ->
                        selected = indexAt(change.position.x - labelWidth, size.width - labelWidth, points.size)
                    }
                },
        ) {
            val left = labelWidth
            val w = size.width - left
            val chartTop = labelHalf
            val h = size.height - labelHalf * 2
            fun x(i: Int) = left + if (points.size == 1) w / 2 else w * i / (points.size - 1)
            fun y(v: Double) = (chartTop + h - (v - bottom) / (top - bottom) * h).toFloat()

            ticks.forEachIndexed { k, t ->
                val gy = y(t)
                drawLine(gridColor, Offset(left, gy), Offset(size.width, gy), strokeWidth = 1f)
                val label = labels[k]
                drawText(label, topLeft = Offset(left - label.size.width - 6.dp.toPx(), gy - label.size.height / 2f))
            }
            val investedPath = Path().apply {
                points.forEachIndexed { i, p -> if (i == 0) moveTo(x(i), y(p.investedKrw)) else lineTo(x(i), y(p.investedKrw)) }
            }
            drawPath(
                investedPath,
                investedColor,
                // 투자금은 금색 실선 (v2.22, 지수 점선과 헷갈리지 않게 평가금보다 가늘게)
                style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            benchmarks.forEachIndexed { k, b ->
                val path = Path()
                var started = false
                b.values.forEachIndexed { i, v ->
                    if (v == null) return@forEachIndexed
                    if (!started) path.moveTo(x(i), y(v)) else path.lineTo(x(i), y(v))
                    started = true
                }
                drawPath(
                    path,
                    benchColors[k],
                    style = Stroke(
                        width = 2.dp.toPx(),
                        cap = if (b.index == BenchmarkIndex.SPX) StrokeCap.Round else StrokeCap.Butt,
                        join = StrokeJoin.Round,
                        pathEffect = benchmarkDash(b.index, this),
                    ),
                )
            }
            val valuePath = Path().apply {
                points.forEachIndexed { i, p -> if (i == 0) moveTo(x(i), y(p.valueKrw)) else lineTo(x(i), y(p.valueKrw)) }
            }
            drawPath(valuePath, valueColor, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            // 올해 + 1달, 전체 + 1년이면 평가금 점마다 동그란 점 (v2.22)
            if (valueDots) {
                points.forEachIndexed { i, p -> drawCircle(valueColor, radius = 3.5.dp.toPx(), center = Offset(x(i), y(p.valueKrw))) }
            }

            val si = selected.coerceIn(0, points.lastIndex)
            drawLine(markerColor.copy(alpha = 0.4f), Offset(x(si), chartTop), Offset(x(si), chartTop + h), strokeWidth = 2f)
            drawCircle(valueColor, radius = 9f, center = Offset(x(si), y(points[si].valueKrw)))
        }
        Row(Modifier.fillMaxWidth().padding(start = with(density) { labelWidth.toDp() }), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatDate(points.first().date), style = MaterialTheme.typography.labelSmall)
            Text(formatDate(points.last().date), style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun indexAt(x: Float, width: Float, count: Int): Int {
    // x 가 음수(왼쪽 금액 칸)면 첫 점
    if (count <= 1 || width <= 0f) return 0
    return ((x / width) * (count - 1)).let { kotlin.math.round(it).toInt() }.coerceIn(0, count - 1)
}
