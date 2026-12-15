import { describe, it, expect } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import type { Box, BoxToday } from '@/lib/box/boxApi';
import type { CurrentPremium } from '@/lib/dashboard/premiumCardApi';
import { PremiumCardView } from './PremiumCard';

const OBSERVED = '2026-12-15T05:42:22.000Z';
const NOW = Date.parse(OBSERVED) + 2_000;

function premium(rate: number): CurrentPremium {
  return {
    symbol: 'BTC',
    premiumRate: rate,
    koreaPrice: 60297000,
    foreignPrice: 44429.15,
    foreignPriceInKrw: 59518899.9,
    fxRate: 1339.63625,
    observedAt: OBSERVED,
  };
}

const BOX: Box = {
  boxDate: '2026-12-15',
  windowFrom: '2026-11-14T15:00:00Z',
  windowTo: '2026-12-14T15:00:00Z',
  entry: { percentile: 0.3, value: 1.7183 },
  mid: { percentile: 0.5, value: 1.9723 },
  exit: { percentile: 0.8, value: 2.9266 },
  high: 7.9198,
  low: 0.7776,
  sampleCount: 42711,
  expectedCount: 43200,
  computedAt: '2026-12-15T00:47:36Z',
};

function today(rate: number, box: Box | null = BOX): BoxToday {
  return {
    boxDate: '2026-12-15',
    box,
    current: { rate, observedAt: OBSERVED, fresh: true },
    position: box == null ? null : { kind: 'WITHIN', percentile: 25 },
    distanceToEntry: null,
    distanceToExit: null,
  };
}

type ViewProps = Parameters<typeof PremiumCardView>[0];

function renderView(overrides: Partial<ViewProps> = {}) {
  const props: ViewProps = {
    premium: premium(1.58),
    premiumError: false,
    today: today(1.58),
    todayError: false,
    now: NOW,
    ...overrides,
  };
  return render(<PremiumCardView {...props} />);
}

describe('진입 대비', () => {
  it('진입 김프를 주면 "진입 x% 대비 ±y%p" 와 ▼진입 표식을 보인다', () => {
    renderView({ entryPremium: 1.3 });

    const line = screen.getByTestId('entry-comparison');
    expect(line).toHaveTextContent('진입 1.30% 대비 +0.28%p');
    expect(within(line).getByText('+0.28%p')).toHaveClass('text-up');
    expect(within(screen.getByTestId('box-gauge')).getByText('진입 1.30')).toBeInTheDocument();
  });

  it('현재가 진입보다 낮으면 음수 %p 를 하락 색으로', () => {
    renderView({ premium: premium(1.1), today: today(1.1), entryPremium: 1.3 });

    expect(within(screen.getByTestId('entry-comparison')).getByText('-0.20%p')).toHaveClass('text-down');
  });

  it('진입 김프가 없으면 대비 줄과 ▼진입이 없다', () => {
    renderView();

    expect(screen.queryByTestId('entry-comparison')).toBeNull();
    expect(screen.queryByText(/대비/)).toBeNull();
    expect(within(screen.getByTestId('box-gauge')).queryByText(/^진입 /)).toBeNull();
  });
});

describe('시세 상태', () => {
  it('10초 이내 시세는 실시간 점', () => {
    renderView();

    const status = screen.getByTestId('premium-status');
    expect(status).toHaveTextContent('실시간');
    expect(within(status).getByTestId('premium-status-dot')).toHaveClass('bg-status-ok');
  });

  it('10초 넘은 시세는 지연 점', () => {
    renderView({ now: Date.parse(OBSERVED) + 30_000 });

    const status = screen.getByTestId('premium-status');
    expect(status).toHaveTextContent('지연');
    expect(within(status).getByTestId('premium-status-dot')).toHaveClass('bg-status-warn');
  });

  it('갱신이 실패해도 마지막 김프를 두고 점만 갱신 실패로', () => {
    renderView({ premiumError: true });

    expect(screen.getByTestId('premium-rate')).toHaveTextContent('+1.58%');
    const status = screen.getByTestId('premium-status');
    expect(status).toHaveTextContent('갱신 실패');
    expect(within(status).getByTestId('premium-status-dot')).toHaveClass('bg-status-crit');
  });

  it('한 번도 못 받고 실패하면 — 와 불러올 수 없음', () => {
    renderView({ premium: null, premiumError: true });

    expect(screen.getByTestId('premium-rate')).toHaveTextContent('—');
    expect(screen.getByTestId('premium-status')).toHaveTextContent('불러올 수 없음');
  });
});

describe('카드 렌더', () => {
  it('제목 없이 큰 숫자·배지·막대·시세 한 줄을 보인다', () => {
    renderView();

    expect(screen.queryByText(/BTC 김프|현재 김프/)).toBeNull();
    expect(screen.getByTestId('premium-rate')).toHaveTextContent('+1.58%');
    expect(screen.getByTestId('premium-rate')).toHaveClass('text-up');
    expect(screen.getByTestId('position-badge')).toHaveTextContent('약 P25 · 진입 구간');
    expect(screen.getByTestId('market-line')).toHaveTextContent('빗썸 60,297,000 · 바이낸스 44,429.15 USDT · 환율 1,339.64');

    const gauge = screen.getByTestId('box-gauge');
    for (const label of ['P30 1.72', 'P50 1.97', 'P80 2.93', '현재 1.58']) {
      expect(within(gauge).getByText(label)).toBeInTheDocument();
    }
    expect(gauge).toHaveTextContent('진입선까지 +0.14%p');
    expect(gauge).toHaveTextContent('정리선까지 +1.35%p');
  });

  it('오늘 박스가 없으면 막대 대신 계산 시각 안내', () => {
    renderView({ today: today(1.58, null) });

    expect(screen.queryByTestId('box-gauge')).toBeNull();
    expect(screen.queryByTestId('position-badge')).toBeNull();
    expect(screen.getByText('오늘 박스 없음 · 00:05 계산')).toBeInTheDocument();
  });

  it('박스를 한 번도 못 받고 실패하면 불러오지 못함', () => {
    renderView({ today: null, todayError: true });

    expect(screen.queryByTestId('box-gauge')).toBeNull();
    expect(screen.getByText('박스를 불러오지 못함')).toBeInTheDocument();
  });

  it('시세가 아직 없으면 시세 한 줄이 없다', () => {
    renderView({ premium: null });

    expect(screen.queryByTestId('market-line')).toBeNull();
  });
});
