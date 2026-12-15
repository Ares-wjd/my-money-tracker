// core ChartCalculatorTest 와 같은 케이스.
import { describe, expect, it } from 'vitest';
import { fitInterval, pointDates, rangeStart, series, valueDots } from './chart';
import { rateShort } from './format';
import { plusDays } from './dates';
import { account, holding, record } from './testData';

const today = '2026-10-09';

describe('자산 추이 (ChartCalculatorTest)', () => {
  it('1달·1년 보기는 말일마다, 마지막은 오늘', () => {
    expect(pointDates('MONTH', today, '2026-07-15')).toEqual(['2026-07-31', '2026-08-31', '2026-09-30', today]);
    expect(pointDates('YEAR', today, '2024-03-01')).toEqual(['2024-12-31', '2025-12-31', today]);
  });

  it('일 단위 보기는 오늘부터 거꾸로', () => {
    expect(pointDates('DAY_5', today, plusDays(today, -12))).toEqual([plusDays(today, -10), plusDays(today, -5), today]);
    // 전체 기간: 첫 기록일부터
    const all = pointDates('DAY_1', today, '2020-01-01');
    expect(all[0]).toBe('2020-01-01');
    expect(all[all.length - 1]).toBe(today);
  });

  it('첫 기록이 미래면 오늘 하나', () => {
    expect(pointDates('MONTH', today, '2026-12-01')).toEqual([today]);
  });

  it('날짜마다 그날 종가로 계산', () => {
    const a = account({ id: 'a', name: '국내' });
    const h = holding({ id: 'h', accountId: 'a', name: '삼성전자', code: '005930', market: 'KR' });
    const records = [
      record({ id: '1', accountId: 'a', type: 'DEPOSIT', date: '2026-09-01', amount: 1000, krwAmount: 1000 }),
      record({ id: '2', accountId: 'a', type: 'BUY', date: '2026-09-02', holdingId: 'h', quantity: 10, price: 100, createdAt: 1 }),
    ];
    const snapshot = {
      prices: new Map([['KR_005930', { closes: new Map([['2026-09-29', 120], ['2026-10-08', 150]]), latest: null, prevClose: null }]]),
      usdKrw: new Map<string, number>(),
    };
    const points = series(['2026-09-30', today], today, [a], [h], records, snapshot, null);
    expect(points[0].valueKrw).toBeCloseTo(1200, 9);
    expect(points[1].valueKrw).toBeCloseTo(1500, 9);
    expect(points[1].investedKrw).toBeCloseTo(1000, 9);
  });
});

describe('자산 추이 기간 (ChartRangeTest)', () => {
  it('시작일·보기 단위', () => {
    const today = '2026-11-20';
    // 평가금 점 (v2.22): 올해 + 1달, 전체 + 1년일 때만
    expect([valueDots('THIS_YEAR', 'MONTH'), valueDots('ALL', 'YEAR'), valueDots('ALL', 'MONTH'), valueDots('YEAR_1', 'MONTH'), valueDots('THIS_YEAR', 'DAY_1')])
      .toEqual([true, true, false, false, false]);
    expect(rangeStart('ALL', today)).toBeNull();
    expect(rangeStart('YEARS_5', today)).toBe('2021-11-20');
    expect(rangeStart('YEAR_1', today)).toBe('2025-11-20');
    expect(rangeStart('THIS_YEAR', today)).toBe('2026-01-01');
    expect(rangeStart('THIS_MONTH', today)).toBe('2026-11-01');
    expect(fitInterval('THIS_MONTH', 'MONTH')).toBe('DAY_5');
    expect(fitInterval('THIS_MONTH', 'DAY_1')).toBe('DAY_1');
    expect(fitInterval('THIS_YEAR', 'YEAR')).toBe('MONTH');
    expect(fitInterval('YEARS_5', 'DAY_1')).toBe('DAY_5');
    expect(fitInterval('ALL', 'YEAR')).toBe('YEAR');
  });

  it('짧은 비율 (shortRate)', () => {
    expect(rateShort(3.22)).toBe('▲322%');
    expect(rateShort(0.2144)).toBe('▲21.4%');
    expect(rateShort(-1)).toBe('▼100%');
    expect(rateShort(0.0001)).toBe('0%');
    expect(rateShort(null)).toBe('-');
  });
});
