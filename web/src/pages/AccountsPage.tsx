import { useState } from 'react';
import { Link } from 'react-router-dom';
import { rate, signedWon, won } from '../core/format';
import { AccountForm } from '../forms/AccountForm';
import { useAppData } from '../data/DataContext';
import { Badge, Card, profitClass } from '../components/ui';
import { ACCOUNT_KIND_SHORT } from '../model';
import { accountDescription } from './text';

export function AccountsPage() {
  const data = useAppData();
  const [adding, setAdding] = useState(false);
  return (
    <div className="stack">
      <div className="page-head">
        <h1 className="page-title">계좌</h1>
        <button className="primary small-button" onClick={() => setAdding(true)}>+ 계좌 추가</button>
      </div>
      {adding && <AccountForm existing={null} onClose={() => setAdding(false)} />}
      {data.summary.accounts.length === 0 ? (
        <Card><p className="muted">계좌가 없습니다. 계좌 추가를 눌러 시작하세요.</p></Card>
      ) : (
        <>
          {/* 스톤 테마 (v2.18): 전체 요약 카드 + 계좌마다 카드 (투자금·수익금·수익률 3칸) */}
          <Card className="hero">
            <span className="muted">전체 평가금 · {data.summary.accounts.length}개 계좌</span>
            <span className="hero-value">{won(data.summary.valueKrw)}</span>
            <Trio invested={data.summary.investedKrw} profit={data.summary.profitKrw} rate={data.summary.returnRate} />
          </Card>
          <div className="account-cards">
            {data.summary.accounts.map((a) => (
              <Link key={a.account.id} to={`/accounts/${a.account.id}`} className="card account-card">
                <span className="account-card-head">
                  <Badge>{ACCOUNT_KIND_SHORT[a.account.kind]}</Badge>
                  <span className="account-card-name">{a.account.name}</span>
                  {data.linked.has(a.account.id) && <span className="linked-tag">한투 연결</span>}
                  <span className="muted" aria-hidden="true">›</span>
                </span>
                <span className="big">{won(a.valueKrw)}</span>
                <Trio invested={a.investedKrw} profit={a.profitKrw} rate={a.returnRate} />
                <span className="muted small">
                  {[accountDescription(a.account, data.linked.has(a.account.id)), `보유 ${a.holdings.filter((h) => h.position.quantity > 0).length}종목`].filter(Boolean).join(' · ')}
                </span>
              </Link>
            ))}
          </div>
        </>
      )}
    </div>
  );
}

/** 투자금 · 수익금 · 수익률 3칸 (v2.18). */
function Trio({ invested, profit, rate: r }: { invested: number; profit: number; rate: number | null }) {
  return (
    <div className="trio">
      <span><span className="stat-label">투자금</span><span className="stat-value">{won(invested)}</span></span>
      <span><span className="stat-label">수익금</span><span className={`stat-value ${profitClass(profit)}`}>{signedWon(profit)}</span></span>
      <span><span className="stat-label">수익률</span><span className={`stat-value ${profitClass(r)}`}>{r === null ? '-' : rate(r)}</span></span>
    </div>
  );
}
