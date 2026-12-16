'use client';

import { useMemo } from 'react';
import { ChartPanelState } from '@/components/chart/ChartPanelState';
import { PnlLineChart } from '@/components/chart/PnlLineChart';
import type { AccountLiveSeries, LiveBreakdown, LiveCash, LiveEvent, LiveHolding, LiveObservation, LiveRisk } from '@/lib/account/accountLiveApi';
import {
  bucketText,
  eventTypeText,
  feeText,
  formatQuantity,
  fundingText,
  hedgeText,
  marginTypeText,
  progressText,
} from '@/lib/account/positionView';
import { toLinePoints } from '@/lib/chart/linePoints';
import {
  EMPTY_AMOUNT,
  formatKrw,
  formatPercent,
  formatSignedAmount,
  formatSignedKrw,
  formatSignedPercentPoint,
  formatSignedUsdt,
  formatUsd,
  formatUsdtPrice,
  orDash,
  TONE_TEXT_CLASS,
  toneOf,
} from '@/lib/format';
import { STATUS_TEXT_CLASS } from '@/lib/status';
import { kstShort } from '@/lib/time';
import { cn } from '@/lib/utils';
import { Kv, Panel } from './Panel';

/** 거래통계 › 현재의 보유 중 패널들(#201 design D6). 데이터는 props 로만 받는다. */

export function CashLine({ cash, prefix = true }: { cash: LiveCash | null; prefix?: boolean }) {
  if (cash == null) return null;
  const parts = [
    cash.bithumbKrwBalance != null ? `빗썸 ${formatKrw(cash.bithumbKrwBalance)}원` : null,
    cash.binanceAvailableUsdt != null ? `바이낸스 가용 ${formatUsd(cash.binanceAvailableUsdt)} USDT` : null,
    cash.bithumbUsdtPriceKrw != null ? `USDT ${formatKrw(cash.bithumbUsdtPriceKrw)}원` : null,
  ].filter((p): p is string => p != null);
  if (parts.length === 0) return null;
  return (
    <div data-testid="cash-line" className="mt-2 font-mono text-xs text-muted-foreground tabular-nums">
      {prefix ? `잔고 · ${parts.join(' · ')}` : parts.join(' · ')}
    </div>
  );
}

/** 순손익 추이 차트 높이. 로딩·실패 자리도 같은 높이라 화면이 흔들리지 않는다 */
const TREND_CHART_HEIGHT = 180;
const formatTrendValue = (v: number) => formatSignedKrw(Math.round(v));

export function TrendPanel({ obs, series, seriesError }: { obs: LiveObservation; series: AccountLiveSeries | null; seriesError: boolean }) {
  const points = useMemo(() => toLinePoints(series?.points ?? [], (q) => q.observedAt, (q) => q.netKrw), [series]);
  const p = obs.premium;
  return (
    <Panel
      title="순손익 추이"
      right={
        series?.bucketSeconds != null ? (
          <span className="font-mono text-xs text-muted-foreground tabular-nums">
            {seriesError && <span className="mr-1.5 text-status-crit">추이 갱신 실패 ·</span>}
            {`${series.points.length}점 · ${bucketText(series.bucketSeconds)} 간격`}
          </span>
        ) : undefined
      }
    >
      <div data-testid="exit-premium" className="mb-2 font-mono text-xs text-muted-foreground tabular-nums">
        호가창 정리 기준 김프 진입 {formatPercent(p.entryPercent)} → 현재 {formatPercent(p.currentPercent)} (
        <span className={TONE_TEXT_CLASS[toneOf(p.gapPercentPoint)]}>{formatSignedPercentPoint(p.gapPercentPoint)}</span>)
      </div>
      {series == null ? (
        seriesError ? (
          <div
            role="status"
            className="flex items-center justify-center rounded-md border text-sm text-muted-foreground"
            style={{ height: TREND_CHART_HEIGHT }}
          >
            추이를 불러오지 못함
          </div>
        ) : (
          <ChartPanelState status="loading" height={TREND_CHART_HEIGHT} />
        )
      ) : (
        <PnlLineChart points={points} height={TREND_CHART_HEIGHT} formatValue={formatTrendValue} zeroLine />
      )}
    </Panel>
  );
}

export function LegsPanel({ breakdown }: { breakdown: LiveBreakdown }) {
  const { korea, foreign } = breakdown;
  return (
    <Panel title="양쪽 포지션">
      <div className="overflow-x-auto">
      <table className="w-full font-mono text-[13px] whitespace-nowrap tabular-nums">
        <thead>
          <tr className="border-b text-left text-xs text-muted-foreground">
            <th className="py-1.5 pr-2 font-normal">
              <span className="sr-only">거래소</span>
            </th>
            <th className="py-1.5 pr-2 text-right font-normal">수량</th>
            <th className="py-1.5 pr-2 text-right font-normal">평균가</th>
            <th className="py-1.5 pr-2 text-right font-normal">정리 예상가</th>
            <th className="py-1.5 text-right font-normal">손익</th>
          </tr>
        </thead>
        <tbody>
          <tr className="border-b">
            <td className="py-1.5 pr-2 font-sans">빗썸 현물</td>
            <td className="py-1.5 pr-2 text-right">{formatQuantity(korea.quantity)}</td>
            <td className="py-1.5 pr-2 text-right">{formatKrw(korea.averagePrice)}</td>
            <td className="py-1.5 pr-2 text-right">{formatKrw(korea.exitPrice)}</td>
            <td className={cn('py-1.5 text-right', TONE_TEXT_CLASS[toneOf(korea.pnlKrw, 0)])}>{formatSignedKrw(korea.pnlKrw)}</td>
          </tr>
          <tr>
            <td className="py-1.5 pr-2 font-sans">바이낸스 숏</td>
            <td className="py-1.5 pr-2 text-right">{formatQuantity(-foreign.quantity)}</td>
            <td className="py-1.5 pr-2 text-right">{formatUsdtPrice(foreign.entryPrice)}</td>
            <td className="py-1.5 pr-2 text-right">{formatUsdtPrice(foreign.exitPrice)}</td>
            <td className={cn('py-1.5 text-right', TONE_TEXT_CLASS[toneOf(foreign.pnlKrw, 0)])}>
              {formatSignedKrw(foreign.pnlKrw)}
              <div className="text-xs text-muted-foreground">{formatSignedUsdt(foreign.pnlUsdt)}</div>
            </td>
          </tr>
        </tbody>
      </table>
      </div>
      <p className="mt-2 text-xs text-muted-foreground">정리 예상가 = 호가창을 그 수량만큼 긁었을 때 평균가 · 손익은 수수료 전</p>
    </Panel>
  );
}

export function CostsPanel({ breakdown, netKrw }: { breakdown: LiveBreakdown; netKrw: number }) {
  const c = breakdown.costs;
  return (
    <Panel title="비용 반영" right={<span className="text-xs text-muted-foreground">원</span>}>
      <Kv
        rows={[
          {
            label: 'gross (수수료 전)',
            value: formatSignedAmount(breakdown.grossKrw),
            testId: 'cost-gross',
            className: TONE_TEXT_CLASS[toneOf(breakdown.grossKrw, 0)],
          },
          {
            label: '진입 수수료 빗썸 / 바이낸스',
            value: `${feeText(c.koreaEntryFeeKrw, c.koreaEntryFeeUnrecovered)} / ${feeText(c.foreignEntryFeeKrw, c.foreignEntryFeeUnrecovered)}`,
            testId: 'cost-entry',
          },
          {
            label: '예상 정리 수수료 빗썸 / 바이낸스',
            value: `${feeText(c.koreaExitFeeKrw, false)} / ${feeText(c.foreignExitFeeKrw, false)}`,
            testId: 'cost-exit',
          },
          { label: '펀딩', value: fundingText(c.fundingKrw, c.fundingUnrecovered), testId: 'cost-funding' },
          {
            label: '순손익',
            value: formatSignedAmount(netKrw),
            testId: 'cost-net',
            strong: true,
            className: TONE_TEXT_CLASS[toneOf(netKrw, 0)],
          },
        ]}
      />
    </Panel>
  );
}

function alertText(risk: LiveRisk): string {
  const progress = progressText(risk.liquidationProgressPercent);
  if (risk.liquidationProgressPercent == null) return progress;
  return risk.nextAlertLevel == null ? `${progress} (마지막 단계 지남)` : `${progress} (다음 알림 ${risk.nextAlertLevel}%)`;
}

export function RiskPanel({ risk, hedge }: { risk: LiveRisk | null; hedge: LiveHolding['hedgeStatus'] }) {
  const h = hedgeText(hedge);
  const hedgeBadge = <span className={cn('rounded-sm border px-1.5 py-0.5 font-sans text-xs', STATUS_TEXT_CLASS[h.kind])}>{h.text}</span>;
  if (risk == null) {
    return (
      <Panel title="바이낸스 위험">
        <p className="text-sm text-muted-foreground">바이낸스 위험 정보 없음(수동 입력 모드)</p>
        <div className="mt-2">
          <Kv rows={[{ label: '헤지', value: hedgeBadge, testId: 'risk-hedge' }]} />
        </div>
      </Panel>
    );
  }
  return (
    <Panel title="바이낸스 위험">
      <Kv
        rows={[
          {
            label: '레버리지 · 마진',
            value: `${risk.leverage == null ? EMPTY_AMOUNT : `${risk.leverage}배`} · ${marginTypeText(risk.marginType)}`,
            testId: 'risk-leverage',
          },
          { label: '마크 가격', value: orDash(risk.markPrice, formatUsdtPrice), testId: 'risk-mark' },
          { label: '강제청산가', value: orDash(risk.liquidationPrice, formatUsdtPrice), testId: 'risk-liquidation' },
          { label: '진행률', value: alertText(risk), testId: 'risk-progress' },
          {
            label: '증거금 · 유지증거금',
            value: `${orDash(risk.isolatedMargin, formatUsd)} · ${orDash(risk.maintMargin, formatUsd)} USDT`,
            testId: 'risk-margin',
          },
          { label: '헤지', value: hedgeBadge, testId: 'risk-hedge' },
        ]}
      />
    </Panel>
  );
}

export function HistoryPanel({ events, cash }: { events: LiveEvent[]; cash: LiveCash | null }) {
  const latestFirst = [...events].sort((a, b) => b.seq - a.seq);
  return (
    <Panel title="변경 이력 · 잔고">
      {latestFirst.length === 0 ? (
        <p className="text-sm text-muted-foreground">변경 이력 없음</p>
      ) : (
        <table className="w-full font-mono text-[13px] tabular-nums">
          <tbody>
            {latestFirst.map((e) => (
              <tr key={e.seq} className="border-b last:border-0">
                <td className="py-1.5 pr-2 text-muted-foreground">{kstShort(e.occurredAt)}</td>
                <td className="py-1.5 pr-2 font-sans">
                  {eventTypeText(e.type)}
                  {!e.hedged && <span className="ml-1.5 text-xs text-status-warn">미헤지</span>}
                </td>
                <td className="py-1.5 text-right">
                  빗썸 {formatQuantity(e.koreaQuantity)} · 바이낸스 {formatQuantity(e.foreignSignedQuantity)}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <CashLine cash={cash} />
    </Panel>
  );
}
