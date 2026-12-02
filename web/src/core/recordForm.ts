// 기록 입력 검사와 기록 만들기. 폰 RecordEditScreen 과 같은 규칙·문구.
import { decimal } from './format';
import { quantityBefore } from './portfolio';
import type { Currency, Holding, Record, RecordType } from '../model';

/** 검사용 새 기록 (id 빈 값, createdAt 0 → 그날 맨 뒤). */
const EMPTY_TARGET: Record = {
  id: '', accountId: '', type: 'SELL', date: '', currency: 'KRW', amount: 0, krwAmount: 0, toAccountId: null, holdingId: null,
  quantity: 0, price: 0, fee: 0, tax: 0, cost: null, initial: false, externalId: null, memo: '', createdAt: 0,
};

export interface RecordInput {
  type: RecordType;
  date: string;
  currency: Currency;
  amount: number | null;
  krw: number | null;
  rate: number | null;
  toAccountId: string | null;
  holdingId: string | null;
  quantity: number | null;
  price: number | null;
  /** 체결금액·정산금액 (v2.21, 선택) */
  tradeAmount: number | null;
  settleAmount: number | null;
  cost: CostInput;
  memo: string;
}

/**
 * 매수·매도의 제비용 입력 (core CostInput 과 같음). 수수료·세금을 쓰면 제비용합은 그 합(제비용합 칸은 잠김),
 * 제비용합만 쓰면 수수료·세금은 0 (두 칸은 잠김). 빈 칸은 null.
 */
export interface CostInput {
  total: number | null;
  fee: number | null;
  tax: number | null;
}

export const NO_COST: CostInput = { total: null, fee: null, tax: null };
/** 수수료·세금으로 나눠 쓰는 중인지 (= 제비용합 칸을 잠글지) */
export const costBreakdown = (c: CostInput): boolean => c.fee !== null || c.tax !== null;
/** 수수료·세금 칸을 잠글지 (제비용합만 쓰는 중) */
export const costPartsLocked = (c: CostInput): boolean => !costBreakdown(c) && c.total !== null;
/** 제비용합 */
export const effectiveCost = (c: CostInput): number => (costBreakdown(c) ? (c.fee ?? 0) + (c.tax ?? 0) : c.total ?? 0);

/** 0 포함 한 칸이라도 썼는지 (= 제비용 확정, v2.21) */
export const costEntered = (c: CostInput): boolean => c.total !== null || c.fee !== null || c.tax !== null;

/**
 * 수정할 기록 → 제비용 입력: 수수료나 세금이 있으면 나눠서 (다른 한 칸은 0), 아니면 제비용합으로.
 * 제비용합이 0이어도 확정한 기록이면 0으로 보여준다.
 */
export function costInputOf(r: Pick<Record, 'fee' | 'tax' | 'cost' | 'costConfirmed'> | null): CostInput {
  if (!r) return NO_COST;
  if (r.fee !== 0 || r.tax !== 0) return { total: null, fee: r.fee, tax: r.tax };
  if (r.costConfirmed) return { total: r.cost ?? 0, fee: null, tax: null };
  return { total: r.cost !== null && r.cost !== 0 ? r.cost : null, fee: null, tax: null };
}

/** 체결금액·정산금액을 포함한 매수·매도 입력 (core TradeInput 과 같음, v2.21). */
export interface TradeInput {
  sell: boolean;
  quantity: number | null;
  price: number | null;
  tradeAmount: number | null;
  settleAmount: number | null;
  cost: CostInput;
}

export const tradeOf = (input: RecordInput): TradeInput => ({
  sell: input.type === 'SELL', quantity: input.quantity, price: input.price, tradeAmount: input.tradeAmount, settleAmount: input.settleAmount, cost: input.cost,
});
/** 단가 칸을 잠글지 (체결금액으로 계산) */
export const tradePriceLocked = (t: TradeInput): boolean => t.tradeAmount !== null;
/** 저장할 단가 (체결금액이 있으면 체결금액 ÷ 수량, 수량이 없으면 null) */
export function tradePrice(t: TradeInput): number | null {
  if (t.tradeAmount === null) return t.price;
  return t.quantity !== null && t.quantity > 0 ? t.tradeAmount / t.quantity : null;
}
/** 정산금액으로 구한 제비용합 (체결금액·정산금액이 모두 있을 때만) */
export function settledCost(t: TradeInput): number | null {
  if (t.tradeAmount === null || t.settleAmount === null) return null;
  const diff = t.sell ? t.tradeAmount - t.settleAmount : t.settleAmount - t.tradeAmount;
  return Math.round(diff * 1e6) / 1e6;
}
/** 제비용합 칸을 잠글지 (정산금액 또는 수수료·세금으로 계산) */
export const tradeCostTotalLocked = (t: TradeInput): boolean => settledCost(t) !== null || costBreakdown(t.cost);
/** 수수료·세금 칸을 잠글지 (제비용합만 직접 쓰는 중) */
export const tradeCostPartsLocked = (t: TradeInput): boolean => settledCost(t) === null && costPartsLocked(t.cost);
/** 계산에 쓰는 제비용합 */
export const tradeCost = (t: TradeInput): number => settledCost(t) ?? effectiveCost(t.cost);

/** 수량·단가·체결금액·정산금액 문제 (종목·매도 수량 검사는 따로). */
export function tradeProblem(t: TradeInput): string | null {
  const price = tradePrice(t);
  const settled = settledCost(t);
  if (t.quantity === null || t.quantity <= 0) return '수량을 입력하세요.';
  if (t.tradeAmount !== null && t.tradeAmount <= 0) return '체결금액은 0보다 커야 합니다.';
  if (price === null || price < 0) return '단가를 입력하세요.';
  if (t.settleAmount !== null && t.settleAmount < 0) return '정산금액은 0보다 작을 수 없습니다.';
  if (t.settleAmount !== null && t.tradeAmount === null) return '정산금액으로 제비용을 계산하려면 체결금액도 입력하세요.';
  if (settled !== null && settled < 0) return t.sell ? '매도 정산금액이 체결금액보다 큽니다.' : '매수 정산금액이 체결금액보다 작습니다.';
  if (settled !== null && costBreakdown(t.cost) && Math.abs(effectiveCost(t.cost) - settled) > 0.005) return '수수료 + 세금이 정산금액으로 계산한 제비용합과 다릅니다.';
  return null;
}

/** 매수·매도 입력을 기록 필드로: 수량·단가·제비용(수수료·세금·제비용합·확정)·체결금액·정산금액. */
export function tradeFields(t: TradeInput): Pick<Record, 'quantity' | 'price' | 'fee' | 'tax' | 'cost' | 'tradeAmount' | 'settleAmount' | 'costConfirmed'> {
  const c = t.cost;
  const settled = settledCost(t);
  const breakdown = costBreakdown(c);
  const costs =
    settled !== null
      ? { fee: breakdown ? c.fee ?? 0 : 0, tax: breakdown ? c.tax ?? 0 : 0, cost: settled, costConfirmed: true }
      : breakdown
        ? { fee: c.fee ?? 0, tax: c.tax ?? 0, cost: effectiveCost(c), costConfirmed: true }
        : { fee: 0, tax: 0, cost: c.total ?? 0, costConfirmed: c.total !== null };
  return {
    quantity: t.quantity ?? 0,
    price: tradePrice(t) ?? 0,
    ...costs,
    ...(t.tradeAmount !== null ? { tradeAmount: t.tradeAmount } : {}),
    ...(t.settleAmount !== null ? { settleAmount: t.settleAmount } : {}),
  } as Pick<Record, 'quantity' | 'price' | 'fee' | 'tax' | 'cost' | 'tradeAmount' | 'settleAmount' | 'costConfirmed'>;
}

/** 문제가 있으면 안내 문구, 없으면 null. */
export function recordProblem(
  input: RecordInput,
  holdings: readonly Holding[],
  allRecords: readonly Record[],
  editingId: string | null,
  noHolding: string | null = null,
): string | null {
  const { type, amount, krw, rate, quantity } = input;
  const missing = () => noHolding ?? (holdings.length === 0 ? '먼저 계좌 화면에서 종목을 추가하세요.' : '종목을 고르세요.');
  const holding = holdings.find((h) => h.id === input.holdingId);
  switch (type) {
    case 'DEPOSIT':
    case 'WITHDRAW':
    case 'TRANSFER':
      if (type === 'TRANSFER' && input.toAccountId === null) return '받는 계좌를 고르세요.';
      if (amount === null || amount <= 0) return '금액을 입력하세요.';
      if (input.currency === 'USD' && (rate === null || rate <= 0)) return '원화 환산에 쓸 환율을 입력하세요.';
      return null;
    case 'EXCHANGE':
      if (krw === null || krw <= 0) return '원화 금액을 입력하세요.';
      if (amount === null || amount <= 0) return '달러 금액을 입력하세요.';
      return null;
    case 'BUY':
    case 'SELL': {
      if (!holding) return missing();
      const tp = tradeProblem(tradeOf(input));
      if (tp !== null || quantity === null) return tp ?? '수량을 입력하세요.';
      if (type === 'SELL') {
        // 계산 순서상 이 매도 시점의 보유 수량 (새 기록은 그날 맨 뒤, 수정이면 원래 자리)
        const original = editingId === null ? null : allRecords.find((r) => r.id === editingId) ?? null;
        const target = { ...(original ?? EMPTY_TARGET), date: input.date, holdingId: holding.id, type: 'SELL' as const, quantity };
        const held = quantityBefore(holding.id, allRecords, target);
        if (quantity > held + 1e-9) return `매도 수량이 이 매도 시점의 보유 수량(${decimal(held)})보다 많습니다.`;
      }
      return null;
    }
    case 'DIVIDEND':
      if (!holding) return missing();
      if (amount === null || amount <= 0) return '배당금을 입력하세요.';
      return null;
    case 'CASH_ADJUST':
      return amount === null || amount === 0 ? '조정 금액을 입력하세요.' : null;
    case 'CASH_BALANCE':
      return amount === null ? '예수금을 입력하세요.' : null;
  }
}

/** 입력으로 기록을 만든다. [base] 는 수정 중인 기록 (새 기록이면 null). */
export function buildRecord(input: RecordInput, accountId: string, base: Record | null): Record {
  const common: Record = {
    id: base?.id ?? '',
    accountId,
    type: input.type,
    date: input.date,
    currency: 'KRW',
    amount: 0,
    krwAmount: 0,
    toAccountId: null,
    holdingId: null,
    quantity: 0,
    price: 0,
    fee: 0,
    tax: 0,
    cost: null,
    initial: base?.initial ?? false,
    externalId: base?.externalId ?? null,
    memo: input.memo.trim(),
    createdAt: base?.createdAt ?? 0,
  };
  const amount = input.amount ?? 0;
  switch (input.type) {
    case 'DEPOSIT':
    case 'WITHDRAW':
    case 'TRANSFER':
      return {
        ...common,
        currency: input.currency,
        amount,
        krwAmount: input.currency === 'KRW' ? amount : amount * (input.rate ?? 0),
        toAccountId: input.type === 'TRANSFER' ? input.toAccountId : null,
      };
    case 'EXCHANGE':
      return { ...common, currency: input.currency, amount, krwAmount: input.krw ?? 0 };
    case 'BUY':
    case 'SELL':
      // 수수료·세금·제비용합·체결금액·정산금액을 모두 저장한다
      return { ...common, holdingId: input.holdingId, ...tradeFields(tradeOf(input)) };
    case 'DIVIDEND':
      return { ...common, holdingId: input.holdingId, amount };
    case 'CASH_ADJUST':
    case 'CASH_BALANCE':
      return { ...common, currency: input.currency, amount };
  }
}

/** 수정할 기록 → 입력값 (환율은 기존 기록에서 거꾸로 구한다). */
export function inputFromRecord(r: Record, fallbackRate: number | null): RecordInput {
  const rate = r.amount > 0 && (r.currency === 'USD' || r.type === 'EXCHANGE') ? r.krwAmount / r.amount : fallbackRate;
  return {
    type: r.type,
    date: r.date,
    currency: r.currency,
    amount: r.amount === 0 ? null : r.amount,
    krw: r.krwAmount === 0 ? null : r.krwAmount,
    rate,
    toAccountId: r.toAccountId,
    holdingId: r.holdingId,
    quantity: r.quantity === 0 ? null : r.quantity,
    price: r.price === 0 && r.type !== 'BUY' && r.type !== 'SELL' ? null : r.price,
    tradeAmount: r.tradeAmount ?? null,
    settleAmount: r.settleAmount ?? null,
    cost: costInputOf(r),
    memo: r.memo,
  };
}
