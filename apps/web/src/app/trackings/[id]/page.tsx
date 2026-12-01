'use client';

import { useState } from 'react';
import { useRouter, useParams } from 'next/navigation';
import Link from 'next/link';
import { useAuth } from '@/lib/auth';
import { apiClient, ApiError } from '@/lib/api';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { useTracking, useGrossPnl } from '@/hooks/useTrackings';
import { TrackingStatusBadge } from '@/components/TrackingList';
import { cn } from '@/lib/utils';
import {
  formatKrw,
  formatSignedPercent,
  formatSignedPercentPoint,
  toneOf,
  TONE_TEXT_CLASS,
} from '@/lib/format';
import {
  NonOrderNotice,
  GrossPnlFootnote,
  DenominatorLabel,
  LeverageFootnote,
  PremiumDirectionNote,
  PriceBasisBadge,
  ConfirmUnavailableNotice,
  UnknownClosedAtNotice,
} from '@/components/TrackingNotices';

const formatSignedKrw = (n: number) => `${n > 0 ? '+' : ''}${formatKrw(n)}`;
const formatDateTime = (iso: string) => new Date(iso).toLocaleString('ko-KR');

/** 라벨·값 한 줄. 값은 숫자 표기(font-mono tabular-nums)로 오른쪽 정렬한다 — design D22 */
function Row({ label, children, className }: { label: string; children: React.ReactNode; className?: string }) {
  return (
    <div className="flex h-9 items-center justify-between gap-4 border-b last:border-0">
      <span className="text-muted-foreground">{label}</span>
      <span className={cn('text-right font-mono tabular-nums', className)}>{children}</span>
    </div>
  );
}

const PAGE = 'mx-auto max-w-6xl px-4 py-4';

export default function TrackingDetailPage() {
  const { user, loading: authLoading } = useAuth();
  const router = useRouter();
  const params = useParams();
  const id = params.id as string;

  const { tracking, loading, error: loadError } = useTracking(id, user?.id ?? null);
  // 로그아웃하면 status 를 null 로 넘겨 손익 폴링을 멈춘다.
  const pnl = useGrossPnl(id, user ? (tracking?.status ?? null) : null);
  const [closing, setClosing] = useState(false);
  const [actionError, setActionError] = useState('');

  const handleClose = async () => {
    if (!confirm('이 기록을 종료하시겠습니까? 종료 시점 시세가 확정 저장되며 실제 주문은 발생하지 않습니다.')) return;
    setClosing(true);
    try {
      await apiClient(`/trackings/${id}/archive`, { method: 'POST' });
      router.push('/trackings');
    } catch (err) {
      if (err instanceof ApiError) {
        setActionError(err.message || '기록 종료에 실패했습니다.');
      } else {
        setActionError('기록 종료에 실패했습니다.');
      }
      setClosing(false);
    }
  };

  if (authLoading) {
    return (
      <div className={PAGE}>
        <p className="text-center text-muted-foreground">로딩 중...</p>
      </div>
    );
  }

  if (!user) {
    return (
      <div className={PAGE}>
        <Card>
          <CardContent className="py-12 text-center">
            <p className="mb-4 text-muted-foreground">
              포지션 기록 상세를 보려면 로그인이 필요합니다.
            </p>
            <Button asChild>
              <Link href="/login">로그인</Link>
            </Button>
          </CardContent>
        </Card>
      </div>
    );
  }

  if (loading) {
    return (
      <div className={PAGE}>
        <p className="text-center text-muted-foreground">로딩 중...</p>
      </div>
    );
  }

  if (loadError && !tracking) {
    return (
      <div className={PAGE}>
        <Card>
          <CardContent className="py-12 text-center">
            <p role="alert" className="mb-4 text-destructive">
              {loadError}
            </p>
            <Button variant="outline" asChild>
              <Link href="/trackings">목록으로 돌아가기</Link>
            </Button>
          </CardContent>
        </Card>
      </div>
    );
  }

  if (!tracking) return null;

  // 손익 색은 총 gross 손익의 부호: 이익 --up(빨강), 손실 --down(파랑) — design D22
  const pnlTone = pnl ? toneOf(pnl.totalGrossPnlKrw) : 'neutral';

  return (
    <div className={cn(PAGE, 'space-y-3')}>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <h1 className="text-lg font-semibold">
            포지션 기록 상세 <span className="font-mono">{tracking.symbol}</span>
          </h1>
          <TrackingStatusBadge status={tracking.status} />
        </div>
        <Button variant="outline" size="sm" asChild>
          <Link href="/trackings">목록으로</Link>
        </Button>
      </div>
      <NonOrderNotice />

      <div className="grid gap-3 md:grid-cols-3">
        <Card>
          <CardHeader>
            <CardTitle>한국 (롱)</CardTitle>
          </CardHeader>
          <CardContent className="text-sm">
            <Row label="거래소" className="font-sans font-medium">
              {tracking.koreaExchange}
            </Row>
            <Row label="수량">{tracking.koreaQuantity}</Row>
            <Row label="진입가">{formatKrw(tracking.koreaEntryPrice)} KRW</Row>
          </CardContent>
        </Card>
        <Card>
          <CardHeader>
            <CardTitle>해외 (숏)</CardTitle>
          </CardHeader>
          <CardContent className="text-sm">
            <Row label="거래소" className="font-sans font-medium">
              {tracking.foreignExchange}
            </Row>
            <Row label="수량">{tracking.foreignQuantity}</Row>
            <Row label="진입가">
              {tracking.foreignEntryPrice.toLocaleString('en-US', {
                maximumFractionDigits: 2,
              })}{' '}
              USD
            </Row>
            <Row label="레버리지">{tracking.foreignLeverage}x</Row>
            <div className="pt-2">
              <LeverageFootnote />
            </div>
          </CardContent>
        </Card>
        <Card>
          <CardHeader>
            <CardTitle>진입</CardTitle>
          </CardHeader>
          <CardContent className="text-sm">
            <Row label="진입 환율">
              {tracking.entryFxRate.toLocaleString('ko-KR', {
                minimumFractionDigits: 2,
                maximumFractionDigits: 2,
              })}{' '}
              KRW/USD
            </Row>
            <Row label="진입 프리미엄율" className={TONE_TEXT_CLASS[toneOf(tracking.entryPremiumRate)]}>
              {formatSignedPercent(tracking.entryPremiumRate)}
            </Row>
            <Row label="관측 시각">{formatDateTime(tracking.entryObservedAt)}</Row>
            <Row label="종료 시각">
              {tracking.status === 'ARCHIVED'
                ? tracking.closedAt
                  ? formatDateTime(tracking.closedAt)
                  : <UnknownClosedAtNotice />
                : '-'}
            </Row>
          </CardContent>
        </Card>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>gross 손익</CardTitle>
          <GrossPnlFootnote />
        </CardHeader>
        <CardContent>
          {pnl ? (
            <div className="space-y-4">
              <div className="flex flex-wrap items-end justify-between gap-4 border-b pb-4">
                <div className="space-y-1">
                  <p className="text-xs text-muted-foreground">
                    총 gross 손익 (KRW) <PriceBasisBadge priceBasis={pnl.priceBasis} observedAt={pnl.observedAt} />
                  </p>
                  <p className={cn('font-mono text-3xl font-semibold tabular-nums', TONE_TEXT_CLASS[pnlTone])}>
                    {formatSignedKrw(pnl.totalGrossPnlKrw)}원
                  </p>
                  <p className={cn('font-mono text-base tabular-nums', TONE_TEXT_CLASS[pnlTone])}>
                    {formatSignedPercent(pnl.grossPnlPercentOfKoreaNotional)} <DenominatorLabel />
                  </p>
                </div>
                <div className="space-y-1 text-right">
                  <p className="text-xs text-muted-foreground">
                    프리미엄 차이{' '}
                    <span className={cn('font-mono tabular-nums', TONE_TEXT_CLASS[pnlTone])}>
                      {formatSignedPercentPoint(pnl.premiumRateDelta)}
                    </span>
                  </p>
                  <PremiumDirectionNote />
                </div>
              </div>
              <div className="grid gap-x-8 text-sm md:grid-cols-2">
                <div>
                  <Row label="한국 PnL" className={TONE_TEXT_CLASS[toneOf(pnl.koreaLegGrossPnlKrw)]}>
                    {formatSignedKrw(pnl.koreaLegGrossPnlKrw)}원
                  </Row>
                  <Row label="해외 PnL (KRW 환산)" className={TONE_TEXT_CLASS[toneOf(pnl.foreignLegGrossPnlKrw)]}>
                    {formatSignedKrw(pnl.foreignLegGrossPnlKrw)}원
                  </Row>
                </div>
                <div>
                  <Row label="진입 프리미엄" className={TONE_TEXT_CLASS[toneOf(pnl.entryPremiumRate)]}>
                    {formatSignedPercent(pnl.entryPremiumRate)}
                  </Row>
                  <Row label="현재 프리미엄" className={TONE_TEXT_CLASS[pnlTone]}>
                    {formatSignedPercent(pnl.referencePremiumRate)}
                  </Row>
                </div>
              </div>
              <p className="font-mono text-xs text-muted-foreground tabular-nums">
                계산 시각: {formatDateTime(pnl.calculatedAt)}
              </p>
            </div>
          ) : (
            <ConfirmUnavailableNotice />
          )}
        </CardContent>
      </Card>

      {actionError && (
        <p role="alert" className="text-sm text-destructive">
          {actionError}
        </p>
      )}

      {tracking.status === 'ACTIVE' && (
        <Button
          variant="destructive"
          className="w-full"
          onClick={handleClose}
          disabled={closing}
        >
          {closing ? '종료 중...' : '기록 종료'}
        </Button>
      )}
    </div>
  );
}
