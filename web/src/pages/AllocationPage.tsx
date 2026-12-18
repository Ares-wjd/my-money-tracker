import { useState } from 'react';
import { Card, PlaceholderBadge, TickerBadge, Warning } from '../components/ui';
import { WonField } from '../components/form';
import { allocationView, buyOnly, groupHasRatios, isSplit, type BuyPlan, groupRatio, isCodeless, isHighlighted, keyOf, rebalance, toleranceLabel, toleranceRange, type AllocationRow, type AllocationView, type TradeSuggestion } from '../core/allocation';
import { decimal, manwon, parseDecimal, signedWon, usd, won } from '../core/format';
import { today } from '../core/dates';
import { tradeUsdKrw } from '../core/market';
import { averageCostKrwByKey, realizedInYear, TAX_LIMIT_KRW } from '../core/overseasTax';
import { useAppData } from '../data/DataContext';
import { AllocationForm } from '../forms/AllocationForm';
import { quantityUnit, type Holding } from '../model';
import type { AllocationTarget } from '../core/allocation';

type Ring = 'current' | 'target' | 'compare';
const RINGS: readonly Ring[] = ['current', 'target', 'compare'];
const RING_LABEL: { [r in Ring]: string } = { current: '실제', target: '목표', compare: '비교' };
const SELECTED_KEY = 'allocation_selected';
const RING_KEY = 'allocation_ring';
const USE_CASH_KEY = 'allocation_use_cash';
/** 검증한 범주 팔레트 색 수. 9~16번째는 같은 색에 빗금, 17번째부터는 "기타" 로 묶는다. */
const PALETTE = 8;
const MAX_COLORS = PALETTE * 2;

const read = (key: string): string | null => {
  try {
    return localStorage.getItem(key);
  } catch {
    return null;
  }
};
const write = (key: string, value: string) => {
  try {
    localStorage.setItem(key, value);
  } catch {
    // 저장 안 되는 환경은 무시
  }
};

const pct = (w: number) => `${decimal(w * 100, 1)}%`;
/** 색: 종목 순서(목표 큰 순)로 고정 — 실제/목표를 바꿔도 같은 종목은 같은 색. */
const colorOf = (index: number) => (index < MAX_COLORS ? `var(--series-${(index % PALETTE) + 1})` : 'var(--series-other)');
/** 9~16번째 종목은 빗금 무늬로 구분 */
const isStriped = (index: number) => index >= PALETTE && index < MAX_COLORS;

interface Slice {
  key: string;
  name: string;
  color: string;
  striped: boolean;
  weight: number;
}

function slicesOf(rows: readonly AllocationRow[], weight: (r: AllocationRow) => number): Slice[] {
  const slices: Slice[] = [];
  let other = 0;
  rows.forEach((r, i) => {
    if (i < MAX_COLORS) slices.push({ key: r.key, name: r.name, color: colorOf(i), striped: isStriped(i), weight: weight(r) });
    else other += weight(r);
  });
  if (other > 0) slices.push({ key: '__other', name: '기타', color: colorOf(MAX_COLORS), striped: false, weight: other });
  return slices.filter((s) => s.weight > 0);
}

/** 범례: 종목 순서(목표 큰 순) 그대로, 색 6개 + 기타. */
function legendOf(rows: readonly AllocationRow[]): { key: string; name: string; color: string; striped: boolean }[] {
  const items = rows.slice(0, MAX_COLORS).map((r, i) => ({ key: r.key, name: r.name, color: colorOf(i), striped: isStriped(i) }));
  if (rows.length > MAX_COLORS) items.push({ key: '__other', name: `기타 ${rows.length - MAX_COLORS}종목`, color: colorOf(MAX_COLORS), striped: false });
  return items;
}

function arc(cx: number, cy: number, r0: number, r1: number, a0: number, a1: number): string {
  // 한 바퀴 전체는 반씩 나눠 그린다
  if (a1 - a0 >= Math.PI * 2 - 1e-6) return arc(cx, cy, r0, r1, a0, a0 + Math.PI) + arc(cx, cy, r0, r1, a0 + Math.PI, a1);
  const p = (r: number, a: number) => `${cx + r * Math.sin(a)} ${cy - r * Math.cos(a)}`;
  const large = a1 - a0 > Math.PI ? 1 : 0;
  return `M${p(r1, a0)} A${r1} ${r1} 0 ${large} 1 ${p(r1, a1)} L${p(r0, a1)} A${r0} ${r0} 0 ${large} 0 ${p(r0, a0)} Z`;
}

function RingPaths({ slices, r0, r1, hovered, onHover }: { slices: Slice[]; r0: number; r1: number; hovered: string | null; onHover: (k: string | null) => void }) {
  const total = slices.reduce((s, x) => s + x.weight, 0);
  let a = 0;
  return (
    <>
      {slices.map((s) => {
        const a0 = a;
        a += total > 0 ? (s.weight / total) * Math.PI * 2 : 0;
        const d = arc(110, 110, r0, r1, a0, a);
        const dim = hovered !== null && hovered !== s.key ? 'dim' : '';
        return (
          <g key={s.key}>
            <path d={d} fill={s.color} className={dim} onMouseEnter={() => onHover(s.key)} onMouseLeave={() => onHover(null)}>
              <title>{`${s.name} ${pct(s.weight)}`}</title>
            </path>
            {/* 9번째부터는 같은 색 위에 빗금 */}
            {s.striped && <path d={d} fill="url(#donut-stripe)" className={dim} style={{ pointerEvents: 'none', stroke: 'none' }} />}
          </g>
        );
      })}
    </>
  );
}

function Donut({ view, ring }: { view: AllocationView; ring: Ring }) {
  const [hovered, setHovered] = useState<string | null>(null);
  const current = slicesOf(view.rows, (r) => r.currentWeight);
  const target = slicesOf(view.rows, (r) => r.targetWeight);
  const hoveredRow = view.rows.find((r) => r.key === hovered);
  const hoveredOther = hovered === '__other';
  const otherRows = view.rows.slice(MAX_COLORS);
  const sum = (rows: AllocationRow[], f: (r: AllocationRow) => number) => rows.reduce((s, r) => s + f(r), 0);

  let centerLabel = ring === 'target' ? '목표' : '합계';
  let centerValue = ring === 'target' ? `${decimal(view.rows.reduce((s, r) => s + r.targetWeight, 0) * 100, 0)}%` : manwonShort(view.totalKrw);
  if (hoveredRow || hoveredOther) {
    centerLabel = hoveredRow ? hoveredRow.name : '기타';
    const cw = hoveredRow ? hoveredRow.currentWeight : sum(otherRows, (r) => r.currentWeight);
    const tw = hoveredRow ? hoveredRow.targetWeight : sum(otherRows, (r) => r.targetWeight);
    centerValue = ring === 'target' ? pct(tw) : ring === 'current' ? pct(cw) : `${pct(cw)} / ${pct(tw)}`;
  }

  return (
    <div className="donut-wrap">
      <svg className="donut" viewBox="0 0 220 220" role="img" aria-label={`비중 도넛 그래프 (${RING_LABEL[ring]})`}>
        <defs>
          <pattern id="donut-stripe" width="5" height="5" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
            <rect width="1.6" height="5" style={{ fill: 'var(--card)' }} />
          </pattern>
        </defs>
        {ring === 'compare' ? (
          <>
            <RingPaths slices={current} r0={78} r1={108} hovered={hovered} onHover={setHovered} />
            <RingPaths slices={target} r0={50} r1={72} hovered={hovered} onHover={setHovered} />
          </>
        ) : (
          <RingPaths slices={ring === 'current' ? current : target} r0={66} r1={108} hovered={hovered} onHover={setHovered} />
        )}
        <text x="110" y="104" textAnchor="middle" className="donut-center-label">{centerLabel.length > 10 ? centerLabel.slice(0, 9) + '…' : centerLabel}</text>
        <text x="110" y="128" textAnchor="middle" className="donut-center-value" style={ring === 'compare' && (hoveredRow || hoveredOther) ? { fontSize: 15 } : undefined}>
          {centerValue}
        </text>
      </svg>
      <div className="donut-legend" aria-label="범례">
        <div className="donut-legend-row muted small">
          <span />
          <span>종목</span>
          <span className="num">실제</span>
          <span className="num">목표</span>
        </div>
        {legendOf(view.rows).map((s) => {
          const row = view.rows.find((r) => r.key === s.key);
          const cw = row ? row.currentWeight : sum(otherRows, (r) => r.currentWeight);
          const tw = row ? row.targetWeight : sum(otherRows, (r) => r.targetWeight);
          return (
            <div key={s.key} className="donut-legend-row" onMouseEnter={() => setHovered(s.key)} onMouseLeave={() => setHovered(null)}>
              <span className={s.striped ? 'swatch striped' : 'swatch'} style={{ backgroundColor: s.color }} />
              <span>{s.name}</span>
              <span className="num">{pct(cw)}</span>
              <span className="num">{pct(tw)}</span>
            </div>
          );
        })}
        {ring === 'compare' && <span className="ring-note">바깥 고리: 실제 · 안쪽 고리: 목표</span>}
      </div>
    </div>
  );
}

function manwonShort(value: number): string {
  if (value >= 1e8) return `${decimal(value / 1e8, 2)}억`;
  if (value >= 1e4) return `${decimal(value / 1e4, 0)}만`;
  return won(value);
}

/** 배지가 없는 줄의 회색 배지 글자: 예수금은 "현금", 미보유 종목은 코드(없으면 "티커 없음"). */
function placeholderText(r: AllocationRow): string {
  if (r.group) return '자산군';
  if (r.isCash) return '현금';
  const code = r.key.includes(':') && !isCodeless(r.key) ? r.key.slice(r.key.indexOf(':') + 1) : '';
  return code ? code.slice(0, 6) : '티커 없음';
}

/** 제외한 종목 키 → 종목 이름 (없으면 코드). */
function excludedName(key: string, holdings: readonly Holding[]): string {
  return holdings.find((h) => keyOf(h) === key)?.name ?? (key.includes(':') ? key.slice(key.indexOf(':') + 1) : key);
}

function tradeText(s: TradeSuggestion, usdKrw: number | null): string {
  const parts = [won(Math.abs(s.amountKrw))];
  if (s.row.isForeign && usdKrw) parts.push(usd(Math.abs(s.amountKrw) / usdKrw));
  // 1주 단위면 정확한 주 수, 금액 단위(소수점 매수)면 대략 주 수 (금현물은 g)
  const unit = quantityUnit(s.row.holding?.assetType);
  if (s.shares !== null) parts.push(s.fractional ? `약 ${decimal(s.shares, 2)}${unit}` : `${decimal(s.shares, 0)}${unit}`);
  return parts.join(' · ');
}

/** 계산기 한 줄: 종목(자산군에 묶였으면 "금 · KRX 금현물")과 금액·주 수. */
function TradeRow({ s, usdKrw, prefix }: { s: TradeSuggestion; usdKrw: number | null; prefix: string }) {
  return (
    <div className="row">
      <span>{s.row.isCash ? '예수금으로 남김' : s.groupName ? `${s.groupName} · ${s.row.name}` : s.row.name}</span>
      <strong>{prefix}{tradeText(s, usdKrw)}</strong>
    </div>
  );
}

export function AllocationPage() {
  const data = useAppData();
  const [editing, setEditing] = useState<{ existing: AllocationTarget | null } | null>(null);
  const [selectedId, setSelectedId] = useState<string | null>(() => read(SELECTED_KEY));
  const [ring, setRing] = useState<Ring>(() => (RINGS as readonly string[]).includes(read(RING_KEY) ?? '') ? (read(RING_KEY) as Ring) : 'compare');
  const [amountText, setAmountText] = useState('');
  // 이체 묶음을 나눴을 때 (v2.24): 묶음 번호 → 넣을 돈
  const [poolTexts, setPoolTexts] = useState<{ [pool: number]: string }>({});
  const [showRebalance, setShowRebalance] = useState(false);
  // 현재 예수금도 함께 쓰기 (기본 켬, 이 브라우저에 기억)
  const [useCash, setUseCash] = useState(() => read(USE_CASH_KEY) !== 'off');

  const targets = data.allocationTargets;
  const selected = targets.find((t) => t.id === selectedId) ?? targets[0] ?? null;
  const select = (id: string) => {
    setSelectedId(id);
    write(SELECTED_KEY, id);
  };
  const view = selected ? allocationView(selected, data.summary.accounts, data.usdKrw) : null;
  const amount = parseDecimal(amountText) ?? 0;
  const split = view !== null && isSplit(view);
  const pools = view?.pools ?? [];
  const poolInputs = new Map(pools.map((p) => [p.id, parseDecimal(poolTexts[p.id] ?? '') ?? 0]));
  const input = split ? [...poolInputs.values()].reduce((s, v) => s + v, 0) : amount;
  const plan: BuyPlan = view ? buyOnly(view, amount, useCash, poolInputs) : { trades: [], leftoverKrw: 0, poolKrw: 0, cashUsedKrw: 0 };
  const buys = plan.trades;
  // 사고팔기: 해외 매도의 실현이익이 올해 양도세 한도(240만원)를 넘지 않게
  const day = today();
  const fxAt = (d: string) => tradeUsdKrw(data.market, d, day);
  const yearRealized = realizedInYear(data.holdings, data.records, Number(day.slice(0, 4)), fxAt, data.usdKrw);
  const rebalancePlan = view && selected
    ? rebalance(view, {
        realizedKrw: yearRealized.realizedKrw,
        averageCostKrw: averageCostKrwByKey(data.holdings.filter((h) => selected.accountIds.includes(h.accountId)), data.records, fxAt, data.usdKrw),
        limitKrw: TAX_LIMIT_KRW,
        estimated: yearRealized.estimated,
      })
    : { trades: [], tax: null };
  const trades = rebalancePlan.trades;
  const tax = rebalancePlan.tax;
  const showTax = tax !== null && (view?.rows.some((r) => r.isForeign) ?? false);

  return (
    <div className="stack">
      <div className="page-head">
        <h1 className="page-title">비중</h1>
        <button className="primary small-button" onClick={() => setEditing({ existing: null })}>+ 비중 설정 추가</button>
      </div>

      {!selected || !view ? (
        <Card title="비중 설정이 없습니다">
          <p className="muted">ISA 자산배분, 미국 개별주처럼 계좌별 목표 비중을 정하면 실제 비중과 비교하고, 비중에 맞춰 얼마씩 사면 되는지 계산해 드립니다.</p>
        </Card>
      ) : (
        <>
          {targets.length > 1 && (
            <div className="allocation-picker" role="radiogroup" aria-label="비중 설정">
              {targets.map((t) => (
                <button key={t.id} role="radio" aria-checked={t.id === selected.id} className={t.id === selected.id ? 'choice on' : 'choice'} onClick={() => select(t.id)}>
                  {t.id === selected.id && <span aria-hidden="true">✓ </span>}
                  {t.name}
                </button>
              ))}
            </div>
          )}

          <Card
            title={selected.name}
            action={<button className="small-button" onClick={() => setEditing({ existing: selected })}>편집</button>}
          >
            <p className="muted small">
              {selected.accountIds.map((id) => data.lookup.account(id)?.name).filter(Boolean).join(', ') || '대상 계좌 없음'}
              {' · '}합계 {won(view.totalKrw)}{selected.includeCash ? ' (예수금 포함)' : ''} · 허용 범위 {toleranceLabel(selected)}
            </p>
            {selected.excluded.length > 0 && (
              <p className="muted small">제외: {selected.excluded.map((k) => excludedName(k, data.holdings)).join(', ')}</p>
            )}
            {view.missingPrice && <Warning>현재가가 없는 종목이 있어 비중에서 빠져 있습니다.</Warning>}
            <div className="segmented" role="radiogroup" aria-label="그래프 보기">
              {RINGS.map((r) => (
                <button key={r} role="radio" aria-checked={ring === r} className={ring === r ? 'on' : ''} onClick={() => { setRing(r); write(RING_KEY, r); }}>
                  {RING_LABEL[r]}
                </button>
              ))}
            </div>
            <Donut view={view} ring={ring} />
          </Card>

          <Card title="목표와 실제">
            {(() => {
              const out = view.rows.filter((r) => isHighlighted(view, r)).length;
              return (
                <p className={out > 0 ? 'small strong' : 'muted small'}>
                  {out > 0 ? `허용 범위 밖 ${out}종목` : '모든 종목이 허용 범위 안'} · 기준 {toleranceLabel(selected)} (목표 0% 종목은 제외)
                </p>
              );
            })()}
            <div className="table-wrap">
              <table className="table">
                <thead>
                  <tr>
                    <th>종목</th>
                    <th className="num">목표</th>
                    <th className="num">실제</th>
                    <th className="num">차이</th>
                    <th className="num optional">평가금</th>
                  </tr>
                </thead>
                <tbody>
                  {view.rows.map((r) => {
                    const hl = isHighlighted(view, r);
                    // 부족은 파랑, 초과는 빨강 (기준 이내는 색 없음)
                    const dir = r.diffPoints > 0 ? 'over' : 'short';
                    return [
                      <tr key={r.key} className={hl ? dir : ''}>
                        <td>
                          <span className="toggle-row">
                            {/* 배지가 없는 줄(예수금·미보유)도 같은 폭의 회색 배지로 이름 시작 위치를 맞춘다 */}
                            {r.holding ? (
                              <TickerBadge code={r.holding.code} name={r.holding.name} market={r.holding.market} assetType={r.holding.assetType} />
                            ) : (
                              <PlaceholderBadge text={placeholderText(r)} />
                            )}
                            <span>{r.name}</span>
                          </span>
                        </td>
                        <td className="num">
                          {pct(r.targetWeight)}
                          {r.targetWeight > 0 && (() => {
                            const range = toleranceRange(view, r);
                            return range ? <span className="range-hint">{decimal(range[0], 2)}~{decimal(range[1], 2)}%</span> : null;
                          })()}
                        </td>
                        <td className="num">{pct(r.currentWeight)}</td>
                        <td className="num strong">
                          {r.diffPoints > 0 ? '+' : ''}{decimal(r.diffPoints, 1)}%p
                          {hl && <span className={`diff-tag ${dir}`}>{r.diffPoints > 0 ? '▲ 초과' : '▼ 부족'}</span>}
                        </td>
                        <td className="num optional">{won(r.valueKrw)}</td>
                      </tr>,
                    ].concat(
                      // 자산군 (v2.23): 묶인 종목별 평가금과 자산군 안 실제 비율 (비율을 정했으면 목표도)
                      r.group
                        ? [
                            <tr key={`${r.key}-members`} className="group-members-row">
                              <td colSpan={5}>
                                <div className="group-members muted small">
                                  {(r.members ?? []).map((m) => (
                                    <span key={m.key}>
                                      · {m.name} · {won(m.valueKrw)} · 자산군 안 {pct(r.valueKrw > 0 ? m.valueKrw / r.valueKrw : 0)}
                                      {groupHasRatios(r.group!) ? ` (목표 ${decimal(groupRatio(r.group!, m.key) * 100, 1)}%)` : ''}
                                    </span>
                                  ))}
                                </div>
                              </td>
                            </tr>,
                          ]
                        : [],
                    );
                  })}
                </tbody>
              </table>
            </div>
          </Card>

          <Card title="매수 계산기">
            <p className="muted small">넣을 돈을 입력하면, 팔지 않고 사기만 해서 목표에 가장 가까워지도록 종목별로 얼마를 살지 알려 드립니다. 목표 대비 덜 채운(상대적으로 더 부족한) 종목부터 삽니다. 매수 단위(1주 또는 금액 단위)에 맞춰 내림하고, 남은 돈도 덜 채운 종목부터 더 삽니다. 계좌에 없는 종목은 현재가를 넣어야 주 수가 나옵니다.</p>
            {split ? (
              // 계좌 사이에 옮길 수 없으면 묶음마다 넣을 돈 (v2.24)
              pools.map((p) => (
                <WonField key={p.id} label={`${p.label}에 넣을 돈`} value={poolTexts[p.id] ?? ''} onChange={(v) => setPoolTexts({ ...poolTexts, [p.id]: v })} preview={manwon} quick />
              ))
            ) : (
              <WonField label="이번에 넣을 돈" value={amountText} onChange={setAmountText} preview={manwon} quick />
            )}
            {view.cashKrw > 0 && (
              <label className="check small">
                <input
                  type="checkbox"
                  checked={useCash}
                  onChange={(e) => {
                    setUseCash(e.target.checked);
                    write(USE_CASH_KEY, e.target.checked ? 'on' : 'off');
                  }}
                />
                현재 예수금도 함께 쓰기 ({won(view.cashKrw)})
              </label>
            )}
            {plan.poolKrw > 0 && plan.cashUsedKrw > 0 && (
              <p className="muted small">
                사용할 돈: 넣을 돈 {won(input)} + 예수금 {won(plan.cashUsedKrw)} = <strong>{won(plan.poolKrw)}</strong>
              </p>
            )}
            {plan.poolKrw > 0 && buys.length === 0 && <p className="muted small">목표 비중이 있는 종목이 없습니다.</p>}
            {split
              ? // 묶음별로 나눠서 (v2.24)
                pools.map((p) => {
                  const lines = buys.filter((s) => s.pool === p.id);
                  const left = plan.leftoverByPool?.get(p.id) ?? 0;
                  if (lines.length === 0 && left < 1) return null;
                  return (
                    <div key={p.id}>
                      <div className="pool-head">{p.label}</div>
                      {lines.map((s) => <TradeRow key={s.row.key} s={s} usdKrw={data.usdKrw} prefix="" />)}
                      {left >= 1 && (
                        <div className="row muted">
                          <span>남는 돈</span>
                          <span>{won(left)}</span>
                        </div>
                      )}
                    </div>
                  );
                })
              : buys.map((s) => <TradeRow key={s.row.key} s={s} usdKrw={data.usdKrw} prefix="" />)}
            {selected.noBuy.length > 0 && (
              <p className="muted small">지금 매수 안 함: {selected.noBuy.map((k) => view.rows.find((r) => r.key === k)?.name ?? excludedName(k, data.holdings)).join(', ')}</p>
            )}
            {!split && plan.poolKrw > 0 && plan.leftoverKrw >= 1 && (
              <div className="row muted">
                <span>남는 돈 (매수 단위 때문에)</span>
                <span>{won(plan.leftoverKrw)}</span>
              </div>
            )}
            <button className="text-button align-start" aria-expanded={showRebalance} onClick={() => setShowRebalance(!showRebalance)}>
              팔기까지 해서 정확히 맞추려면 {showRebalance ? '▴' : '▾'}
            </button>
            {showRebalance &&
              (trades.length === 0 ? (
                <p className="muted small">이미 목표와 같습니다.</p>
              ) : (
                split ? (
                  // 묶음별로 나눠서, 계좌 사이에 옮길 수 없어 남는 차이도 (v2.24)
                  <>
                    {pools.map((p) => {
                      const lines = trades.filter((s) => s.pool === p.id);
                      const left = rebalancePlan.leftoverByPool?.get(p.id) ?? 0;
                      if (lines.length === 0 && left < 1) return null;
                      return (
                        <div key={p.id}>
                          <div className="pool-head">{p.label}</div>
                          {lines.map((s) => <TradeRow key={`${s.row.key}-${s.amountKrw > 0}`} s={s} usdKrw={data.usdKrw} prefix={s.amountKrw > 0 ? '사기 ' : '팔기 '} />)}
                          {left >= 1 && (
                            <div className="row muted">
                              <span>쓰지 못하고 남는 돈</span>
                              <span>{won(left)}</span>
                            </div>
                          )}
                        </div>
                      );
                    })}
                    {(rebalancePlan.unfilled ?? []).length > 0 && (
                      <p className="muted small">계좌 사이에 옮길 수 없어 남는 차이: {rebalancePlan.unfilled!.map(([r, a]) => `${r.name} ${won(a)} 덜 삼`).join(', ')}</p>
                    )}
                  </>
                ) : (
                  trades.map((s) => <TradeRow key={s.row.key} s={s} usdKrw={data.usdKrw} prefix={s.amountKrw > 0 ? '사기 ' : '팔기 '} />)
                )
              ))}
            {showRebalance && showTax && tax && (
              <div className="sub-card">
                <span className="field-label">해외 양도세 한도 (연 공제 250만원, 계산 한도 {manwon(tax.limitKrw)})</span>
                <div className="row">
                  <span>올해 해외 실현손익{tax.estimated ? ' (추정, 환율 일부 없음)' : ' (추정)'}</span>
                  <span>{signedWon(tax.realizedKrw)}</span>
                </div>
                <div className="row">
                  <span>이번 매도로 생기는 손익</span>
                  <span>{signedWon(tax.plannedGainKrw)}</span>
                </div>
                <div className="row">
                  <strong>합계</strong>
                  <strong>{signedWon(tax.realizedKrw + tax.plannedGainKrw)} / {manwon(tax.limitKrw)}</strong>
                </div>
                {tax.reduced.length > 0 && (
                  <p className="small strong">
                    한도 때문에 매도를 줄였습니다: {tax.reduced.map(([r, c]) => `${r.name} ${won(c)}`).join(', ')} (매수도 같은 비율로 줄임)
                  </p>
                )}
                <p className="muted small">매도 기록으로 계산한 추정값입니다 (매매일 환율·이동평균). 실제 신고 금액과 다를 수 있어 10만원 여유를 둡니다.</p>
              </div>
            )}
          </Card>
        </>
      )}

      {editing && (
        <AllocationForm existing={editing.existing} onClose={() => setEditing(null)} onSaved={(id) => select(id)} />
      )}
    </div>
  );
}
