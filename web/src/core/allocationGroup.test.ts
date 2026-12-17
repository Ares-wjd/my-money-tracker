// core AllocationGroupTest 와 같은 케이스: 비중 자산군 (v2.23).
import { describe, expect, it } from 'vitest';
import { allocationView, buyOnly, groupBuyBy, rebalance, targetSum, type AllocationGroup, type AllocationTarget, type TradeSuggestion } from './allocation';
import { summarize } from './portfolio';
import { account, holding, record } from './testData';

const day = '2026-12-01';
const acc = account({ id: 'a', name: 'ISA' });
const stock = holding({ id: 's', accountId: 'a', name: '주식', code: 'STK', manualPrice: 100 });
const krx = holding({ id: 'g1', accountId: 'a', name: 'KRX 금현물', code: 'GOLD', manualPrice: 1000 });
const etf = holding({ id: 'g2', accountId: 'a', name: '금현물 ETF', code: 'GETF', manualPrice: 200 });
const records = [
  record({ id: '1', accountId: 'a', type: 'BUY', date: day, holdingId: 's', quantity: 80, price: 100 }),
  record({ id: '2', accountId: 'a', type: 'BUY', date: day, holdingId: 'g1', quantity: 1, price: 1000 }),
  record({ id: '3', accountId: 'a', type: 'BUY', date: day, holdingId: 'g2', quantity: 2, price: 200 }),
  record({ id: '4', accountId: 'a', type: 'CASH_BALANCE', date: day, amount: 0 }),
];
const accounts = summarize([acc], [stock, krx, etf], records, null).accounts;
const gold: AllocationGroup = {
  id: 'g', name: '금', members: ['KR:GOLD', 'KR:GETF'], ratios: {}, buyMode: 'PRIORITY', buyOrder: ['KR:GOLD', 'KR:GETF'], sellMode: 'PRIORITY', sellOrder: [],
};
const target = (goldPercent: number, group: AllocationGroup = gold): AllocationTarget => ({
  id: '', name: 'ISA', accountIds: ['a'], targets: { 'KR:STK': 100 - goldPercent, 'group:g': goldPercent },
  includeCash: false, threshold: 5, relative: 25, upper: null, createdAt: 0, excluded: [], names: {}, units: {}, prices: {}, noBuy: [], groups: [group],
});
const amounts = (trades: TradeSuggestion[]) => Object.fromEntries(trades.map((t) => [t.row.key, t.amountKrw]));

describe('비중 자산군 (AllocationGroupTest)', () => {
  it('자산군은 묶인 종목을 가진 한 줄', () => {
    const view = allocationView(target(20), accounts, null);
    expect(view.totalKrw).toBe(9400);
    expect(view.rows.map((r) => r.key)).toEqual(['KR:STK', 'group:g']);
    const g = view.rows[1];
    expect([g.name, g.valueKrw, g.targetWeight]).toEqual(['금', 1400, 0.2]);
    expect(g.members!.map((m) => m.key)).toEqual(['KR:GOLD', 'KR:GETF']);
    expect(targetSum(target(20))).toBe(100);
  });

  it('우선순위 매수: 1순위로 최대한, 남은 돈은 다음 순위', () => {
    const plan = buyOnly(allocationView(target(20), accounts, null), 3400);
    expect(amounts(plan.trades)).toEqual({ 'KR:STK': 2200, 'KR:GOLD': 1000, 'KR:GETF': 200 });
    expect(plan.trades.find((t) => t.row.key === 'KR:GOLD')!.groupName).toBe('금');
    expect(plan.trades.find((t) => t.row.key === 'KR:STK')!.groupName).toBeNull();
    expect(plan.leftoverKrw).toBeCloseTo(0, 9);
    const small = buyOnly(allocationView(target(20), accounts, null), 1200);
    expect(amounts(small.trades)).toEqual({ 'KR:STK': 400, 'KR:GETF': 800 });
  });

  it('비율 매수: 자산군 안 비율에 맞게 부족한 종목부터', () => {
    const ratio: AllocationGroup = { ...gold, ratios: { 'KR:GOLD': 50, 'KR:GETF': 50 }, buyMode: 'RATIO' };
    const plan = buyOnly(allocationView(target(20, ratio), accounts, null), 3400);
    expect(amounts(plan.trades)).toEqual({ 'KR:STK': 2400, 'KR:GETF': 1000 });
    expect(groupBuyBy({ ...gold, ratios: { 'KR:GOLD': 50 }, buyMode: 'RATIO' })).toBe('PRIORITY');
  });

  it('사고팔기: 매도는 우선순위·비율, 매수는 매수 방식', () => {
    const p = rebalance(allocationView(target(10, { ...gold, sellOrder: ['KR:GETF', 'KR:GOLD'] }), accounts, null));
    expect(amounts(p.trades)).toEqual({ 'KR:STK': 400, 'KR:GETF': -400 });
    const r = rebalance(allocationView(target(10, { ...gold, ratios: { 'KR:GOLD': 50, 'KR:GETF': 50 }, sellMode: 'RATIO' }), accounts, null));
    expect(amounts(r.trades)).toEqual({ 'KR:STK': 400, 'KR:GETF': -200 });
    const buy = rebalance(allocationView(target(30), accounts, null));
    expect(amounts(buy.trades)).toEqual({ 'KR:STK': -1400, 'KR:GOLD': 1000, 'KR:GETF': 400 });
  });
});
