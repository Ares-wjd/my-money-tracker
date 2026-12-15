import { useEffect, useMemo, useState, type KeyboardEvent, type PointerEvent } from 'react';
import { CHART_INTERVAL_LABEL, CHART_RANGES, CHART_RANGE_LABEL, fitInterval, pointDates, rangeIntervals, rangeStart, series, valueDots, type ChartInterval, type ChartPoint, type ChartRange } from '../core/chart';
import { assembleChart, firstDates } from '../core/chartStore';
import { formatDate, formatShortDate, today as todayOf } from '../core/dates';
import { shortWon, signedWon, won } from '../core/format';
import { useData, type AppData } from '../data/DataContext';
import { profitClass, Warning } from './ui';
import { BENCHMARK_LABEL } from '../core/benchmark';
import { usePeriodSeries } from '../pages/periodData';
import { BenchmarkSection, benchmarkLines, readStored, signedShort, useChartBenchmarks, writeStored } from './Benchmark';

/** 축 눈금용 짧은 금액: 1.2억, 1,278만, 5,000 */
export function compactWon(value: number): string {
  const abs = Math.abs(value);
  const sign = value < 0 ? '-' : '';
  if (abs >= 1e8) return `${sign}${(abs / 1e8).toFixed(abs >= 1e9 ? 0 : 1).replace(/\.0$/, '')}억`;
  if (abs >= 1e4) return `${sign}${Math.round(abs / 1e4).toLocaleString('en-US')}만`;
  return `${sign}${Math.round(abs).toLocaleString('en-US')}`;
}

/** 위아래 여유를 둔 보기 좋은 눈금 (3~5개). */
function niceTicks(min: number, max: number): number[] {
  if (min === max) {
    const pad = Math.max(1, Math.abs(max) * 0.1);
    min -= pad;
    max += pad;
  }
  const rough = (max - min) / 4;
  const mag = Math.pow(10, Math.floor(Math.log10(rough)));
  const step = [1, 2, 2.5, 5, 10].map((m) => m * mag).find((s) => s >= rough) ?? rough;
  const start = Math.floor(min / step) * step;
  const ticks: number[] = [];
  for (let v = start; v <= max + step * 0.001; v += step) ticks.push(v);
  if (ticks[ticks.length - 1] < max) ticks.push(ticks[ticks.length - 1] + step);
  return ticks;
}

const HEIGHT = 260;
const PAD = { top: 12, right: 12, bottom: 28, left: 56 };

export function AssetChart({ data }: { data: AppData }) {
  const { chartComputing } = useData();
  // 기간 (v2.14, 기기에 기억): 기간에 맞는 보기 단위만, 지금 단위는 가장 가까운 것으로
  const [range, setRangeState] = useState<ChartRange>(() => {
    const stored = readStored('chartRange');
    return (CHART_RANGES as readonly string[]).includes(stored ?? '') ? (stored as ChartRange) : 'ALL';
  });
  const [interval, setChartInterval] = useState<ChartInterval>(() => fitInterval(range, 'MONTH'));
  const chooseRange = (next: ChartRange) => {
    setRangeState(next);
    setChartInterval((iv) => fitInterval(next, iv));
    writeStored('chartRange', next);
  };
  const [accountId, setAccountId] = useState<string | null>(null);
  const [selected, setSelected] = useState<number | null>(null);
  const [showTable, setShowTable] = useState(false);
  // 그래프 칸이 다시 그려질 때(표 ↔ 그래프 전환 등)마다 폭을 다시 잰다.
  const [box, setBox] = useState<HTMLDivElement | null>(null);
  const [width, setWidth] = useState(800);

  useEffect(() => {
    if (!box) return;
    const observer = new ResizeObserver(([entry]) => setWidth(Math.max(280, Math.floor(entry.contentRect.width))));
    observer.observe(box);
    return () => observer.disconnect();
  }, [box]);

  const today = todayOf();
  const from = rangeStart(range, today);
  // 저장된 일별 값 + 현재가로 바로 계산한 오늘 값 (모든 보기 단위가 전체 기간)
  const { points, pending } = useMemo(() => {
    const firsts = firstDates(data.accounts.filter((a) => accountId === null || a.id === accountId), data.records);
    if (firsts.size === 0) return { points: [] as ChartPoint[], pending: false };
    const { manualUsdKrw } = data.settings;
    if (data.charts === null) {
      // 저장값을 읽을 수 없으면 (보안 규칙 게시 전) 바로 계산
      const first = [...firsts.values()].sort()[0];
      const dates = pointDates(interval, today, from !== null && from > first ? from : first);
      return { points: series(dates, today, data.accounts, data.holdings, data.records, data.market, manualUsdKrw, accountId), pending: false };
    }
    const todayPoint = series([today], today, data.accounts, data.holdings, data.records, data.market, manualUsdKrw, accountId)[0];
    return assembleChart(interval, today, firsts, data.charts, todayPoint, from);
  }, [data, interval, accountId, today, from]);
  const computing = chartComputing || pending;
  // 지수 비교 (v2.11): 고른 계좌의 일별 평가금·투자금으로 가상 투자
  const [chosen, toggleBenchmark] = useChartBenchmarks();
  const accountIds = useMemo(() => (accountId === null ? null : new Set([accountId])), [accountId]);
  const flow = usePeriodSeries(data, accountIds);
  const lines = useMemo(
    () => benchmarkLines(flow, points.map((p) => p.date), chosen, data.market, today, from),
    [flow, points, chosen, data.market, today, from],
  );

  useEffect(() => setSelected(null), [interval, accountId, range]);

  const index = selected ?? points.length - 1;
  const point = points[index];
  const values = [...points.flatMap((p) => [p.valueKrw, p.investedKrw]), ...lines.flatMap((l) => l.values.filter((v): v is number => v !== null))];
  const ticks = values.length ? niceTicks(Math.min(...values), Math.max(...values)) : [0, 1];
  const lo = ticks[0];
  const hi = ticks[ticks.length - 1];
  const plotW = width - PAD.left - PAD.right;
  const plotH = HEIGHT - PAD.top - PAD.bottom;
  const x = (i: number) => PAD.left + (points.length <= 1 ? plotW : (i / (points.length - 1)) * plotW);
  const y = (v: number) => PAD.top + plotH - ((v - lo) / (hi - lo || 1)) * plotH;
  const path = (pick: (p: ChartPoint) => number) => points.map((p, i) => `${i === 0 ? 'M' : 'L'}${x(i).toFixed(1)},${y(pick(p)).toFixed(1)}`).join(' ');
  const benchPath = (vals: readonly (number | null)[]) => {
    let started = false;
    return vals
      .map((v, i) => {
        if (v === null) return '';
        const cmd = `${started ? 'L' : 'M'}${x(i).toFixed(1)},${y(v).toFixed(1)}`;
        started = true;
        return cmd;
      })
      .join(' ');
  };

  const onPointer = (e: PointerEvent<SVGSVGElement>) => {
    if (points.length === 0) return;
    const rect = e.currentTarget.getBoundingClientRect();
    const px = ((e.clientX - rect.left) / rect.width) * width;
    const i = points.length <= 1 ? 0 : Math.round(((px - PAD.left) / plotW) * (points.length - 1));
    setSelected(Math.min(points.length - 1, Math.max(0, i)));
  };
  const onKey = (e: KeyboardEvent<SVGSVGElement>) => {
    if (e.key === 'ArrowLeft') setSelected(Math.max(0, index - 1));
    else if (e.key === 'ArrowRight') setSelected(Math.min(points.length - 1, index + 1));
    else return;
    e.preventDefault();
  };
  const xLabels = points.length <= 1 ? [0] : [0, Math.floor((points.length - 1) / 2), points.length - 1].filter((v, i, a) => a.indexOf(v) === i);

  return (
    <section className="card chart-card">
      <div className="card-head">
        <h2>자산 추이</h2>
        <button className="text-button" onClick={() => setShowTable(!showTable)}>{showTable ? '그래프로 보기' : '표로 보기'}</button>
      </div>
      <div className="chart-filters">
        <div className="segmented" role="radiogroup" aria-label="기간">
          {CHART_RANGES.map((r) => (
            <button key={r} role="radio" aria-checked={range === r} className={range === r ? 'on' : ''} onClick={() => chooseRange(r)}>
              {CHART_RANGE_LABEL[r]}
            </button>
          ))}
        </div>
        <div className="segmented" role="radiogroup" aria-label="보기 단위">
          {rangeIntervals(range).map((iv) => (
            <button key={iv} role="radio" aria-checked={interval === iv} className={interval === iv ? 'on' : ''} onClick={() => setChartInterval(iv)}>
              {CHART_INTERVAL_LABEL[iv]}
            </button>
          ))}
        </div>
        {data.accounts.length > 1 && (
          <div className="choices" role="radiogroup" aria-label="계좌">
            {[null, ...data.accounts.map((a) => a.id)].map((id) => (
              <button key={id ?? 'all'} role="radio" aria-checked={accountId === id} className={accountId === id ? 'choice on' : 'choice'} onClick={() => setAccountId(id)}>
                {id === null ? '전체' : data.lookup.account(id)?.name}
              </button>
            ))}
          </div>
        )}
      </div>

      {points.length === 0 ? (
        <p className="muted empty">기록이 생기면 그래프가 그려집니다.</p>
      ) : (
        <>
          <div className="chart-readout" aria-live="polite">
            <span className="muted small">{formatDate(point.date)}{index === points.length - 1 ? ' (현재가 기준)' : ''}</span>
            <span className="readout-main">
              <span className="readout-value">{won(point.valueKrw)}</span>
              <span className={`readout-sub ${profitClass(point.valueKrw - point.investedKrw)}`}>{signedWon(point.valueKrw - point.investedKrw)}</span>
            </span>
            <span className="muted small">투자금 {won(point.investedKrw)} · 누적 배당 {won(point.dividendsKrw)}</span>
            {lines.map((l) => {
              const v = l.values[index];
              return v === null || v === undefined ? null : (
                <span key={l.index} className={`small text-${l.index}`}>
                  {BENCHMARK_LABEL[l.index]}이면 {shortWon(v)} ({signedShort(point.valueKrw - v)})
                </span>
              );
            })}
          </div>
          <div className="legend">
            <span className="legend-item"><svg width="22" height="8" aria-hidden="true"><line x1="1" y1="4" x2="21" y2="4" className="line-value" /></svg>평가금</span>
            <span className="legend-item"><svg width="22" height="8" aria-hidden="true"><line x1="1" y1="4" x2="21" y2="4" className="line-invested" /></svg>투자금</span>
          </div>
          {showTable ? (
            <div className="table-wrap chart-table">
              <table className="table">
                <thead>
                  <tr>
                    <th>날짜</th><th className="num">평가금</th><th className="num">투자금</th><th className="num">수익</th><th className="num">누적 배당</th>
                    {lines.map((l) => <th key={l.index} className="num">{BENCHMARK_LABEL[l.index]}이면</th>)}
                  </tr>
                </thead>
                <tbody>
                  {points.map((p, i) => (
                    <tr key={p.date}>
                      <td>{formatDate(p.date)}</td>
                      <td className="num">{won(p.valueKrw)}</td>
                      <td className="num">{won(p.investedKrw)}</td>
                      <td className={`num ${profitClass(p.valueKrw - p.investedKrw)}`}>{signedWon(p.valueKrw - p.investedKrw)}</td>
                      <td className="num">{won(p.dividendsKrw)}</td>
                      {lines.map((l) => <td key={l.index} className="num">{l.values[i] === null ? '-' : won(l.values[i]!)}</td>)}
                    </tr>
                  )).reverse()}
                </tbody>
              </table>
            </div>
          ) : (
            <div ref={setBox} className="chart-box">
              <svg
                width={width}
                height={HEIGHT}
                viewBox={`0 0 ${width} ${HEIGHT}`}
                role="img"
                aria-label={`자산 추이 그래프, ${points.length}개 시점. 왼쪽·오른쪽 화살표로 시점을 옮길 수 있습니다.`}
                tabIndex={0}
                onPointerMove={onPointer}
                onPointerDown={onPointer}
                onPointerLeave={() => setSelected(null)}
                onKeyDown={onKey}
              >
                {ticks.map((t) => (
                  <g key={t}>
                    <line x1={PAD.left} x2={width - PAD.right} y1={y(t)} y2={y(t)} className="grid" />
                    <text x={PAD.left - 8} y={y(t)} className="axis" textAnchor="end" dominantBaseline="middle">{compactWon(t)}</text>
                  </g>
                ))}
                {xLabels.map((i) => (
                  <text key={i} x={x(i)} y={HEIGHT - 8} className="axis" textAnchor={i === 0 && points.length > 1 ? 'start' : i === points.length - 1 ? 'end' : 'middle'}>
                    {formatShortDate(points[i].date)}
                  </text>
                ))}
                {points.length > 1 && <path d={path((p) => p.investedKrw)} className="line-invested" fill="none" />}
                {points.length > 1 && lines.map((l) => <path key={l.index} d={benchPath(l.values)} className={`line-${l.index}`} fill="none" />)}
                {points.length > 1 && <path d={path((p) => p.valueKrw)} className="line-value" fill="none" />}
                {/* 올해 + 1달, 전체 + 1년이면 평가금 점마다 동그란 점 (v2.22) */}
                {points.length > 1 && valueDots(range, interval) && points.map((p, i) => <circle key={p.date} cx={x(i)} cy={y(p.valueKrw)} r={3.5} className="point-value" />)}
                <line x1={x(index)} x2={x(index)} y1={PAD.top} y2={PAD.top + plotH} className="crosshair" />
                <circle cx={x(index)} cy={y(point.investedKrw)} r={4} className="dot-invested" />
                {lines.map((l) => (l.values[index] === null ? null : <circle key={l.index} cx={x(index)} cy={y(l.values[index]!)} r={4} className={`dot-${l.index}`} />))}
                <circle cx={x(index)} cy={y(point.valueKrw)} r={5} className="dot-value" />
              </svg>
            </div>
          )}
          {points.some((p) => p.missingPrice) && (
            <Warning>
              {points.filter((p) => p.missingPrice).length}개 날짜는 아직 과거 종가가 없어 평가금이 낮게 나옵니다. 폰 앱을 열면 보유 기간의 과거 시세를 받아 저장합니다 (처음 한 번은 시간이 걸림).
            </Warning>
          )}
          <BenchmarkSection chosen={chosen} lines={lines} computing={flow === null} onToggle={toggleBenchmark} />
          <div className="chart-foot">
            <span className="muted small">과거 종가·환율은 폰 앱이 받아 둔 값을 씁니다 (휴일은 그 전 거래일 값).</span>
            {computing && <span className="muted small" role="status">그래프 계산 중…</span>}
          </div>
        </>
      )}
    </section>
  );
}
