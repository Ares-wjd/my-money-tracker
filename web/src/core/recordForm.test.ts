import { describe, expect, it } from 'vitest';
import { NO_COST, buildRecord, costInputOf, costPartsLocked, costBreakdown, effectiveCost, inputFromRecord, recordProblem, settledCost, tradeCost, tradeCostPartsLocked, tradeCostTotalLocked, tradePrice, tradePriceLocked, tradeProblem, type CostInput, type RecordInput, type TradeInput } from './recordForm';
import { needsSettlement } from '../model';
import { holding, record } from './testData';

const h = holding({ id: 'h', accountId: 'a', name: '삼성전자' });
const base: RecordInput = {
  type: 'DEPOSIT', date: '2026-10-10', currency: 'KRW', amount: 1000, krw: null, rate: null,
  toAccountId: null, holdingId: null, quantity: null, price: null, tradeAmount: null, settleAmount: null, cost: NO_COST, memo: ' 메모 ',
};

describe('기록 입력 검사 (폰과 같은 규칙)', () => {
  it('입출금·이체', () => {
    expect(recordProblem(base, [], [], null)).toBeNull();
    expect(recordProblem({ ...base, amount: 0 }, [], [], null)).toBe('금액을 입력하세요.');
    expect(recordProblem({ ...base, currency: 'USD' }, [], [], null)).toBe('원화 환산에 쓸 환율을 입력하세요.');
    expect(recordProblem({ ...base, type: 'TRANSFER' }, [], [], null)).toBe('받는 계좌를 고르세요.');
  });

  it('매도는 계산 순서상 그 시점 보유 수량까지만 (수정 중인 기록은 빼고)', () => {
    const buy = record({ id: 'b', accountId: 'a', type: 'BUY', date: '2026-10-01', holdingId: 'h', quantity: 10, price: 1 });
    const sell = record({ id: 's', accountId: 'a', type: 'SELL', date: '2026-10-05', holdingId: 'h', quantity: 4, price: 1 });
    const input: RecordInput = { ...base, type: 'SELL', holdingId: 'h', quantity: 7, price: 1 };
    expect(recordProblem(input, [h], [buy, sell], null)).toBe('매도 수량이 이 매도 시점의 보유 수량(6)보다 많습니다.');
    expect(recordProblem(input, [h], [buy, sell], 's')).toBeNull();
    expect(recordProblem({ ...input, holdingId: null }, [], [], null)).toBe('먼저 계좌 화면에서 종목을 추가하세요.');
  });

  it('달러 입금은 원화 환산 투자금을 함께 저장', () => {
    const r = buildRecord({ ...base, currency: 'USD', amount: 10, rate: 1400 }, 'a', null);
    expect(r.krwAmount).toBe(14000);
    expect(r.memo).toBe('메모');
    expect(r.holdingId).toBeNull();
  });

  it('제비용: 수수료·세금을 쓰면 합계, 제비용합만 쓰면 수수료·세금 0 (모두 저장)', () => {
    const buy: RecordInput = { ...base, type: 'BUY', holdingId: 'h', quantity: 1, price: 100 };
    const parts = { total: 999, fee: 100, tax: null };
    expect(costBreakdown(parts)).toBe(true);
    expect(effectiveCost(parts)).toBe(100);
    const r1 = buildRecord({ ...buy, cost: parts }, 'a', null);
    expect([r1.fee, r1.tax, r1.cost]).toEqual([100, 0, 100]);
    const total = { total: 1500, fee: null, tax: null };
    expect(costPartsLocked(total)).toBe(true);
    const r2 = buildRecord({ ...buy, cost: total }, 'a', null);
    expect([r2.fee, r2.tax, r2.cost]).toEqual([0, 0, 1500]);
    expect(costInputOf(r1)).toEqual({ total: null, fee: 100, tax: 0 });
    expect(costInputOf(r2)).toEqual({ total: 1500, fee: null, tax: null });
    expect(costInputOf(record({ id: 'x', accountId: 'a', type: 'BUY', date: '2026-10-01' }))).toEqual(NO_COST);
    expect(inputFromRecord(r2, null).cost.total).toBe(1500);
    expect(costPartsLocked(NO_COST)).toBe(false);
    // 제비용 확정 (v2.21): 한 칸이라도 쓰면 확정, 0을 쓰면 0으로 확정되고 다시 열면 0
    expect(r1.costConfirmed).toBe(true);
    expect(r2.costConfirmed).toBe(true);
    const zero = buildRecord({ ...buy, cost: { total: 0, fee: null, tax: null } }, 'a', null);
    expect(zero.costConfirmed).toBe(true);
    expect(needsSettlement(zero)).toBe(false);
    expect(costInputOf(zero)).toEqual({ total: 0, fee: null, tax: null });
    const zeroParts = buildRecord({ ...buy, cost: { total: null, fee: 0, tax: null } }, 'a', null);
    expect([zeroParts.costConfirmed, zeroParts.tax]).toEqual([true, 0]);
    const blank = buildRecord(buy, 'a', null);
    expect(blank.costConfirmed).toBe(false);
    expect(needsSettlement(blank)).toBe(true);
    // 예전 기록 (확정 표시 없이 제비용합 0) 은 정산 전
    expect(needsSettlement(record({ id: 'o', accountId: 'a', type: 'BUY', date: '2026-10-01', cost: 0 }))).toBe(true);
  });

  // core TradeInputTest 와 같은 경우
  const none: CostInput = { total: null, fee: null, tax: null };
  const t = (sell: boolean, quantity: number | null, price: number | null, tradeAmount: number | null, settleAmount: number | null, cost = none): TradeInput =>
    ({ sell, quantity, price, tradeAmount, settleAmount, cost });

  it('체결금액·정산금액: 수량·체결금액·정산금액으로 단가와 제비용합이 정해진다 (v2.21)', () => {
    const x = t(false, 37, null, 1_234_567, 1_234_752);
    expect(tradeProblem(x)).toBeNull();
    expect(tradePriceLocked(x)).toBe(true);
    expect(tradeCostTotalLocked(x)).toBe(true);
    expect(tradeCostPartsLocked(x)).toBe(false);
    expect(tradePrice(x)).toBeCloseTo(1_234_567 / 37, 9);
    expect(tradeCost(x)).toBeCloseTo(185, 9);
    const buy: RecordInput = { ...base, type: 'BUY', holdingId: 'h', quantity: 37, tradeAmount: 1_234_567, settleAmount: 1_234_752 };
    const r = buildRecord(buy, 'a', null);
    expect(r.quantity * r.price).toBeCloseTo(1_234_567, 6);
    expect([r.cost, r.fee, r.tradeAmount, r.settleAmount, r.costConfirmed]).toEqual([185, 0, 1_234_567, 1_234_752, true]);
    expect(needsSettlement(r)).toBe(false);
    expect(recordProblem(buy, [h], [], null)).toBeNull();
    const back = inputFromRecord(r, null);
    expect([back.tradeAmount, back.settleAmount]).toEqual([1_234_567, 1_234_752]);
  });

  it('체결금액·정산금액: 매도는 체결 − 정산, 수수료·세금은 합이 맞아야 한다', () => {
    const x = t(true, 4, null, 1000.5, 999.47, { total: null, fee: 1, tax: 0.03 });
    expect(tradeProblem(x)).toBeNull();
    expect(settledCost(x)).toBeCloseTo(1.03, 9);
    expect(tradeProblem({ ...x, cost: { total: null, fee: 1, tax: 0 } })).toBe('수수료 + 세금이 정산금액으로 계산한 제비용합과 다릅니다.');
  });

  it('체결금액·정산금액: 문제 문구', () => {
    expect(tradeProblem(t(false, 10, 100, null, 1010))).toBe('정산금액으로 제비용을 계산하려면 체결금액도 입력하세요.');
    expect(tradeProblem(t(false, 10, null, 1000, 990))).toBe('매수 정산금액이 체결금액보다 작습니다.');
    expect(tradeProblem(t(true, 10, null, 1000, 1010))).toBe('매도 정산금액이 체결금액보다 큽니다.');
    expect(tradeProblem(t(false, 10, null, null, null))).toBe('단가를 입력하세요.');
    expect(tradeProblem(t(false, null, null, 1000, null))).toBe('수량을 입력하세요.');
    expect(tradeProblem(t(false, 10, null, 0, null))).toBe('체결금액은 0보다 커야 합니다.');
  });

  it('정산 전 기록: 한투 기록·초기 보유분·배당은 아니고, 체결금액만 있으면 아직 정산 전', () => {
    const buy: RecordInput = { ...base, type: 'BUY', holdingId: 'h', quantity: 10, price: 33_367 };
    const r = buildRecord(buy, 'a', null);
    expect(r.price).toBe(33_367);
    expect(r.tradeAmount).toBeUndefined();
    expect(needsSettlement(r)).toBe(true);
    expect(needsSettlement({ ...r, externalId: 'KIS:1' })).toBe(false);
    expect(needsSettlement({ ...r, initial: true })).toBe(false);
    expect(needsSettlement({ ...r, type: 'DIVIDEND' })).toBe(false);
    expect(needsSettlement(buildRecord({ ...buy, price: null, tradeAmount: 333_670 }, 'a', null))).toBe(true);
    expect(needsSettlement(buildRecord({ ...buy, price: null, tradeAmount: 333_670, settleAmount: 333_670 }, 'a', null))).toBe(false);
  });

  it('수정하면 id·처음 만든 시각·한투 표시는 그대로', () => {
    const old = record({ id: 'r1', accountId: 'a', type: 'DIVIDEND', date: '2026-10-01', holdingId: 'h', amount: 5, createdAt: 99, externalId: null, initial: false });
    const r = buildRecord({ ...base, type: 'DIVIDEND', holdingId: 'h', amount: 7 }, 'a', old);
    expect(r.id).toBe('r1');
    expect(r.createdAt).toBe(99);
    expect(r.amount).toBe(7);
  });
});
