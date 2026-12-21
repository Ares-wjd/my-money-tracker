import { useState } from 'react';
import { FormActions, Modal, NumberField, TextField } from '../components/form';
import { CASH_KEY, DEFAULT_ABSOLUTE, GROUP_PREFIX, DEFAULT_RELATIVE, codelessKey, groupHasRatios, groupKey, groupOrdered, isCodeless, keyOf, manualKey, ruleIsSet, toleranceBand, type AllocationGroup, type AllocationTarget, type GroupMode } from '../core/allocation';
import { decimal, parseDecimal } from '../core/format';
import { useAppData, useData } from '../data/DataContext';
import { deleteAllocationTarget, saveAllocationTarget } from '../data/writes';

type Texts = { [key: string]: string };

const toTexts = (m: { [key: string]: number } | undefined): Texts =>
  Object.fromEntries(Object.entries(m ?? {}).map(([k, v]) => [k, decimal(v, 4).replace(/,/g, '')]));
const isForeignKey = (k: string) => k.startsWith('US:') || k.startsWith('manual-us:');
const without = <T,>(m: { [key: string]: T }, k: string) => {
  const next = { ...m };
  delete next[k];
  return next;
};

/** 비중 설정 만들기·편집: 이름, 대상 계좌, 예수금 포함, 강조 기준, 종목별 목표 %·매수 단위, 제외, 직접 추가. */
export function AllocationForm({ existing, onClose, onSaved }: { existing: AllocationTarget | null; onClose: () => void; onSaved?: (id: string) => void }) {
  const { uid } = useData();
  const data = useAppData();
  const [name, setName] = useState(existing?.name ?? '');
  const [accountIds, setAccountIds] = useState<string[]>(existing?.accountIds ?? (data.accounts.length === 1 ? [data.accounts[0].id] : []));
  const [includeCash, setIncludeCash] = useState(existing?.includeCash ?? false);
  // 허용 범위: 절대 기준 A (%p), 상대 기준 R (%). 새 설정은 5/25 룰, 예전 설정은 A 만 (R 없음)
  const bandText = (n: number | null) => (n !== null && n > 0 ? decimal(n, 2).replace(/,/g, '') : '');
  const [absoluteText, setAbsoluteText] = useState(existing ? bandText(existing.threshold) : String(DEFAULT_ABSOLUTE));
  const [relativeText, setRelativeText] = useState(existing ? bandText(existing.relative) : String(DEFAULT_RELATIVE));
  // 상단(초과) 기준을 따로 쓸지 (기본: 상단·하단 같은 기준)
  const [sameBands, setSameBands] = useState(!existing?.upper);
  const [upperAbsoluteText, setUpperAbsoluteText] = useState(existing?.upper ? bandText(existing.upper.threshold) : '');
  const [upperRelativeText, setUpperRelativeText] = useState(existing?.upper ? bandText(existing.upper.relative) : '');
  const [excluded, setExcluded] = useState<string[]>(existing?.excluded ?? []);
  // 지금 매수 안 함 (비중 표에는 보이고 매수 계산기에서만 뺌)
  const [noBuy, setNoBuy] = useState<string[]>(existing?.noBuy ?? []);
  // 계좌에 없는(아직 안 산) 종목: 종목 키 → 이름, 직접 입력한 현재가
  const [manual, setManual] = useState<{ [key: string]: string }>(existing?.names ?? {});
  const [priceTexts, setPriceTexts] = useState<Texts>(() => toTexts(existing?.prices));
  const [texts, setTexts] = useState<Texts>(() => toTexts(existing?.targets));
  // 매수 단위 (비우면 1주 단위, 금액이면 그 금액 단위)
  const [unitTexts, setUnitTexts] = useState<Texts>(() => toTexts(existing?.units));
  const [bulkMoney, setBulkMoney] = useState(false);
  const [bulkText, setBulkText] = useState('1000');
  // 직접 추가 입력
  const [adding, setAdding] = useState(false);
  const [addForeign, setAddForeign] = useState(true);
  const [addCode, setAddCode] = useState('');
  const [addName, setAddName] = useState('');
  const [addPrice, setAddPrice] = useState('');
  // 자산군 (v2.23): 여러 종목을 묶어 목표 하나로
  const [groups, setGroups] = useState<AllocationGroup[]>(existing?.groups ?? []);
  // 계좌 간 이체 묶음 (v2.24): 끄면 계좌마다 묶음 번호, 종목마다 살 수 있는 계좌
  const [allTransfer, setAllTransfer] = useState(Object.keys(existing?.pools ?? {}).length === 0);
  const [poolNumbers, setPoolNumbers] = useState<{ [id: string]: number }>(existing?.pools ?? {});
  const [buyIn, setBuyIn] = useState<{ [key: string]: string[] }>(existing?.buyIn ?? {});

  // 대상 계좌의 종목 (같은 종목은 하나로, 0주 포함)
  const items = new Map<string, string>();
  for (const h of data.holdings.filter((h) => accountIds.includes(h.accountId))) {
    if (!items.has(keyOf(h))) items.set(keyOf(h), h.name);
  }
  const held = new Set(items.keys());
  // 매수 단위 칸의 기본 표시 (금현물은 1g)
  const goldKeys = new Set(data.holdings.filter((h) => accountIds.includes(h.accountId) && h.assetType === 'GOLD').map(keyOf));
  // 직접 추가한 종목, 그리고 이미 목표가 있는데 대상 계좌에 없는 종목(지웠거나 계좌를 뺐을 때)도 남겨 둔다
  for (const [k, n] of Object.entries(manual)) if (!items.has(k)) items.set(k, n);
  for (const k of Object.keys(existing?.targets ?? {})) {
    // 자산군 목표(group:id)는 종목이 아니라 자산군 칸에서 다룬다 (v2.29)
    if (k !== CASH_KEY && !k.startsWith(GROUP_PREFIX) && !items.has(k)) items.set(k, k.includes(':') ? k.slice(k.indexOf(':') + 1) : k);
  }
  const keys = [...items.keys()];
  if (includeCash) keys.push(CASH_KEY);
  const stockKeys = keys.filter((k) => k !== CASH_KEY);

  const isExcluded = (k: string) => excluded.includes(k);
  // 이체 묶음을 나눴는지 (대상 계좌 2개 이상, 묶음이 둘 이상)
  const split = !allTransfer && accountIds.length > 1 && new Set(accountIds.map((id) => poolNumbers[id] ?? 0)).size > 1;
  // 종목을 살 수 있는 계좌의 기본값 = 그 종목이 등록된 대상 계좌
  const defaultBuy = (k: string) => [...new Set(data.holdings.filter((h) => accountIds.includes(h.accountId) && keyOf(h) === k).map((h) => h.accountId))];
  const buyAccounts = (k: string) => buyIn[k]?.filter((a) => accountIds.includes(a)) ?? defaultBuy(k);
  const targetAccounts = data.accounts.filter((a) => accountIds.includes(a.id));
  const toggleAllTransfer = (on: boolean) => {
    // 끄면 계좌마다 다른 묶음으로 시작
    if (!on) setPoolNumbers(Object.fromEntries(targetAccounts.map((a, i) => [a.id, i + 1])));
    setAllTransfer(on);
  };
  // 자산군에 묶인 종목 → 자산군 (묶인 종목은 따로 목표가 없다)
  const memberOf = new Map(groups.flatMap((g) => g.members.filter((k) => items.has(k) && !isExcluded(k)).map((k) => [k, g] as const)));
  const percent = (k: string) => (isExcluded(k) ? 0 : parseDecimal(texts[k] ?? '') ?? 0);
  const sum = keys.filter((k) => !memberOf.has(k)).reduce((s, k) => s + percent(k), 0) + groups.reduce((s, g) => s + percent(groupKey(g)), 0);
  const setGroup = (i: number, g: AllocationGroup) => setGroups(groups.map((x, j) => (j === i ? g : x)));
  const absolute = parseDecimal(absoluteText);
  const relative = parseDecimal(relativeText);
  const band = { threshold: absolute ?? 0, relative: relative !== null && relative > 0 ? relative : null };
  const upperAbsolute = parseDecimal(upperAbsoluteText);
  const upperRelative = parseDecimal(upperRelativeText);
  const upper = sameBands ? null : { threshold: upperAbsolute ?? 0, relative: upperRelative !== null && upperRelative > 0 ? upperRelative : null };
  const toggleSame = (same: boolean) => {
    // 끄면 상단 칸은 지금 값으로 시작
    if (!same) {
      setUpperAbsoluteText(absoluteText);
      setUpperRelativeText(relativeText);
    }
    setSameBands(same);
  };
  const example = (w: number) => {
    const low = toleranceBand(band, w);
    const high = toleranceBand(upper ?? band, w);
    if (low === null || high === null) return null;
    return upper ? `목표 ${w}% → +${decimal(high, 2)}%p / −${decimal(low, 2)}%p (${decimal(Math.max(0, w - low), 2)}~${decimal(w + high, 2)}%)` : `목표 ${w}% → ±${decimal(low, 2)}%p`;
  };
  const badNumber = (t: string | undefined, max = Infinity) => (t ?? '').trim() !== '' && ((parseDecimal(t!) ?? -1) < 0 || (parseDecimal(t!) ?? 0) > max);
  const invalidPercent = [...keys, ...groups.map(groupKey)].some((k) => !isExcluded(k) && badNumber(texts[k], 100));
  const groupProblem =
    groups.some((g) => g.name.trim() === '') ? '자산군 이름을 입력하세요.'
      : groups.some((g) => g.members.filter((k) => memberOf.has(k)).length < 2) ? '자산군에는 종목을 2개 이상 묶으세요.'
        : groups.some((g) => Object.values(g.ratios).some((v) => v > 0) && !groupHasRatios(g)) ? '자산군 안 비율은 합계 100% 로 넣으세요 (안 쓰면 모두 비우기).'
          : groups.some((g) => (g.buyMode === 'RATIO' || g.sellMode === 'RATIO') && !groupHasRatios(g)) ? '비율 방식을 쓰려면 자산군 안 비율을 넣으세요.'
            : split && stockKeys.some((k) => !isExcluded(k) && (percent(k) > 0 || memberOf.has(k)) && buyAccounts(k).length === 0)
              ? `살 수 있는 계좌를 고르세요: ${items.get(stockKeys.find((k) => !isExcluded(k) && (percent(k) > 0 || memberOf.has(k)) && buyAccounts(k).length === 0)!)}`
              : null;
  const invalidUnit = stockKeys.some((k) => badNumber(unitTexts[k]) || badNumber(priceTexts[k]));

  const problem =
    name.trim() === '' ? '이름을 입력하세요.'
      : accountIds.length === 0 ? '대상 계좌를 고르세요.'
        : invalidPercent ? '목표 비중은 0~100% 로 입력하세요.'
          : invalidUnit ? '매수 단위·현재가를 확인하세요.'
            : groupProblem !== null ? groupProblem
            : Math.abs(sum - 100) > 0.01 ? `목표 합계가 100% 가 되어야 합니다 (지금 ${decimal(sum, 2)}%).`
              : badNumber(absoluteText, 100) || badNumber(relativeText, 100) || (!sameBands && (badNumber(upperAbsoluteText, 100) || badNumber(upperRelativeText, 100)))
                ? '허용 범위의 절대·상대 기준은 0~100 으로 입력하세요.'
                : !ruleIsSet(band) || (upper !== null && !ruleIsSet(upper))
                  ? (sameBands ? '허용 범위의 절대·상대 기준 중 하나는 넣으세요.' : '상단·하단마다 절대·상대 기준 중 하나는 넣으세요.')
                  : null;

  // 직접 추가: 이름은 필수, 종목코드는 선택 (코드가 없으면 계좌 종목과 자동 연결되지 않는 키)
  const addKey = addCode.trim() === '' ? null : manualKey(addForeign, addCode);
  const addProblem =
    addName.trim() === '' && addCode.trim() === '' ? null
      : addKey !== null && items.has(addKey) ? '이미 목록에 있는 종목입니다.'
        : addCode.trim() === '' && addName.trim() === '' ? '이름을 입력하세요.'
          : null;
  const canAdd = (addName.trim() !== '' || addCode.trim() !== '') && addProblem === null && !badNumber(addPrice);
  const addManual = () => {
    if (!canAdd) return;
    const key = addKey ?? codelessKey(addForeign, Date.now().toString(36));
    setManual({ ...manual, [key]: addName.trim() || addCode.trim().toUpperCase() });
    if (addPrice.trim() !== '') setPriceTexts({ ...priceTexts, [key]: addPrice.trim() });
    setAddCode('');
    setAddName('');
    setAddPrice('');
    setAdding(false);
  };
  const removeManual = (k: string) => {
    setManual(without(manual, k));
    setTexts(without(texts, k));
    setUnitTexts(without(unitTexts, k));
    setPriceTexts(without(priceTexts, k));
  };
  // 종목코드 없이 넣은 종목을 계좌의 실제 종목으로 바꾸기: 목표 %·매수 단위를 옮긴다
  const relink = (from: string, to: string) => {
    setTexts({ ...without(texts, from), [to]: texts[from] ?? '' });
    setUnitTexts({ ...without(unitTexts, from), ...(unitTexts[from] ? { [to]: unitTexts[from] } : {}) });
    setManual(without(manual, from));
    setPriceTexts(without(priceTexts, from));
  };
  const relinkTargets = [...held].filter((k) => percent(k) === 0 && !isExcluded(k));

  const applyBulk = () => {
    const next: Texts = { ...unitTexts };
    for (const k of stockKeys) next[k] = bulkMoney ? bulkText : '';
    setUnitTexts(next);
  };

  const toggleAccount = (id: string) =>
    setAccountIds(accountIds.includes(id) ? accountIds.filter((x) => x !== id) : [...accountIds, id]);

  const numbers = (t: Texts, allowed: (k: string) => boolean) =>
    Object.fromEntries(Object.entries(t).filter(([k, v]) => allowed(k) && (parseDecimal(v) ?? 0) > 0).map(([k, v]) => [k, parseDecimal(v)!]));

  const save = async () => {
    const targets: { [key: string]: number } = {};
    for (const k of keys) if (!memberOf.has(k) && percent(k) > 0) targets[k] = percent(k);
    for (const g of groups) if (percent(groupKey(g)) > 0) targets[groupKey(g)] = percent(groupKey(g));
    const id = await saveAllocationTarget(uid, {
      id: existing?.id ?? '', name: name.trim(), accountIds, targets, includeCash, ...band, upper, createdAt: existing?.createdAt ?? 0,
      // 지금 대상 계좌에 있는 종목만 제외 목록에 남긴다
      excluded: excluded.filter((k) => held.has(k)),
      // 직접 추가한 이름·현재가는 아직 계좌에 없는 종목만 (사서 계좌에 생기면 종목 이름·시세를 쓴다)
      names: Object.fromEntries(Object.entries(manual).filter(([k]) => !held.has(k))),
      prices: numbers(priceTexts, (k) => !held.has(k) && items.has(k)),
      units: numbers(unitTexts, (k) => items.has(k)),
      noBuy: noBuy.filter((k) => items.has(k) && !excluded.includes(k)),
      // 계좌 간 이체 묶음 (v2.24): 나눴을 때만, 살 수 있는 계좌는 기본값과 다를 때만
      pools: split ? Object.fromEntries(accountIds.map((id) => [id, poolNumbers[id] ?? 0])) : {},
      buyIn: split
        ? Object.fromEntries(
            stockKeys
              .filter((k) => !isExcluded(k))
              .map((k) => [k, [...buyAccounts(k)].sort()] as const)
              .filter(([k, v]) => v.join(',') !== [...defaultBuy(k)].sort().join(',')),
          )
        : {},
      // 자산군: 지금 목록에 있고 제외하지 않은 종목만, 비율·순서도 그 종목만
      groups: groups.map((g) => {
        const members = g.members.filter((k) => memberOf.has(k));
        return {
          ...g,
          name: g.name.trim(),
          members,
          ratios: Object.fromEntries(Object.entries(g.ratios).filter(([k, v]) => members.includes(k) && v > 0)),
          buyOrder: groupOrdered(g, g.buyOrder).filter((k) => members.includes(k)),
          sellOrder: groupOrdered(g, g.sellOrder).filter((k) => members.includes(k)),
        };
      }),
    });
    onSaved?.(id);
  };

  const left = 100 - sum;
  return (
    <Modal title={existing ? '비중 설정 편집' : '비중 설정 추가'} onClose={onClose}>
      <TextField label="이름" placeholder="예: ISA 자산배분, 미국 개별주" value={name} onChange={setName} maxLength={40} />
      <div className="field">
        <span className="field-label">대상 계좌 (여러 개면 같은 종목을 합쳐서 계산)</span>
        {data.accounts.map((a) => (
          <label key={a.id} className="check">
            <input type="checkbox" checked={accountIds.includes(a.id)} onChange={() => toggleAccount(a.id)} />
            {a.name}
          </label>
        ))}
      </div>
      {accountIds.length > 1 && (
        <div className="sub-card">
          <label className="check">
            <input type="checkbox" checked={allTransfer} onChange={(e) => toggleAllTransfer(e.target.checked)} />
            모든 대상 계좌끼리 이체 가능
          </label>
          {!allTransfer && (
            <>
              <span className="field-hint">같은 묶음 계좌끼리만 돈을 옮길 수 있다고 보고 계산합니다 (예: 일반 계좌 둘 = 묶음 1, ISA = 묶음 2). 종목은 아래에서 고른 계좌에서만 삽니다.</span>
              {targetAccounts.map((a) => (
                <div key={a.id} className="target-row">
                  <span>{a.name}</span>
                  <div className="choices" role="radiogroup" aria-label={`${a.name} 이체 묶음`}>
                    {accountIds.map((_, i) => (
                      <button type="button" key={i} role="radio" aria-checked={poolNumbers[a.id] === i + 1} className={poolNumbers[a.id] === i + 1 ? 'choice on' : 'choice'} onClick={() => setPoolNumbers({ ...poolNumbers, [a.id]: i + 1 })}>
                        묶음 {i + 1}
                      </button>
                    ))}
                  </div>
                </div>
              ))}
            </>
          )}
        </div>
      )}
      <label className="check">
        <input type="checkbox" checked={includeCash} onChange={(e) => setIncludeCash(e.target.checked)} />
        예수금도 비중에 넣기
      </label>
      <div className="sub-card">
        <div className="sub-card-head">
          <span className="field-label">허용 범위 (벗어나면 부족·초과로 강조)</span>
          <button
            type="button"
            className="small-button"
            onClick={() => { setAbsoluteText(String(DEFAULT_ABSOLUTE)); setRelativeText(String(DEFAULT_RELATIVE)); setSameBands(true); }}
          >5/25 기본값</button>
        </div>
        <label className="check">
          <input type="checkbox" checked={sameBands} onChange={(e) => toggleSame(e.target.checked)} />
          상단·하단 같은 기준
        </label>
        {!sameBands && (
          <div className="field-row">
            <NumberField label="상단(초과) 절대 A (%p)" value={upperAbsoluteText} onChange={setUpperAbsoluteText} placeholder="안 씀" />
            <NumberField label="상단(초과) 상대 R (%)" value={upperRelativeText} onChange={setUpperRelativeText} placeholder="안 씀" />
          </div>
        )}
        <div className="field-row">
          <NumberField label={sameBands ? '절대 기준 A (%p)' : '하단(부족) 절대 A (%p)'} value={absoluteText} onChange={setAbsoluteText} placeholder="안 씀" />
          <NumberField label={sameBands ? '상대 기준 R (%)' : '하단(부족) 상대 R (%)'} value={relativeText} onChange={setRelativeText} placeholder="안 씀" />
        </div>
        <p className="muted small">
          허용 편차 = min(A, 목표 × R). 하나를 비우면 그 기준은 쓰지 않습니다. 목표 0% 종목은 강조하지 않습니다.
          {[example(40), example(10)].some((e) => e !== null) ? ` 예: ${[example(40), example(10)].filter(Boolean).join(', ')}` : ''}
        </p>
      </div>

      <div className="sub-card">
        <span className="field-label">매수 단위 일괄 적용</span>
        <div className="toggle-row">
          <div className="choices" role="radiogroup" aria-label="매수 단위">
            {[false, true].map((m) => (
              <button type="button" key={String(m)} role="radio" aria-checked={bulkMoney === m} className={bulkMoney === m ? 'choice on' : 'choice'} onClick={() => setBulkMoney(m)}>
                {bulkMoney === m && <span aria-hidden="true">✓ </span>}
                {m ? '금액 단위' : '1주 단위'}
              </button>
            ))}
          </div>
          {bulkMoney && (
            <span className="unit-input">
              <input inputMode="numeric" aria-label="일괄 금액 단위 (원)" value={bulkText} onChange={(e) => setBulkText(e.target.value.replace(/[^0-9]/g, '').slice(0, 9))} />원
            </span>
          )}
          <button type="button" className="small-button" onClick={applyBulk} disabled={bulkMoney && !(Number(bulkText) > 0)}>모든 종목에 적용</button>
        </div>
        <span className="field-hint">적용한 뒤에도 아래에서 종목마다 다시 고칠 수 있습니다. 매수 단위를 비우면 1주 단위입니다.</span>
      </div>

      <div className="field">
        <span className="field-label">목표 비중 (%)</span>
        <span className="field-hint">아직 안 산 종목(상장 전 공모주, 장외 채권 등)은 아래 [+ 계좌에 없는 종목 직접 추가]로 넣을 수 있습니다. 비중에서 뺄 종목은 [제외]를 고르세요.</span>
        {keys.map((k) => {
          const label = k === CASH_KEY ? '예수금' : items.get(k) ?? k;
          const off = isExcluded(k);
          const unheld = k !== CASH_KEY && !held.has(k);
          const inGroup = memberOf.get(k);
          return (
            <div key={k} className={off ? 'target-item excluded' : 'target-item'}>
              <div className="target-row">
                <span>
                  {label}{' '}
                  <span className="muted small">
                    {k === CASH_KEY || k.startsWith('id:') || isCodeless(k) ? '' : k}
                    {off ? ' · 제외' : unheld ? ' · 미보유' : ''}
                    {inGroup ? ` · 자산군 ${inGroup.name || '(이름 없음)'}` : ''}
                    {!off && noBuy.includes(k) ? ' · 지금 매수 안 함' : ''}
                  </span>
                </span>
                <span className="target-inputs">
                  {off ? (
                    <span className="muted small">계산에서 뺌</span>
                  ) : inGroup ? (
                    <span className="muted small">자산군 목표</span>
                  ) : (
                    <span className="unit-input">
                      <input inputMode="decimal" aria-label={`${label} 목표 %`} value={texts[k] ?? ''} placeholder="0" onChange={(e) => setTexts({ ...texts, [k]: e.target.value.replace(/[^0-9.]/g, '').slice(0, 6) })} />%
                    </span>
                  )}
                  {unheld && <button type="button" className="icon-button" aria-label={`${label} 빼기`} onClick={() => removeManual(k)}>✕</button>}
                  {k !== CASH_KEY && held.has(k) && !inGroup && (
                    <label className="check small">
                      <input type="checkbox" checked={off} onChange={() => setExcluded(off ? excluded.filter((x) => x !== k) : [...excluded, k])} />
                      제외
                    </label>
                  )}
                </span>
              </div>
              {k !== CASH_KEY && !off && (
                <div className="target-sub">
                  <span className="unit-input">
                    매수 단위 <input inputMode="numeric" aria-label={`${label} 매수 단위 (원)`} placeholder={goldKeys.has(k) ? '1g' : '1주'} value={unitTexts[k] ?? ''} onChange={(e) => setUnitTexts({ ...unitTexts, [k]: e.target.value.replace(/[^0-9]/g, '').slice(0, 9) })} />원
                  </span>
                  {unheld && (
                    <span className="unit-input">
                      현재가 <input inputMode="decimal" aria-label={`${label} 현재가`} placeholder="모름" value={priceTexts[k] ?? ''} onChange={(e) => setPriceTexts({ ...priceTexts, [k]: e.target.value.replace(/[^0-9.]/g, '').slice(0, 12) })} />
                      {isForeignKey(k) ? '$' : '원'}
                    </span>
                  )}
                  <label className="check small">
                    <input type="checkbox" checked={noBuy.includes(k)} onChange={() => setNoBuy(noBuy.includes(k) ? noBuy.filter((x) => x !== k) : [...noBuy, k])} />
                    지금 매수 안 함
                  </label>
                  {split && (
                    // 이체 묶음을 나눴으면 살 수 있는 계좌 (기본: 그 종목이 있는 계좌)
                    <span className="buy-in">
                      살 계좌
                      {targetAccounts.map((a) => {
                        const chosen = buyAccounts(k);
                        const on = chosen.includes(a.id);
                        return (
                          <label key={a.id} className="check small">
                            <input type="checkbox" checked={on} onChange={() => setBuyIn({ ...buyIn, [k]: on ? chosen.filter((x) => x !== a.id) : [...chosen, a.id] })} />
                            {a.name}
                          </label>
                        );
                      })}
                    </span>
                  )}
                  {isCodeless(k) && relinkTargets.length > 0 && (
                    <select aria-label={`${label} 계좌 종목으로 바꾸기`} value="" onChange={(e) => e.target.value && relink(k, e.target.value)}>
                      <option value="">계좌 종목으로 바꾸기…</option>
                      {relinkTargets.map((t) => (
                        <option key={t} value={t}>{items.get(t)}</option>
                      ))}
                    </select>
                  )}
                </div>
              )}
            </div>
          );
        })}
        <span className="field-label">자산군 (여러 종목을 묶어 목표 하나로)</span>
        <span className="field-hint">예: 금 10% = KRX 금현물 + 금현물 ETF. 묶인 종목은 따로 목표를 넣지 않고, 비중 표·도넛에는 자산군 하나로 보입니다.</span>
        {groups.map((g, i) => (
          <GroupEditor
            key={g.id}
            group={g}
            // 다른 자산군에 묶이지 않았고 제외하지 않은 종목만 고를 수 있다
            candidates={stockKeys.filter((k) => !isExcluded(k) && (!memberOf.has(k) || memberOf.get(k)!.id === g.id))}
            nameOf={(k) => items.get(k) ?? k}
            percentText={texts[groupKey(g)] ?? ''}
            onPercent={(v) => setTexts({ ...texts, [groupKey(g)]: v })}
            onChange={(next) => setGroup(i, next)}
            onDelete={() => {
              setTexts(without(texts, groupKey(g)));
              setGroups(groups.filter((_, j) => j !== i));
            }}
          />
        ))}
        <button type="button" className="text-button align-start" onClick={() => setGroups([...groups, { id: 'g' + Date.now().toString(36), name: '', members: [], ratios: {}, buyMode: 'PRIORITY', buyOrder: [], sellMode: 'PRIORITY', sellOrder: [] }])}>
          + 자산군 추가
        </button>
        {adding ? (
          <div className="sub-card">
            <div className="choices" role="radiogroup" aria-label="시장">
              {[true, false].map((f) => (
                <button type="button" key={String(f)} role="radio" aria-checked={addForeign === f} className={addForeign === f ? 'choice on' : 'choice'} onClick={() => setAddForeign(f)}>
                  {addForeign === f && <span aria-hidden="true">✓ </span>}
                  {f ? '해외' : '국내'}
                </button>
              ))}
            </div>
            <div className="field-row">
              <TextField label="종목 이름" placeholder={addForeign ? '예: Invesco QQQM' : '예: 삼성전자, 장외 국채 2030'} value={addName} onChange={setAddName} maxLength={60} />
              <TextField label="종목코드 (없으면 비워 두기)" placeholder={addForeign ? '예: QQQM' : '예: 005930'} value={addCode} onChange={(v) => setAddCode(v.replace(/[^0-9A-Za-z.\-]/g, '').slice(0, 20))} />
            </div>
            <NumberField label={`현재가 (선택, ${addForeign ? '달러' : '원'})`} value={addPrice} onChange={setAddPrice} preview={(n) => (addForeign ? `$${decimal(n, 2)}` : `${decimal(n, 0)}원`)} />
            <span className="field-hint">종목코드가 있으면 나중에 사서 계좌에 생길 때 자동으로 연결됩니다. 없으면 [계좌 종목으로 바꾸기]로 연결하세요.</span>
            {addProblem && <p className="warning">{addProblem}</p>}
            <div className="confirm-buttons">
              <button type="button" onClick={() => setAdding(false)}>취소</button>
              <button type="button" className="primary" disabled={!canAdd} onClick={addManual}>추가</button>
            </div>
          </div>
        ) : (
          <button type="button" className="text-button align-start" onClick={() => setAdding(true)}>+ 계좌에 없는 종목 직접 추가</button>
        )}
        {keys.length > 0 && (
          <span className={Math.abs(left) > 0.01 ? 'sum-line bad' : 'sum-line'}>
            합계 {decimal(sum, 2)}%{Math.abs(left) > 0.01 ? (left > 0 ? ` · ${decimal(left, 2)}% 남음` : ` · ${decimal(-left, 2)}% 넘음`) : ' ✓'}
          </span>
        )}
      </div>
      <FormActions
        problem={problem}
        onSave={save}
        onDone={onClose}
        onDelete={existing ? () => deleteAllocationTarget(uid, existing.id) : undefined}
        deleteLabel="비중 설정 삭제"
      />
    </Modal>
  );
}

/** 자산군 하나 편집 (v2.23): 이름·목표 %·묶을 종목·자산군 안 비율·매수/매도 방식과 우선 순서. */
function GroupEditor({ group, candidates, nameOf, percentText, onPercent, onChange, onDelete }: {
  group: AllocationGroup;
  candidates: string[];
  nameOf: (k: string) => string;
  percentText: string;
  onPercent: (v: string) => void;
  onChange: (g: AllocationGroup) => void;
  onDelete: () => void;
}) {
  const [ratioTexts, setRatioTexts] = useState<Texts>(() => toTexts(group.ratios));
  const members = group.members.filter((k) => candidates.includes(k));
  const toggle = (k: string) => onChange({ ...group, members: group.members.includes(k) ? group.members.filter((x) => x !== k) : [...group.members, k] });
  const setRatio = (k: string, t: string) => {
    setRatioTexts({ ...ratioTexts, [k]: t });
    const n = parseDecimal(t);
    onChange({ ...group, ratios: n === null || n <= 0 ? without(group.ratios, k) : { ...group.ratios, [k]: n } });
  };
  return (
    <div className="sub-card">
      <div className="target-row">
        <TextField label="자산군 이름" placeholder="예: 금" value={group.name} onChange={(v) => onChange({ ...group, name: v })} maxLength={30} />
        <span className="unit-input">
          <input inputMode="decimal" aria-label={`${group.name || '자산군'} 목표 %`} value={percentText} placeholder="0" onChange={(e) => onPercent(e.target.value.replace(/[^0-9.]/g, '').slice(0, 6))} />%
        </span>
      </div>
      <span className="field-label">묶을 종목 (2개 이상)</span>
      <div className="choices wrap" role="group" aria-label="묶을 종목">
        {candidates.map((k) => (
          <button type="button" key={k} aria-pressed={members.includes(k)} className={members.includes(k) ? 'choice on' : 'choice'} onClick={() => toggle(k)}>
            {members.includes(k) && <span aria-hidden="true">✓ </span>}
            {nameOf(k)}
          </button>
        ))}
      </div>
      {members.length > 0 && (
        <>
          <span className="field-label">자산군 안 비율 (선택, 합계 100%)</span>
          {members.map((k) => (
            <div key={k} className="target-row">
              <span>{nameOf(k)}</span>
              <span className="unit-input">
                <input inputMode="decimal" aria-label={`${nameOf(k)} 자산군 안 비율`} value={ratioTexts[k] ?? ''} placeholder="-" onChange={(e) => setRatio(k, e.target.value.replace(/[^0-9.]/g, '').slice(0, 6))} />%
              </span>
            </div>
          ))}
          <ModeAndOrder
            title="매수"
            ratioHelp="비율에 맞게 부족한 종목부터 삽니다."
            priorityHelp="1순위로 최대한 사고, 단가 때문에 못 산 남은 돈은 다음 순위로 삽니다."
            mode={group.buyMode}
            order={groupOrdered(group, group.buyOrder).filter((k) => members.includes(k))}
            nameOf={nameOf}
            onMode={(m) => onChange({ ...group, buyMode: m })}
            onOrder={(o) => onChange({ ...group, buyOrder: o })}
          />
          <ModeAndOrder
            title="매도 (사고팔기)"
            ratioHelp="팔 금액을 비율대로 나눠 팝니다."
            priorityHelp="1순위부터 가진 만큼 팝니다."
            mode={group.sellMode}
            order={groupOrdered(group, group.sellOrder).filter((k) => members.includes(k))}
            nameOf={nameOf}
            onMode={(m) => onChange({ ...group, sellMode: m })}
            onOrder={(o) => onChange({ ...group, sellOrder: o })}
          />
        </>
      )}
      <button type="button" className="text-button danger align-end" onClick={onDelete}>자산군 삭제</button>
    </div>
  );
}

/** 자산군의 매수·매도 방식 ([우선순위] [비율])과 우선 순서 (▲▼로 바꿈). */
function ModeAndOrder({ title, ratioHelp, priorityHelp, mode, order, nameOf, onMode, onOrder }: {
  title: string;
  ratioHelp: string;
  priorityHelp: string;
  mode: GroupMode;
  order: string[];
  nameOf: (k: string) => string;
  onMode: (m: GroupMode) => void;
  onOrder: (o: string[]) => void;
}) {
  const move = (i: number, j: number) => {
    const next = [...order];
    const [x] = next.splice(i, 1);
    next.splice(j, 0, x);
    onOrder(next);
  };
  return (
    <div className="group-mode">
      <span className="field-label">{title} 방식</span>
      <div className="choices" role="radiogroup" aria-label={`${title} 방식`}>
        {(['PRIORITY', 'RATIO'] as const).map((m) => (
          <button type="button" key={m} role="radio" aria-checked={mode === m} className={mode === m ? 'choice on' : 'choice'} onClick={() => onMode(m)}>
            {mode === m && <span aria-hidden="true">✓ </span>}
            {m === 'RATIO' ? '비율' : '우선순위'}
          </button>
        ))}
      </div>
      <span className="field-hint">{mode === 'RATIO' ? ratioHelp : priorityHelp}</span>
      {mode === 'PRIORITY' && (
        <ol className="priority-list">
          {order.map((k, i) => (
            <li key={k}>
              <span>{nameOf(k)}</span>
              <button type="button" className="icon-button" aria-label={`${nameOf(k)} 위로`} disabled={i === 0} onClick={() => move(i, i - 1)}>▲</button>
              <button type="button" className="icon-button" aria-label={`${nameOf(k)} 아래로`} disabled={i === order.length - 1} onClick={() => move(i, i + 1)}>▼</button>
            </li>
          ))}
        </ol>
      )}
    </div>
  );
}
