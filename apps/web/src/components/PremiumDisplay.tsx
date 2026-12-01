'use client';

import { useEffect, useState } from 'react';
import { apiClient } from '@/lib/api';
import { StatTile } from '@/components/StatTile';
import { formatKrw, formatSignedPercent, formatUsd, toneOf } from '@/lib/format';

interface PremiumData {
  symbol: string;
  premiumRate: number;
  koreaPrice: number;
  foreignPrice: number;
  foreignPriceInKrw: number;
  fxRate: number;
  observedAt: string;
}

/** 현재값 신선도 기준(#161 B9·박스 설계 D2 와 같다). */
const FRESH_MS = 10_000;

interface Snapshot {
  data: PremiumData;
  fresh: boolean;
}

function formatKstClock(iso: string): string {
  return new Date(iso).toLocaleTimeString('en-GB', { timeZone: 'Asia/Seoul', hourCycle: 'h23' });
}

/** 대시보드 상단 지표 줄 (design D10). */
export function PremiumDisplay() {
  const [snapshot, setSnapshot] = useState<Snapshot | null>(null);
  const [error, setError] = useState(false);

  useEffect(() => {
    const fetchData = () => {
      apiClient<PremiumData>('/premiums/current/BTC')
        .then((data) => {
          setSnapshot({ data, fresh: Date.now() - Date.parse(data.observedAt) <= FRESH_MS });
          setError(false);
        })
        .catch(() => setError(true));
    };
    fetchData();
    const interval = setInterval(fetchData, 5000);
    return () => clearInterval(interval);
  }, []);

  if (!snapshot) {
    const placeholder = error ? '—' : '…';
    return (
      <div className="grid grid-cols-2 gap-2 lg:grid-cols-4" aria-busy={!error}>
        <StatTile
          label="현재 김프"
          value={placeholder}
          status={error ? { kind: 'crit', label: '불러올 수 없음' } : undefined}
        />
        <StatTile label="한국 가격" value={placeholder} />
        <StatTile label="해외 가격 (KRW 환산)" value={placeholder} />
        <StatTile label="환율" value={placeholder} />
      </div>
    );
  }

  const { data, fresh } = snapshot;
  const status = error
    ? { kind: 'crit' as const, label: '갱신 실패' }
    : fresh
      ? { kind: 'ok' as const, label: '실시간' }
      : { kind: 'warn' as const, label: '지연' };

  return (
    <div className="grid grid-cols-2 gap-2 lg:grid-cols-4">
      <StatTile
        label={`${data.symbol} 김프`}
        value={formatSignedPercent(data.premiumRate)}
        tone={toneOf(data.premiumRate)}
        sub={`${formatKstClock(data.observedAt)} KST`}
        status={status}
      />
      <StatTile label="한국 가격" value={formatKrw(data.koreaPrice)} sub="KRW" />
      <StatTile
        label="해외 가격 (KRW 환산)"
        value={formatKrw(data.foreignPriceInKrw)}
        sub={`$${formatUsd(data.foreignPrice)}`}
      />
      <StatTile label="환율" value={formatUsd(data.fxRate)} sub="KRW/USD" />
    </div>
  );
}
