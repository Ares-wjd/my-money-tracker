// 모델 → Firestore 문서. 폰(PortfolioRepository·SavingsRepository)이 저장하는 필드와 똑같이 맞춘다
// (Firestore 보안 규칙이 필드 이름·형식을 검사한다).
import type { Holding, InvestmentAccount, Record, SavingsAccount, SavingsGoal, SavingsGoalGroup } from '../model';
import type { AllocationTarget } from '../core/allocation';
import { savingsBalance } from '../model';
import type { StoredChart } from '../core/chartStore';

const createdAt = (value: number) => (value > 0 ? value : Date.now());

export function accountDoc(a: InvestmentAccount) {
  return { name: a.name, kind: a.kind, number: a.number, memo: a.memo, createdAt: createdAt(a.createdAt) };
}

export function holdingDoc(h: Holding) {
  return {
    accountId: h.accountId,
    name: h.name,
    code: h.code,
    market: h.market,
    assetType: h.assetType,
    manualPrice: h.manualPrice,
    manualPriceDate: h.manualPriceDate,
    createdAt: createdAt(h.createdAt),
    // 숨김 (v2.17): 보이면 필드를 두지 않는다
    ...(h.hidden ? { hidden: true } : {}),
  };
}

export function recordDoc(r: Record) {
  return {
    accountId: r.accountId,
    type: r.type,
    date: r.date,
    currency: r.currency,
    amount: r.amount,
    krwAmount: r.krwAmount,
    toAccountId: r.toAccountId,
    holdingId: r.holdingId,
    quantity: r.quantity,
    price: r.price,
    fee: r.fee,
    tax: r.tax,
    cost: r.cost,
    initial: r.initial,
    externalId: r.externalId,
    memo: r.memo,
    createdAt: createdAt(r.createdAt),
    // 체결금액·정산금액 (v2.21): 쓴 기록만, 제비용 확정은 참일 때만 (폰과 같음)
    ...(r.tradeAmount != null ? { tradeAmount: r.tradeAmount } : {}),
    ...(r.settleAmount != null ? { settleAmount: r.settleAmount } : {}),
    ...(r.costConfirmed ? { costConfirmed: true } : {}),
  };
}

export function savingsAccountDoc(a: SavingsAccount) {
  return {
    name: a.name,
    subAccounts: a.subAccounts.map((s) => ({ name: s.name, number: s.number, balance: s.balance })),
    // 예전 버전·조회 편의를 위해 합계도 함께 저장한다 (폰과 같음).
    balance: savingsBalance(a),
    balanceDate: a.balanceDate,
    annualRate: a.annualRate,
    memo: a.memo,
    createdAt: createdAt(a.createdAt),
  };
}

export function savingsGoalDoc(g: SavingsGoal) {
  return {
    accountId: g.accountId,
    name: g.name,
    type: g.type,
    amount: g.amount,
    dueDate: g.dueDate,
    intervalMonths: Math.round(g.intervalMonths),
    createdAt: createdAt(g.createdAt),
    groupId: g.groupId,
    lastSpentDate: g.lastSpentDate,
    spentDates: g.spentDates,
    completedDate: g.completedDate,
    // 쉬는 목표 (v2.29): 쉴 때만 저장한다
    ...(g.paused ? { paused: true, ...(g.resumeDate !== null ? { resumeDate: g.resumeDate } : {}) } : {}),
  };
}

export function savingsGoalGroupDoc(g: SavingsGoalGroup) {
  return {
    accountId: g.accountId,
    name: g.name,
    dueDate: g.dueDate,
    combined: g.combined,
    createdAt: createdAt(g.createdAt),
  };
}

/** 예수금 기록 문서 ID: 같은 계좌·날짜·통화로 다시 입력하면 덮어쓴다 (폰과 같은 규칙). */
export function cashRecordId(accountId: string, date: string, currency: string): string {
  return `cash_${accountId}_${date.replace(/-/g, '')}_${currency}`.replace(/[^A-Za-z0-9_-]/g, '_');
}

/** 원화는 원 단위, 달러는 센트 단위로 반올림 (폰과 같음). */
export function roundCash(currency: 'KRW' | 'USD', value: number): number {
  return currency === 'KRW' ? Math.round(value) : Math.round(value * 100) / 100;
}

export function allocationTargetDoc(t: AllocationTarget) {
  return {
    name: t.name,
    accountIds: t.accountIds,
    targets: t.targets,
    includeCash: t.includeCash,
    threshold: t.threshold,
    relative: t.relative,
    upper: t.upper,
    createdAt: createdAt(t.createdAt),
    excluded: t.excluded,
    names: t.names,
    units: t.units,
    prices: t.prices,
    noBuy: t.noBuy,
    // 자산군 (v2.23): 있을 때만 (폰과 같은 형식)
    ...((t.groups ?? []).length > 0
      ? { groups: Object.fromEntries(t.groups!.map((g) => [g.id, { name: g.name, members: g.members, ratios: g.ratios, buyMode: g.buyMode, buyOrder: g.buyOrder, sellMode: g.sellMode, sellOrder: g.sellOrder }])) }
      : {}),
    // 계좌 간 이체 묶음·살 수 있는 계좌 (v2.24): 정했을 때만 (폰과 같은 형식)
    ...(Object.keys(t.pools ?? {}).length > 0 ? { pools: t.pools } : {}),
    ...(Object.keys(t.buyIn ?? {}).length > 0 ? { buyIn: t.buyIn } : {}),
  };
}

/** 그래프 일별 값 (폰 ChartRepository 와 같은 형식). */
export function storedChartDoc(c: StoredChart) {
  return {
    v: c.version,
    from: c.from,
    to: c.to,
    days: Object.fromEntries([...c.days].map(([d, x]) => [d, [x.valueKrw, x.investedKrw, x.dividendsKrw, x.missingPrice ? 1 : 0]])),
    recSig: Object.fromEntries(c.recSig),
    accSig: c.accSig,
    priceSig: Object.fromEntries(c.priceSig),
    anchor: c.anchor,
  };
}
