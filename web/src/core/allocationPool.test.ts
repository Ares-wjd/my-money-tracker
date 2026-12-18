// core AllocationPoolTest 와 같은 케이스: 비중 계좌 간 이체 묶음 (v2.24).
import { describe, expect, it } from 'vitest';
import { allocationView, buyOnly, isSplit, rebalance, type AllocationGroup, type AllocationTarget, type TradeSuggestion } from './allocation';
import { summarize } from './portfolio';
import { account, holding, record } from './testData';

const day = '2026-12-01';
const accs = [account({ id: 'a', name: 'ISA' }), account({ id: 'p', name: '연금' }), account({ id: 'k', name: '금현물' })];
const hs = [
  holding({ id: 's', accountId: 'a', name: '주식', code: 'STK', manualPrice: 100 }),
  holding({ id: 'e', accountId: 'a', name: '금현물 ETF', code: 'GETF', manualPrice: 200 }),
  holding({ id: 'b', accountId: 'p', name: '채권', code: 'BOND', manualPrice: 100 }),
  holding({ id: 'g', accountId: 'k', name: 'KRX 금현물', code: 'GOLD', manualPrice: 1000 }),
];
const records = [
  record({ id: '1', accountId: 'a', type: 'BUY', date: day, holdingId: 's', quantity: 40, price: 100 }),
  record({ id: '2', accountId: 'a', type: 'BUY', date: day, holdingId: 'e', quantity: 2, price: 200 }),
  record({ id: '3', accountId: 'p', type: 'BUY', date: day, holdingId: 'b', quantity: 30, price: 100 }),
  record({ id: '4', accountId: 'k', type: 'BUY', date: day, holdingId: 'g', quantity: 1, price: 1000 }),
  ...['a', 'p', 'k'].map((id) => record({ id: `c${id}`, accountId: id, type: 'CASH_BALANCE', date: day, amount: 0 })),
];
const accounts = summarize(accs, hs, records, null).accounts;
const gold: AllocationGroup = { id: 'g', name: '금', members: ['KR:GOLD', 'KR:GETF'], ratios: {}, buyMode: 'PRIORITY', buyOrder: ['KR:GOLD', 'KR:GETF'], sellMode: 'PRIORITY', sellOrder: [] };
const target = (stk: number, bnd: number, gld: number, pools: { [id: string]: number } = { a: 1, p: 2, k: 3 }, buyIn: { [k: string]: string[] } = {}): AllocationTarget => ({
  id: '', name: '전체', accountIds: ['a', 'p', 'k'], targets: { 'KR:STK': stk, 'KR:BOND': bnd, 'group:g': gld },
  includeCash: false, threshold: 5, relative: 25, upper: null, createdAt: 0, excluded: [], names: {}, units: {}, prices: {}, noBuy: [], groups: [gold], pools, buyIn,
});
const byPool = (trades: TradeSuggestion[]) => Object.fromEntries(trades.map((t) => [`${t.row.key}@${t.pool}`, t.amountKrw]));

describe('비중 계좌 간 이체 묶음 (AllocationPoolTest)', () => {
  it('묶음과 살 수 있는 계좌', () => {
    const view = allocationView(target(50, 30, 20), accounts, null);
    expect(isSplit(view)).toBe(true);
    expect(view.pools!.map((p) => p.label)).toEqual(['ISA', '연금', '금현물']);
    const g = view.rows.find((r) => r.group)!;
    expect(g.members!.find((m) => m.key === 'KR:GOLD')!.buyAccounts).toEqual(['k']);
    expect([...g.buyAccounts!].sort()).toEqual(['a', 'k']);
    expect(isSplit(allocationView(target(50, 30, 20, {}), accounts, null))).toBe(false);
    expect(isSplit(allocationView(target(50, 30, 20, { a: 1, p: 1, k: 1 }), accounts, null))).toBe(false);
  });

  it('매수: 묶음마다 그 묶음 돈으로', () => {
    const plan = buyOnly(allocationView(target(50, 30, 20), accounts, null), 0, false, new Map([[1, 1000], [2, 600], [3, 1000]]));
    expect(byPool(plan.trades)).toEqual({ 'KR:BOND@2': 600, 'KR:GOLD@3': 1000, 'KR:STK@1': 1000 });
    expect(plan.leftoverKrw).toBeCloseTo(0, 9);
    expect(plan.poolKrw).toBe(2600);
  });

  it('사고팔기: 묶음 안에서만', () => {
    const plan = rebalance(allocationView(target(50, 30, 20), accounts, null));
    expect(byPool(plan.trades)).toEqual({ 'KR:BOND@2': -400 });
    expect(plan.leftoverByPool!.get(2)).toBeCloseTo(400, 9);
    expect(Object.fromEntries(plan.unfilled!.map(([r, a]) => [r.key, a]))).toEqual({ 'KR:STK': 200, 'group:g': 280 });
    const inside = rebalance(allocationView(target(40, 30, 30), accounts, null));
    expect(byPool(inside.trades)).toEqual({ 'KR:STK@1': -600, 'KR:BOND@2': -400, 'KR:GETF@1': 600 });
    expect(inside.unfilled!.find(([r]) => r.key === 'group:g')![1]).toBeCloseTo(520, 9);
    const moved = rebalance(allocationView(target(50, 30, 20, undefined, { 'KR:STK': ['a', 'p'] }), accounts, null));
    expect(byPool(moved.trades)).toEqual({ 'KR:BOND@2': -400, 'KR:STK@2': 200 });
    expect(moved.leftoverByPool!.get(2)).toBeCloseTo(200, 9);
  });
});
