import { Link } from 'react-router-dom';
import { formatShortDate } from '../core/dates';
import { decimal, rate, signedWon, won } from '../core/format';
import { useAppData } from '../data/DataContext';
import { AssetChart } from '../components/AssetChart';
import { MarketTiles } from '../components/TodayChange';
import { HomeDividendCard } from '../components/Dividend';
import { Badge, Card, ListLink, Warning, profitClass } from '../components/ui';
import { ACCOUNT_KIND_SHORT } from '../model';
import { accountDescription } from './text';
import { useNow, useTodayChange } from './todayData';
import { periodLine, usePeriodSeries } from './periodData';

export function HomePage() {
  const data = useAppData();
  const { summary } = data;
  const nowMs = useNow();
  const change = useTodayChange(data, nowMs);
  const period = periodLine(usePeriodSeries(data));

  if (data.accounts.length === 0) {
    return (
      <Card title="첫 투자 계좌를 등록해 보세요">
        <p className="muted">계좌를 만들고 입금·매수 기록을 남기면 투자금과 수익률이 자동으로 계산됩니다.</p>
        <Link to="/accounts">계좌 화면으로 →</Link>
      </Card>
    );
  }

  return (
    <div className="stack">
      {/* 스톤 테마 (v2.18, 시안 PC 홈): 위 줄에 총 평가금 요약 카드 + 국내·미국·환율 작은 카드 */}
      <div className="home-top">
      <section className="card hero">
        <span className="hero-label">총 평가금</span>
        <span className="hero-value">{won(summary.valueKrw)}</span>
        <span className="hero-line">
          <strong className={profitClass(summary.profitKrw)}>
            {signedWon(summary.profitKrw)}
            {summary.returnRate !== null && ` ${rate(summary.returnRate)}`}
          </strong>
          <span className="muted small">투자금 {won(summary.investedKrw)}</span>
        </span>
        <span className="muted small">배당 미포함 {rate(summary.returnRateExDividends)} · 누적 배당 {won(summary.dividendsKrw)}</span>
        {change !== null && (
          <Link to="/today" className="hero-today">
            <span className="muted">오늘</span>
            <strong className={change.markets.some((m) => m.live) ? profitClass(change.totalKrw) : 'muted'}>
              {signedWon(change.totalKrw)}
              {change.rate !== null && ` ${rate(change.rate)}`}
            </strong>
          </Link>
        )}
        {period && <Link to="/period" className="hero-period">{period} ›</Link>}
        <span className="hero-foot">
          {[
            data.usdKrw !== null &&
              `환율 ${decimal(data.usdKrw, 2)}원` + (data.usdKrwDate ? ` (${[formatShortDate(data.usdKrwDate), data.usdKrwSource].filter(Boolean).join(' · ')})` : ' (직접 입력)'),
            data.quoteDate && `시세 ${formatShortDate(data.quoteDate)} 기준 (폰 앱이 저장한 값)`,
          ]
            .filter(Boolean)
            .join(' · ')}
        </span>
      </section>
      {change !== null && <MarketTiles change={change} />}
      </div>

      {data.checkAlerts > 0 && (
        <Link to="/check" className="card check-alert">⚠ 데이터 점검 {data.checkAlerts}건 ›</Link>
      )}

      {(summary.missingFx || summary.missingPrice) && (
        <Card>
          {summary.missingFx && <Warning>달러 자산이 있지만 환율이 없어 원화 합계에서 빠져 있습니다.</Warning>}
          {summary.missingPrice && <Warning>현재가가 없는 종목이 있어 평가금에서 빠져 있습니다.</Warning>}
        </Card>
      )}

      <AssetChart data={data} />

      <Card title="계좌">
        {summary.accounts.map((a) => (
          <ListLink
            key={a.account.id}
            to={`/accounts/${a.account.id}`}
            leading={<Badge>{ACCOUNT_KIND_SHORT[a.account.kind]}</Badge>}
            title={a.account.name}
            subtitle={accountDescription(a.account, data.linked.has(a.account.id)) || undefined}
            value={won(a.valueKrw)}
            subValue={a.returnRate === null ? undefined : rate(a.returnRate)}
            subValueClass={profitClass(a.returnRate)}
          />
        ))}
      </Card>

      {/* 배당 (v2.13, 맨 아래 v2.14) */}
      <HomeDividendCard data={data} />
    </div>
  );
}
