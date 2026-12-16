import { Card, CardContent } from '@/components/ui/card';
import type { AccountLiveSeries, LiveCash, LiveHolding } from '@/lib/account/accountLiveApi';
import { POSITION_POLL_TEXT } from '@/lib/account/useAccountLive';
import { CostsPanel, HistoryPanel, LegsPanel, RiskPanel, TrendPanel } from './panels';

/** 보유 중 상세 — 추이·양쪽 포지션·비용·위험·이력. 관측 전이면 안내와 이력만. */
export function HoldingDetail({
  holding,
  cash,
  series,
  seriesError,
}: {
  holding: LiveHolding;
  cash: LiveCash | null;
  series: AccountLiveSeries | null;
  seriesError: boolean;
}) {
  const obs = holding.observation;
  if (obs == null) {
    return (
      <>
        <Card>
          <CardContent className="py-8 text-center text-sm text-muted-foreground">
            아직 관측이 없습니다(헤지 전) — 헤지가 맞춰지면 {POSITION_POLL_TEXT} 안에 보입니다.
          </CardContent>
        </Card>
        <HistoryPanel events={holding.events} cash={cash} />
      </>
    );
  }
  return (
    <>
      <TrendPanel obs={obs} series={series} seriesError={seriesError} />
      <div className="grid gap-3 md:grid-cols-2">
        {obs.breakdown ? (
          <>
            <LegsPanel breakdown={obs.breakdown} />
            <CostsPanel breakdown={obs.breakdown} netKrw={obs.netKrw} />
          </>
        ) : (
          <div className="rounded-md border bg-card p-3 text-sm text-muted-foreground md:col-span-2">
            거래소별 손익 없음(이전 관측) — 다음 관측부터 양쪽 포지션과 비용이 보입니다.
          </div>
        )}
        <RiskPanel risk={obs.risk} hedge={holding.hedgeStatus} />
        <HistoryPanel events={holding.events} cash={cash} />
      </div>
    </>
  );
}
