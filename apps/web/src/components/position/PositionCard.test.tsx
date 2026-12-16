import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { act, render, screen, within } from '@testing-library/react';
import { PositionCard, PositionCardView, type PositionCardViewProps } from './PositionCard';
import { ApiError } from '@/lib/api';
import { reportPnlAccess, resetPnlAccess } from '@/lib/pnl/usePnlAccess';
import {
  FIXTURE_OBSERVED_AT,
  FIXTURE_SUMMARY,
  flatLive,
  holdingLive,
} from '@/test/liveFixtures';
import type { AccountLive } from '@/lib/account/accountLiveApi';

const auth = vi.hoisted(() => ({
  user: null as { id: number; email: string; nickname: string } | null,
  loading: false,
}));
const api = vi.hoisted(() => ({ apiClient: vi.fn() }));

vi.mock('@/lib/auth', () => ({ useAuth: () => ({ user: auth.user, loading: auth.loading }) }));
vi.mock('@/lib/api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/lib/api')>()),
  apiClient: api.apiClient,
}));

const NOW = Date.parse(FIXTURE_OBSERVED_AT);

function renderView(props: Partial<PositionCardViewProps>) {
  return render(
    <PositionCardView live={null} liveError={false} summary={null} ownerKnown={false} now={NOW} {...props} />,
  );
}

/** "+10,425원" · "-48,441원" → 숫자 */
function krwNumber(text: string): number {
  return Number(text.replace(/[원,+]/g, ''));
}

function withObservation(live: AccountLive, patch: (o: NonNullable<NonNullable<AccountLive['holding']>['observation']>) => void) {
  patch(live.holding!.observation!);
  return live;
}

describe('보유 중', () => {
  it('순손익·%·관측 시각·거래통계 링크·보유 기간·강제청산·헤지를 보이고 제목이 없다', () => {
    renderView({ live: holdingLive() });

    expect(screen.getByTestId('net-krw')).toHaveTextContent('+37,722원');
    expect(screen.getByTestId('net-krw')).toHaveClass('text-up');
    expect(screen.getByTestId('net-percent')).toHaveTextContent('+0.14%');
    expect(screen.getByTestId('card-right')).toHaveTextContent('02:17:48');
    expect(screen.getByTestId('card-right')).toHaveTextContent('거래통계 ›');
    const meta = screen.getByTestId('position-meta');
    expect(meta).toHaveTextContent('보유 1시간 5분');
    expect(meta).toHaveTextContent('강제청산 0.0%');
    expect(meta).toHaveTextContent('헤지 정상');
    expect(screen.getByRole('link')).toHaveAttribute('href', '/stats');
    expect(screen.queryByText('내 포지션')).toBeNull();
    expect(screen.getAllByTestId('leg-value').map((e) => e.textContent)).toEqual(['+10,425원', '+75,738원', '-48,441원']);
  });

  it('카드 숫자 합: 빗썸+바이낸스+비용 = 순손익', () => {
    renderView({ live: holdingLive() });

    const legs = screen.getAllByTestId('leg-value').map((e) => krwNumber(e.textContent ?? ''));
    const labels = within(screen.getByTestId('leg-bars')).getAllByTestId('leg-label').map((e) => e.textContent);
    expect(labels).toEqual(['빗썸', '바이낸스', '비용']);
    expect(legs).toHaveLength(3);
    expect(legs.reduce((a, b) => a + b, 0)).toBe(krwNumber(screen.getByTestId('net-krw').textContent ?? ''));
  });

  it('관측이 없으면(헤지 전) "관측 대기" 이고 막대가 없다', () => {
    const live = holdingLive();
    live.holding!.observation = null;
    renderView({ live });

    expect(screen.getByTestId('net-krw')).toHaveTextContent('관측 대기');
    expect(screen.getByTestId('position-meta')).toHaveTextContent('보유 1시간 5분');
    expect(screen.queryByTestId('leg-bars')).toBeNull();
  });

  it('분해가 없으면(V34 이전 관측) 막대 대신 "거래소별 손익 없음"', () => {
    renderView({ live: withObservation(holdingLive(), (o) => (o.breakdown = null)) });

    expect(screen.getByTestId('net-krw')).toHaveTextContent('+37,722원');
    expect(screen.queryByTestId('leg-bars')).toBeNull();
    expect(screen.getByText('거래소별 손익 없음')).toBeTruthy();
  });

  it('위험 정보가 없으면(수동 모드) 강제청산 "—"', () => {
    renderView({ live: withObservation(holdingLive(), (o) => (o.risk = null)) });

    expect(screen.getByTestId('position-meta')).toHaveTextContent('강제청산 —');
  });

  it('순손익이 음수면 text-down', () => {
    renderView({ live: withObservation(holdingLive(), (o) => (o.netKrw = -1200)) });

    expect(screen.getByTestId('net-krw')).toHaveTextContent('-1,200원');
    expect(screen.getByTestId('net-krw')).toHaveClass('text-down');
  });
});

describe('보유 없음', () => {
  it('누적 확정·시드 대비·마지막 정리 날짜와 마지막 정리 막대를 보인다', () => {
    renderView({ live: flatLive(), summary: FIXTURE_SUMMARY });

    expect(screen.getByTestId('net-krw')).toHaveTextContent('보유 없음');
    const meta = screen.getByTestId('position-meta');
    expect(meta).toHaveTextContent('누적 확정 +605,793원');
    expect(meta).toHaveTextContent('+1.71%');
    expect(meta).toHaveTextContent('마지막 정리 11/14');
    expect(screen.getByText('마지막 정리 확정 손익')).toBeTruthy();
    expect(screen.getAllByTestId('leg-value').map((e) => e.textContent)).toEqual(['-512,300원', '+963,820원', '-58,137원']);
    expect(screen.getByRole('link')).toHaveAttribute('href', '/stats');
  });

  it('마지막 정리 막대 세 값의 합 = 마지막 정리 확정 손익', () => {
    const live = flatLive();
    renderView({ live, summary: FIXTURE_SUMMARY });

    const sum = screen.getAllByTestId('leg-value').reduce((a, e) => a + krwNumber(e.textContent ?? ''), 0);
    expect(sum).toBe(live.flat!.lastClosed!.totalKrw);
  });

  it('장부가 수동이면 막대 대신 "마지막 정리 손익 수동"', () => {
    const live = flatLive();
    Object.assign(live.flat!.lastClosed!, { ledgerState: 'MANUAL', koreaKrw: null, foreignKrw: null, costKrw: null, totalKrw: null });
    renderView({ live, summary: FIXTURE_SUMMARY });

    expect(screen.getByText('마지막 정리 손익 수동')).toBeTruthy();
    expect(screen.queryByTestId('leg-bars')).toBeNull();
  });

  it('모르는 장부 상태(서버가 새로 내린 값)는 빈칸 대신 값 그대로 보인다', () => {
    const live = flatLive();
    Object.assign(live.flat!.lastClosed!, { ledgerState: 'REVIEWING', koreaKrw: null, foreignKrw: null, costKrw: null, totalKrw: null });
    renderView({ live, summary: FIXTURE_SUMMARY });

    expect(screen.getByText('마지막 정리 손익 REVIEWING')).toBeTruthy();
  });

  it('summary 가 없으면 누적 문구가 없고, 시드 미설정이면 % 가 없다', () => {
    const { unmount } = renderView({ live: flatLive(), summary: null });
    expect(screen.getByTestId('position-meta')).not.toHaveTextContent('누적 확정');
    expect(screen.getByTestId('position-meta')).toHaveTextContent('마지막 정리 11/14');
    unmount();

    renderView({ live: flatLive(), summary: { ...FIXTURE_SUMMARY, returnPercent: null, seedKrw: null } });
    expect(screen.getByTestId('position-meta')).toHaveTextContent('누적 확정 +605,793원');
    expect(screen.getByTestId('position-meta')).not.toHaveTextContent('%');
  });

  it('정리 기록이 없으면 "정리 기록 없음" 이고 막대가 없다', () => {
    const live = flatLive();
    live.flat!.lastClosed = null;
    renderView({ live, summary: FIXTURE_SUMMARY });

    expect(screen.getByTestId('position-meta')).toHaveTextContent('정리 기록 없음');
    expect(screen.queryByTestId('leg-bars')).toBeNull();
  });
});

describe('카드 상태', () => {
  const USER = { id: 7, email: 'o@x.y', nickname: 'o' };

  function routeApi(handlers: { live: () => Promise<unknown>; summary?: () => Promise<unknown> }) {
    api.apiClient.mockImplementation((path: string) => {
      if (path === '/account-pnl/live') return handlers.live();
      if (path === '/account-pnl/summary') return (handlers.summary ?? (() => Promise.resolve(FIXTURE_SUMMARY)))();
      return Promise.reject(new Error(`unexpected ${path}`));
    });
  }

  function calls(path: string): number {
    return api.apiClient.mock.calls.filter(([p]) => p === path).length;
  }

  async function flush(ms = 0) {
    await act(async () => {
      await vi.advanceTimersByTimeAsync(ms);
    });
  }

  beforeEach(() => {
    vi.useFakeTimers({ now: NOW });
    auth.user = null;
    auth.loading = false;
    api.apiClient.mockReset();
    resetPnlAccess();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('비로그인이면 아무것도 그리지 않고 API 를 부르지 않는다', async () => {
    const { container } = render(<PositionCard />);
    await flush(100);
    expect(container).toBeEmptyDOMElement();
    expect(api.apiClient).not.toHaveBeenCalled();
  });

  it('owner 가 아니면(404) 아무것도 그리지 않는다', async () => {
    auth.user = USER;
    routeApi({ live: () => Promise.reject(new ApiError(404, 'ACCOUNT_PNL_NOT_FOUND', 'not found')) });
    const { container } = render(<PositionCard />);
    await flush(100);
    expect(container).toBeEmptyDOMElement();
    // 404 가 확정되면 더 부르지 않는다
    await flush(180_000);
    expect(calls('/account-pnl/live')).toBe(1);
  });

  it('관측이 지연이면 "지연" 을 보인다', async () => {
    auth.user = USER;
    routeApi({ live: () => Promise.resolve(holdingLive({ stale: true })) });
    render(<PositionCard />);
    await flush(100);
    expect(screen.getByTestId('card-right')).toHaveTextContent('지연');
  });

  it('owner 로 알려진 상태에서 첫 조회가 실패하면 "내 포지션을 불러오지 못함"', async () => {
    auth.user = USER;
    reportPnlAccess(USER.id, 'owner');
    routeApi({ live: () => Promise.reject(new ApiError(500, 'INTERNAL', 'boom')) });
    render(<PositionCard />);
    await flush(100);
    expect(screen.getByText('내 포지션을 불러오지 못함')).toBeTruthy();
  });

  it('owner 인지 모르는 상태에서 첫 조회가 실패하면 그리지 않는다', async () => {
    auth.user = USER;
    routeApi({
      live: () => Promise.reject(new ApiError(500, 'INTERNAL', 'boom')),
      summary: () => Promise.reject(new ApiError(500, 'INTERNAL', 'boom')),
    });
    const { container } = render(<PositionCard />);
    await flush(100);
    expect(container).toBeEmptyDOMElement();
  });

  it('성공 뒤 다음 조회가 실패하면 "갱신 실패" 와 마지막 순손익을 보인다 — 주기 60초', async () => {
    auth.user = USER;
    let fail = false;
    routeApi({ live: () => (fail ? Promise.reject(new ApiError(500, 'INTERNAL', 'boom')) : Promise.resolve(holdingLive())) });
    render(<PositionCard />);
    await flush(100);
    expect(screen.getByTestId('net-krw')).toHaveTextContent('+37,722원');
    expect(calls('/account-pnl/live')).toBe(1);

    fail = true;
    await flush(59_000);
    expect(calls('/account-pnl/live')).toBe(1);
    await flush(1_000);
    expect(calls('/account-pnl/live')).toBe(2);
    expect(screen.getByTestId('card-right')).toHaveTextContent('갱신 실패');
    expect(screen.getByTestId('net-krw')).toHaveTextContent('+37,722원');
  });

  it('보유 없음이면 summary 를 부르고, 보유 중이면 부르지 않는다', async () => {
    auth.user = USER;
    reportPnlAccess(USER.id, 'owner');
    routeApi({ live: () => Promise.resolve(holdingLive()) });
    const first = render(<PositionCard />);
    await flush(100);
    expect(calls('/account-pnl/summary')).toBe(0);
    first.unmount();

    api.apiClient.mockReset();
    routeApi({ live: () => Promise.resolve(flatLive()) });
    render(<PositionCard />);
    await flush(100);
    expect(calls('/account-pnl/summary')).toBe(1);
    expect(screen.getByTestId('position-meta')).toHaveTextContent('누적 확정 +605,793원');
  });
});
