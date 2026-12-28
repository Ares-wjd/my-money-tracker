// Firestore 문서 → 모델. 폰(PortfolioRepository·SavingsRepository·MarketDataRepository)의 읽기 규칙과 같게 맞춘다.
import {
  ACCOUNT_KINDS,
  ASSET_TYPES,
  CURRENCIES,
  GOAL_TYPES,
  MARKETS,
  RECORD_TYPES,
  type AppSettings,
  type Candle,
  type DividendEvent,
  type MarketCalendar,
  type Holding,
  type InvestmentAccount,
  type MarketSnapshot,
  type PriceHistory,
  type Record,
  type SavingsAccount,
  type SavingsGoal,
  type SavingsGoalGroup,
  type SavingsSubAccount,
} from '../model';
import type { AllocationGroup, AllocationTarget, GroupMode, ToleranceRule } from '../core/allocation';
import type { DayValue, StoredChart } from '../core/chartStore';

type Data = { [key: string]: unknown };

export const PRICE_PREFIX = 'price_';
export const FX_DOC = 'fx_USD';
/** 고정된 과거 환율(두 번 받아 같은 값)과 오늘 환율 (latest·latestDate). */
export const FX_CHECKED_DOC = 'fx_USD_checked';
/** 국내 개장일 정보 (krClosed, krFrom, krTo, v2.10). */
export const CALENDAR_DOC = 'calendar';

const DATE_PATTERN = /^\d{4}-\d{2}-\d{2}$/;

const str = (v: unknown): string | null => (typeof v === 'string' ? v : null);
const num = (v: unknown): number | null => (typeof v === 'number' && Number.isFinite(v) ? v : null);
const date = (v: unknown): string | null => (typeof v === 'string' && DATE_PATTERN.test(v) ? v : null);
const oneOf = <T extends string>(values: readonly T[], v: unknown, fallback: T): T =>
  values.includes(v as T) ? (v as T) : fallback;

export function toAccount(id: string, d: Data): InvestmentAccount | null {
  const name = str(d.name);
  if (name === null) return null;
  return {
    id,
    name,
    kind: oneOf(ACCOUNT_KINDS, d.kind, 'GENERAL'),
    number: str(d.number) ?? '',
    memo: str(d.memo) ?? '',
    createdAt: num(d.createdAt) ?? 0,
  };
}

export function toHolding(id: string, d: Data): Holding | null {
  const accountId = str(d.accountId);
  if (accountId === null) return null;
  return {
    id,
    accountId,
    name: str(d.name) ?? '',
    code: str(d.code) ?? '',
    market: oneOf(MARKETS, d.market, 'KR'),
    assetType: oneOf(ASSET_TYPES, d.assetType, 'STOCK'),
    manualPrice: num(d.manualPrice),
    manualPriceDate: date(d.manualPriceDate),
    createdAt: num(d.createdAt) ?? 0,
    ...(d.hidden === true ? { hidden: true } : {}),
  };
}

/** 모르는 유형(더 새 버전이 만든 기록)이나 날짜가 없는 기록은 건너뛴다. */
export function toRecord(id: string, d: Data): Record | null {
  const accountId = str(d.accountId);
  const recordDate = date(d.date);
  if (accountId === null || recordDate === null || !RECORD_TYPES.includes(d.type as Record['type'])) return null;
  return {
    id,
    accountId,
    type: d.type as Record['type'],
    date: recordDate,
    currency: oneOf(CURRENCIES, d.currency, 'KRW'),
    amount: num(d.amount) ?? 0,
    krwAmount: num(d.krwAmount) ?? 0,
    toAccountId: str(d.toAccountId),
    holdingId: str(d.holdingId),
    quantity: num(d.quantity) ?? 0,
    price: num(d.price) ?? 0,
    fee: num(d.fee) ?? 0,
    tax: num(d.tax) ?? 0,
    cost: num(d.cost),
    initial: d.initial === true,
    externalId: str(d.externalId),
    memo: str(d.memo) ?? '',
    createdAt: num(d.createdAt) ?? 0,
    // 체결금액·정산금액·제비용 확정 (v2.21): 있는 기록만
    ...(num(d.tradeAmount) !== null ? { tradeAmount: num(d.tradeAmount) } : {}),
    ...(num(d.settleAmount) !== null ? { settleAmount: num(d.settleAmount) } : {}),
    ...(d.costConfirmed === true ? { costConfirmed: true } : {}),
  };
}

export function toSavingsAccount(id: string, d: Data): SavingsAccount | null {
  const name = str(d.name);
  if (name === null) return null;
  const subAccounts: SavingsSubAccount[] = Array.isArray(d.subAccounts)
    ? d.subAccounts
        .filter((item): item is Data => typeof item === 'object' && item !== null)
        .map((item) => ({ name: str(item.name) ?? '', number: str(item.number) ?? '', balance: num(item.balance) ?? 0 }))
    : // 예전 버전에서 만든 통장: 잔액 하나를 계좌 하나로 옮긴다.
      [{ name: '기본 계좌', number: '', balance: num(d.balance) ?? 0 }];
  return {
    id,
    name,
    subAccounts,
    balanceDate: date(d.balanceDate),
    annualRate: num(d.annualRate) ?? 0,
    memo: str(d.memo) ?? '',
    createdAt: num(d.createdAt) ?? 0,
  };
}

export function toSavingsGoal(id: string, d: Data): SavingsGoal | null {
  const accountId = str(d.accountId);
  const name = str(d.name);
  const dueDate = date(d.dueDate);
  if (accountId === null || name === null || dueDate === null) return null;
  return {
    id,
    accountId,
    name,
    type: oneOf(GOAL_TYPES, d.type, 'ONE_TIME'),
    amount: num(d.amount) ?? 0,
    dueDate,
    intervalMonths: num(d.intervalMonths) ?? 12,
    createdAt: num(d.createdAt) ?? 0,
    groupId: str(d.groupId) || null,
    lastSpentDate: date(d.lastSpentDate),
    spentDates: Array.isArray(d.spentDates) ? d.spentDates.map(date).filter((x): x is string => x !== null) : [],
    completedDate: date(d.completedDate),
    paused: d.paused === true,
    resumeDate: date(d.resumeDate),
  };
}

export function toSavingsGoalGroup(id: string, d: Data): SavingsGoalGroup | null {
  const accountId = str(d.accountId);
  const dueDate = date(d.dueDate);
  if (accountId === null || dueDate === null) return null;
  return {
    id,
    accountId,
    name: str(d.name) ?? '',
    dueDate,
    combined: d.combined !== false,
    createdAt: num(d.createdAt) ?? 0,
  };
}

export function toSettings(d: Data | undefined): AppSettings {
  const ignored = Array.isArray(d?.ignoredChecks) ? d.ignoredChecks.filter((k): k is string => typeof k === 'string') : [];
  return { manualUsdKrw: num(d?.manualUsdKrw), ignoredChecks: ignored };
}

function dateMap(v: unknown): Map<string, number> {
  const result = new Map<string, number>();
  if (typeof v !== 'object' || v === null) return result;
  for (const [key, value] of Object.entries(v)) {
    const d = date(key);
    const n = num(value);
    if (d !== null && n !== null) result.set(d, n);
  }
  return result;
}

/** marketData 컬렉션 문서들(price_<키>, fx_USD, fx_USD_checked) → 시세 스냅샷. 환율은 fx_USD 위에 고정된 값을 덮는다 (폰과 같음). */
export function toMarketSnapshot(docs: readonly { id: string; data: Data }[]): MarketSnapshot {
  const prices = new Map<string, PriceHistory>();
  let recent = new Map<string, number>();
  let checked = new Map<string, number>();
  let usdKrwLatest: [string, number] | null = null;
  let usdKrwLatestSource: string | null = null;
  let calendar: MarketCalendar = { krClosed: new Set(), krFrom: null, krTo: null };
  let dividends = new Map<string, DividendEvent[]>();
  for (const { id, data } of docs) {
    if (id === CALENDAR_DOC) {
      calendar = toCalendar(data);
    } else if (id === DIVIDENDS_DOC) {
      dividends = toDividendSchedule(data);
    } else if (id === FX_DOC) {
      recent = dateMap(data.rates);
    } else if (id === FX_CHECKED_DOC) {
      checked = dateMap(data.rates);
      const rate = num(data.latest);
      const day = date(data.latestDate);
      usdKrwLatest = rate !== null && day !== null ? [day, rate] : null;
      usdKrwLatestSource = typeof data.latestSource === 'string' ? data.latestSource : null;
    } else if (id.startsWith(PRICE_PREFIX)) {
      const latest = num(data.latest);
      prices.set(id.slice(PRICE_PREFIX.length), {
        closes: dateMap(data.closes),
        latest: latest === null ? null : { price: latest, date: date(data.latestDate) },
        prevClose: num(data.prevClose),
        candle: toCandle(data.candle),
      });
    }
  }
  const usdKrw = new Map([...recent, ...checked]);
  return { prices, usdKrw, usdKrwLatest, usdKrwLatestSource, calendar, dividends };
}

/** 한투 배당 일정 문서 (v2.13): marketData/dividends = { schedule: { 시세 키: [{ record, pay, perShare, currency }] }, fetchedOn }. */
export const DIVIDENDS_DOC = 'dividends';

function toDividendSchedule(data: Data): Map<string, DividendEvent[]> {
  const out = new Map<string, DividendEvent[]>();
  const schedule = data.schedule;
  if (typeof schedule !== 'object' || schedule === null) return out;
  for (const [key, list] of Object.entries(schedule as Data)) {
    if (!Array.isArray(list)) continue;
    const events: DividendEvent[] = [];
    for (const item of list) {
      if (typeof item !== 'object' || item === null) continue;
      const e = item as Data;
      const record = date(e.record);
      const perShare = num(e.perShare);
      if (record === null || perShare === null) continue;
      events.push({ record, pay: date(e.pay), perShare, currency: e.currency === 'USD' ? 'USD' : 'KRW' });
    }
    out.set(key, events);
  }
  return out;
}

/** 시세 문서의 candle 맵 → 일봉 (날짜·기준가·현재가가 모두 있어야). */
function toCandle(v: unknown): Candle | null {
  if (typeof v !== 'object' || v === null) return null;
  const c = v as Data;
  const day = date(c.date);
  const base = num(c.base);
  const last = num(c.last);
  if (day === null || base === null || last === null) return null;
  return { date: day, base, last, regular: num(c.regular), at: num(c.at) ?? 0 };
}

/** marketData/calendar 문서 → 국내 개장일 정보. */
export function toCalendar(d: Data | undefined): MarketCalendar {
  const closed = Array.isArray(d?.krClosed) ? d.krClosed.flatMap((x) => (date(x) === null ? [] : [x as string])) : [];
  return { krClosed: new Set(closed), krFrom: date(d?.krFrom), krTo: date(d?.krTo) };
}

/** 가장 최근 "최신가" 저장일 (웹 화면의 시세 기준 표시용). */
export function latestQuoteDate(snapshot: MarketSnapshot): string | null {
  let result: string | null = null;
  for (const history of snapshot.prices.values()) {
    const d = history.latest?.date ?? null;
    if (d !== null && (result === null || d > result)) result = d;
  }
  return result;
}

/** { 키: 숫자 } 맵 (숫자가 아닌 값은 버린다). */
/** 상단 허용 기준 { threshold, relative } (없거나 잘못되면 null = 상단·하단 같은 기준). */
function toleranceRule(v: unknown): ToleranceRule | null {
  if (typeof v !== 'object' || v === null) return null;
  const o = v as { [key: string]: unknown };
  const threshold = num(o.threshold);
  return threshold === null ? null : { threshold, relative: num(o.relative) };
}

function numberMap(v: unknown): { [key: string]: number } {
  const out: { [key: string]: number } = {};
  if (v && typeof v === 'object' && !Array.isArray(v)) {
    for (const [k, x] of Object.entries(v as Data)) {
      const n = num(x);
      if (n !== null) out[k] = n;
    }
  }
  return out;
}

export function toAllocationTarget(id: string, d: Data): AllocationTarget | null {
  const name = str(d.name);
  if (name === null) return null;
  const targets: { [key: string]: number } = {};
  if (d.targets && typeof d.targets === 'object' && !Array.isArray(d.targets)) {
    for (const [k, v] of Object.entries(d.targets as Data)) {
      const n = num(v);
      if (n !== null) targets[k] = n;
    }
  }
  return {
    id,
    name,
    accountIds: Array.isArray(d.accountIds) ? d.accountIds.filter((x): x is string => typeof x === 'string') : [],
    targets,
    includeCash: d.includeCash === true,
    threshold: num(d.threshold) ?? 3,
    relative: num(d.relative),
    upper: toleranceRule(d.upper),
    createdAt: num(d.createdAt) ?? 0,
    excluded: Array.isArray(d.excluded) ? d.excluded.filter((x): x is string => typeof x === 'string') : [],
    names: d.names && typeof d.names === 'object' && !Array.isArray(d.names)
      ? Object.fromEntries(Object.entries(d.names as Data).filter((e): e is [string, string] => typeof e[1] === 'string'))
      : {},
    units: numberMap(d.units),
    prices: numberMap(d.prices),
    noBuy: Array.isArray(d.noBuy) ? d.noBuy.filter((x): x is string => typeof x === 'string') : [],
    ...(d.groups && typeof d.groups === 'object' && !Array.isArray(d.groups) ? { groups: toGroups(d.groups as Data) } : {}),
    // 계좌 간 이체 묶음·살 수 있는 계좌 (v2.24): 있을 때만
    ...(d.pools && typeof d.pools === 'object' && !Array.isArray(d.pools) ? { pools: numberMap(d.pools) } : {}),
    ...(d.buyIn && typeof d.buyIn === 'object' && !Array.isArray(d.buyIn)
      ? { buyIn: Object.fromEntries(Object.entries(d.buyIn as Data).map(([k, v]) => [k, Array.isArray(v) ? v.filter((x): x is string => typeof x === 'string') : []])) }
      : {}),
  };
}

/** 자산군 (v2.23, 폰과 같음): { id: { name, members, ratios, buyMode, buyOrder, sellMode, sellOrder } } → id 순. */
function toGroups(d: Data): AllocationGroup[] {
  const strings = (v: unknown) => (Array.isArray(v) ? v.filter((x): x is string => typeof x === 'string') : []);
  const mode = (v: unknown): GroupMode => (v === 'RATIO' ? 'RATIO' : 'PRIORITY');
  return Object.entries(d)
    .flatMap(([id, v]) => {
      if (!v || typeof v !== 'object' || Array.isArray(v)) return [];
      const g = v as Data;
      const name = str(g.name);
      if (name === null) return [];
      return [{ id, name, members: strings(g.members), ratios: numberMap(g.ratios), buyMode: mode(g.buyMode), buyOrder: strings(g.buyOrder), sellMode: mode(g.sellMode), sellOrder: strings(g.sellOrder) }];
    })
    .sort((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0));
}

/** chartDaily/{계좌id} 문서 → 저장된 그래프 일별 값 (형식이 틀리면 null → 다시 계산). */
export function toStoredChart(d: Data): StoredChart | null {
  const from = date(d.from);
  const to = date(d.to);
  if (from === null || to === null) return null;
  const days = new Map<string, DayValue>();
  if (d.days && typeof d.days === 'object') {
    for (const [k, v] of Object.entries(d.days as Data)) {
      if (date(k) === null || !Array.isArray(v) || v.length < 3 || !v.slice(0, 3).every((x) => typeof x === 'number')) continue;
      days.set(k, { valueKrw: v[0], investedKrw: v[1], dividendsKrw: v[2], missingPrice: v[3] === 1 });
    }
  }
  const strings = (v: unknown) =>
    new Map(v && typeof v === 'object' ? Object.entries(v as Data).filter((e): e is [string, string] => typeof e[1] === 'string') : []);
  return {
    version: num(d.v) ?? 0,
    from,
    to,
    days,
    recSig: strings(d.recSig),
    accSig: str(d.accSig) ?? '',
    priceSig: strings(d.priceSig),
    anchor: date(d.anchor),
  };
}
