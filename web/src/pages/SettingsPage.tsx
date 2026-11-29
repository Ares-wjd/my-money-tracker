import { useState } from 'react';
import { Link } from 'react-router-dom';
import { FormActions, NumberField } from '../components/form';
import { Card, Row } from '../components/ui';
import { formatDate } from '../core/dates';
import { decimal, parseDecimal } from '../core/format';
import { useAppData, useData } from '../data/DataContext';
import { saveManualUsdKrw } from '../data/writes';
import { ThemeSwitch } from '../theme';

export function SettingsPage() {
  const { uid, chartComputing, recomputeCharts } = useData();
  const data = useAppData();
  const [rateText, setRateText] = useState(data.settings.manualUsdKrw === null ? '' : String(data.settings.manualUsdKrw));
  const [saved, setSaved] = useState(false);
  const rate = parseDecimal(rateText);
  const problem = rateText.trim() !== '' && (rate === null || rate <= 0) ? '환율을 확인하세요.' : null;

  return (
    <div className="stack">
      <h1 className="page-title">설정</h1>
      {/* 화면 (v2.18 시안: 맨 위) */}
      <Card title="화면">
        <ThemeSwitch />
        <p className="muted small">고르기 전에는 PC 설정(밝게/어둡게)을 따릅니다. 고른 값은 이 브라우저에 기억합니다.</p>
      </Card>
      <Card title="직접 입력 환율">
        <p className="muted small">폰 앱이 저장한 환율(한투 원/달러, 예비로 수출입은행)이 없을 때 계산에 쓰는 원/달러 환율입니다. 비우고 저장하면 지웁니다.</p>
        <Row
          label="지금 계산에 쓰는 환율"
          value={data.usdKrw === null ? '없음' : `${decimal(data.usdKrw, 2)}원` + (data.usdKrwDate ? ` (${formatDate(data.usdKrwDate)}, ${data.usdKrwSource ?? '자동'})` : ' (직접 입력)')}
        />
        <NumberField label="직접 입력 환율 (원/달러)" value={rateText} onChange={(v) => { setRateText(v); setSaved(false); }} preview={(n) => `1달러 = ${decimal(n, 2)}원`} />
        <FormActions problem={problem} onSave={() => saveManualUsdKrw(uid, rateText.trim() === '' ? null : rate)} onDone={() => setSaved(true)} />
        {saved && <p className="muted small">저장했습니다.</p>}
      </Card>
      <Card title="데이터 점검">
        <p className="muted small">계산되지 않는 매도·음수 예수금·현재가 없음·중복 의심 등 숫자가 틀어질 수 있는 곳을 모아 봅니다.</p>
        <Row label="지금" value={data.checks.length === 0 ? '점검할 것 없음' : `${data.checks.length}건 (홈 알림 ${data.checkAlerts}건)`} />
        <div className="button-row">
          <Link to="/check" className="button-link">데이터 점검 열기</Link>
        </div>
      </Card>
      <Card title="자산 추이 그래프">
        <p className="muted small">
          그래프는 날짜별 값을 미리 계산해 저장해 두고 보여줍니다 (폰·PC 같은 값). 기록을 바꾸면 바뀐 날짜부터 자동으로 다시 계산합니다.
          값이 이상해 보이면 처음부터 다시 계산하세요 (계좌·기간이 많으면 시간이 걸릴 수 있습니다).
        </p>
        <div className="button-row">
          <button onClick={recomputeCharts} disabled={chartComputing}>{chartComputing ? '계산하는 중…' : '그래프 전체 다시 계산'}</button>
        </div>
      </Card>
      <Card title="폰 앱에서만 하는 것">
        <p className="muted small">한국투자증권 연결·불러오기, API 키 관리, 시세·환율 자동 조회, 앱 업데이트, 탈퇴는 폰 앱에서 합니다 (API 키는 폰에만 저장).</p>
      </Card>
    </div>
  );
}
