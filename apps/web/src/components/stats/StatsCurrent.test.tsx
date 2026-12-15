import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { act, render, screen, within } from '@testing-library/react';
import { signedUsdt, StatsCurrent } from './StatsCurrent';
import { ApiError } from '@/lib/api';
import { resetPnlAccess } from '@/lib/pnl/usePnlAccess';
import { FIXTURE_OBSERVED_AT, FIXTURE_SERIES, flatLive, holdingLive } from '@/lib/account/liveFixtures';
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
// jsdom 에는 canvas 가 없다. 차트 자체는 화면 상태 검증 범위 밖이다.
vi.mock('./NetPnlChart', () => ({
  NET_PNL_CHART_HEIGHT: 180,
  NetPnlChart: ({ points }: { points: unknown[] }) => <div data-testid="net-pnl-chart">{points.length}</div>,
}));

const USER = { id: 7, email: 'o@x.y', nickname: 'o' };

function routeApi(handlers: { live: () => Promise<unknown>; series?: () => Promise<unknown> }) {
  api.apiClient.mockImplementation((path: string) => {
    if (path === '/account-pnl/live') return handlers.live();
    if (path === '/account-pnl/live/series') return (handlers.series ?? (() => Promise.resolve(FIXTURE_SERIES)))();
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

function panel(title: string): HTMLElement {
  return screen.getByRole('region', { name: title });
}

async function renderWith(live: AccountLive) {
  auth.user = USER;
  routeApi({ live: () => Promise.resolve(live) });
  render(<StatsCurrent />);
  await flush(100);
}

beforeEach(() => {
  vi.useFakeTimers({ now: Date.parse(FIXTURE_OBSERVED_AT) + 30_000 });
  auth.user = null;
  auth.loading = false;
  api.apiClient.mockReset();
  resetPnlAccess();
});

afterEach(() => {
  vi.useRealTimers();
});

describe('접근과 실패', () => {
  it('비로그인이면 로그인 안내만 보이고 API 를 부르지 않는다', async () => {
    render(<StatsCurrent />);
    await flush(100);
    expect(screen.getByText(/로그인이 필요/)).toBeTruthy();
    expect(screen.getByRole('link', { name: '로그인' })).toHaveAttribute('href', '/login');
    expect(api.apiClient).not.toHaveBeenCalled();
  });

  it('owner 가 아니면(404) "볼 수 없는 화면입니다" 만 보이고 금액·표가 없다', async () => {
    auth.user = USER;
    routeApi({ live: () => Promise.reject(new ApiError(404, 'ACCOUNT_PNL_NOT_FOUND', 'not found')) });
    render(<StatsCurrent />);
    await flush(100);
    expect(screen.getByText('볼 수 없는 화면입니다')).toBeTruthy();
    expect(screen.queryByText(/원$/)).toBeNull();
    expect(screen.queryByRole('table')).toBeNull();
    expect(calls('/account-pnl/live/series')).toBe(0);
    // 404 가 확정되면 더 부르지 않는다
    await flush(180_000);
    expect(calls('/account-pnl/live')).toBe(1);
  });

  it('첫 조회가 실패하면 "불러올 수 없습니다"', async () => {
    auth.user = USER;
    routeApi({ live: () => Promise.reject(new ApiError(500, 'INTERNAL', 'boom')) });
    render(<StatsCurrent />);
    await flush(100);
    expect(screen.getByText(/불러올 수 없습니다/)).toBeTruthy();
  });
});

describe('보유 중', () => {
  it('패널 다섯 개와 정리 기준 김프를 보인다', async () => {
    await renderWith(holdingLive());

    for (const title of ['순손익 추이', '양쪽 포지션', '비용 반영', '바이낸스 위험', '변경 이력 · 잔고']) {
      expect(panel(title)).toBeTruthy();
    }
    expect(screen.getByTestId('exit-premium')).toHaveTextContent('호가창 정리 기준 김프 진입 1.30% → 현재 1.62% (+0.32%p)');
    expect(screen.getByTestId('live-status')).toHaveTextContent('실시간');
    expect(screen.getByTestId('status-line')).toHaveTextContent('관측 12/15 02:17:48');
    expect(screen.getByTestId('status-line')).toHaveTextContent('60초 갱신');
  });

  it('추이는 series 점으로 그리고 점 수와 간격을 보인다', async () => {
    await renderWith(holdingLive());

    expect(screen.getByTestId('net-pnl-chart')).toHaveTextContent('58');
    expect(within(panel('순손익 추이')).getByText('58점 · 1분 간격')).toBeTruthy();
  });

  it('양쪽 포지션 표', async () => {
    await renderWith(holdingLive());

    const rows = within(panel('양쪽 포지션')).getAllByRole('row');
    const korea = rows.find((r) => r.textContent?.includes('빗썸 현물'))!;
    const foreign = rows.find((r) => r.textContent?.includes('바이낸스 숏'))!;
    expect(within(korea).getAllByRole('cell').map((c) => c.textContent)).toEqual([
      '빗썸 현물',
      '0.441',
      '61,510,000',
      '61,533,641',
      '+10,425원',
    ]);
    expect(within(foreign).getAllByRole('cell').map((c) => c.textContent)).toEqual([
      '바이낸스 숏',
      '-0.441',
      '45,614.6',
      '45,485.56',
      '+75,738원+56.91 USDT',
    ]);
  });

  it('비용 반영: gross·수수료(−)·펀딩·순손익, 미확보', async () => {
    const live = holdingLive();
    await renderWith(live);
    const costs = panel('비용 반영');
    expect(within(costs).getByTestId('cost-gross')).toHaveTextContent('+86,163');
    expect(within(costs).getByTestId('cost-entry')).toHaveTextContent('-10,852 / -13,386');
    expect(within(costs).getByTestId('cost-exit')).toHaveTextContent('-10,852 / -13,351');
    expect(within(costs).getByTestId('cost-funding')).toHaveTextContent('0');
    expect(within(costs).getByTestId('cost-net')).toHaveTextContent('+37,722');
  });

  it('진입 수수료·펀딩을 못 구했으면 "미확보"', async () => {
    const live = holdingLive();
    Object.assign(live.holding!.observation!.breakdown!.costs, {
      foreignEntryFeeKrw: null,
      foreignEntryFeeUnrecovered: true,
      fundingKrw: null,
      fundingUnrecovered: true,
    });
    await renderWith(live);
    expect(screen.getByTestId('cost-entry')).toHaveTextContent('-10,852 / 미확보');
    expect(screen.getByTestId('cost-funding')).toHaveTextContent('미확보');
  });

  it('바이낸스 위험', async () => {
    await renderWith(holdingLive());
    const risk = panel('바이낸스 위험');
    expect(within(risk).getByTestId('risk-leverage')).toHaveTextContent('3배 · 격리');
    expect(within(risk).getByTestId('risk-mark')).toHaveTextContent('45,490.57');
    expect(within(risk).getByTestId('risk-liquidation')).toHaveTextContent('60,554.44');
    expect(within(risk).getByTestId('risk-progress')).toHaveTextContent('0.0% (다음 알림 50%)');
    expect(within(risk).getByTestId('risk-margin')).toHaveTextContent('6,750.00 · 80.20 USDT');
    expect(within(risk).getByTestId('risk-hedge')).toHaveTextContent('정상');
  });

  it('마지막 알림 단계를 넘으면 "마지막 단계 지남"', async () => {
    const live = holdingLive();
    Object.assign(live.holding!.observation!.risk!, { liquidationProgressPercent: 96.2, nextAlertLevel: null });
    await renderWith(live);
    expect(screen.getByTestId('risk-progress')).toHaveTextContent('96.2% (마지막 단계 지남)');
  });

  it('위험 정보가 없으면(수동 모드) "바이낸스 위험 정보 없음"', async () => {
    const live = holdingLive();
    live.holding!.observation!.risk = null;
    await renderWith(live);
    expect(within(panel('바이낸스 위험')).getByText(/바이낸스 위험 정보 없음/)).toBeTruthy();
  });

  it('변경 이력은 최신순, 잔고 한 줄', async () => {
    await renderWith(holdingLive());
    const history = panel('변경 이력 · 잔고');
    const rows = within(history).getAllByRole('row');
    expect(rows[0]).toHaveTextContent('늘림');
    expect(rows[0]).toHaveTextContent('빗썸 0.441 · 바이낸스 -0.441');
    expect(rows[1]).toHaveTextContent('진입');
    expect(rows[1]).toHaveTextContent('빗썸 0.44099');
    expect(within(history).getByTestId('cash-line')).toHaveTextContent(
      '잔고 · 빗썸 122,986원 · 바이낸스 가용 25.65 USDT · USDT 1,353원',
    );
  });

  it('관측이 지연이면 "지연"', async () => {
    await renderWith(holdingLive({ stale: true }));
    expect(screen.getByTestId('live-status')).toHaveTextContent('지연');
  });

  it('관측이 아직 없으면(헤지 전) 안내와 변경 이력만', async () => {
    const live = holdingLive();
    live.holding!.observation = null;
    await renderWith(live);
    expect(screen.getByText(/아직 관측이 없습니다/)).toBeTruthy();
    expect(panel('변경 이력 · 잔고')).toBeTruthy();
    expect(screen.queryByRole('region', { name: '비용 반영' })).toBeNull();
  });

  it('분해가 없으면(이전 관측) 양쪽 포지션·비용 반영 대신 안내', async () => {
    const live = holdingLive();
    live.holding!.observation!.breakdown = null;
    await renderWith(live);
    expect(screen.getByText(/거래소별 손익 없음/)).toBeTruthy();
    expect(screen.queryByRole('region', { name: '비용 반영' })).toBeNull();
    expect(panel('바이낸스 위험')).toBeTruthy();
  });

  it('series 만 실패하면 차트 자리에 "추이를 불러오지 못함"', async () => {
    auth.user = USER;
    routeApi({ live: () => Promise.resolve(holdingLive()), series: () => Promise.reject(new ApiError(500, 'X', 'x')) });
    render(<StatsCurrent />);
    await flush(100);
    expect(within(panel('순손익 추이')).getByText('추이를 불러오지 못함')).toBeTruthy();
  });

  it('series 의 episodeId 가 표시 중인 건과 다르면 그리지 않는다(로딩)', async () => {
    auth.user = USER;
    routeApi({ live: () => Promise.resolve(holdingLive()), series: () => Promise.resolve({ ...FIXTURE_SERIES, episodeId: 99 }) });
    render(<StatsCurrent />);
    await flush(100);
    expect(screen.queryByTestId('net-pnl-chart')).toBeNull();
    expect(screen.getByTestId('chart-panel-skeleton')).toBeTruthy();
  });

  it('포지션이 바뀌면(episodeId) 이전 추이를 비우고 새 건의 추이를 읽는다', async () => {
    auth.user = USER;
    let episode = 3;
    let seriesResolve: ((v: unknown) => void) | null = null;
    routeApi({
      live: () => {
        const live = holdingLive();
        live.holding!.episodeId = episode;
        return Promise.resolve(live);
      },
      series: () =>
        episode === 3
          ? Promise.resolve(FIXTURE_SERIES)
          : new Promise((resolve) => {
              seriesResolve = resolve;
            }),
    });
    render(<StatsCurrent />);
    await flush(100);
    expect(screen.getByTestId('net-pnl-chart')).toHaveTextContent('58');

    episode = 4;
    await flush(60_000);
    expect(screen.queryByTestId('net-pnl-chart')).toBeNull();
    expect(calls('/account-pnl/live/series')).toBe(3);
    await act(async () => {
      seriesResolve?.({ ...FIXTURE_SERIES, episodeId: 4, points: FIXTURE_SERIES.points.slice(0, 5) });
    });
    expect(screen.getByTestId('net-pnl-chart')).toHaveTextContent('5');
  });

  it('추이 갱신만 실패하면 마지막 추이를 두고 "추이 갱신 실패" 를 보인다', async () => {
    auth.user = USER;
    let fail = false;
    routeApi({
      live: () => Promise.resolve(holdingLive()),
      series: () => (fail ? Promise.reject(new ApiError(500, 'X', 'x')) : Promise.resolve(FIXTURE_SERIES)),
    });
    render(<StatsCurrent />);
    await flush(100);
    fail = true;
    await flush(60_000);
    expect(screen.getByTestId('net-pnl-chart')).toHaveTextContent('58');
    expect(within(panel('순손익 추이')).getByText(/추이 갱신 실패/)).toBeTruthy();
  });

  it('60초마다 /live 와 /live/series 를 다시 읽고, 실패하면 "갱신 실패" 와 마지막 값을 보인다', async () => {
    auth.user = USER;
    let fail = false;
    routeApi({ live: () => (fail ? Promise.reject(new ApiError(500, 'X', 'x')) : Promise.resolve(holdingLive())) });
    render(<StatsCurrent />);
    await flush(100);
    expect(calls('/account-pnl/live')).toBe(1);
    expect(calls('/account-pnl/live/series')).toBe(1);

    fail = true;
    await flush(59_000);
    expect(calls('/account-pnl/live')).toBe(1);
    await flush(1_000);
    expect(calls('/account-pnl/live')).toBe(2);
    expect(calls('/account-pnl/live/series')).toBe(2);
    expect(screen.getByTestId('live-status')).toHaveTextContent('갱신 실패');
    expect(screen.getByTestId('cost-net')).toHaveTextContent('+37,722');
  });
});

describe('보유 없음', () => {
  it('"보유 없음" 과 마지막 정리 요약, 다시 들어갈 때 김프 차이, 잔고를 보이고 series 를 부르지 않는다', async () => {
    await renderWith(flatLive());

    expect(screen.getByText('보유 없음')).toBeTruthy();
    const last = panel('마지막 정리');
    expect(within(last).getByTestId('last-period')).toHaveTextContent('11/13 10:00 ~ 11/14 11:30');
    expect(within(last).getByText('확정')).toBeTruthy();
    expect(within(last).getByTestId('last-korea')).toHaveTextContent('-512,300원');
    expect(within(last).getByTestId('last-foreign')).toHaveTextContent('+963,820원');
    expect(within(last).getByTestId('last-cost')).toHaveTextContent('-58,137원');
    expect(within(last).getByTestId('last-total')).toHaveTextContent('+393,383원');
    expect(screen.getByTestId('reentry-premium')).toHaveTextContent('지금 다시 들어가면 김프 차이 +0.28%p (진입 1.30% → 현재 1.58%)');
    expect(screen.getByTestId('cash-line')).toHaveTextContent('빗썸 122,986원');
    expect(calls('/account-pnl/live/series')).toBe(0);
  });

  it('정리 기록이 없으면 "정리 기록 없음"', async () => {
    const live = flatLive();
    live.flat!.lastClosed = null;
    await renderWith(live);
    expect(screen.getByText('정리 기록 없음')).toBeTruthy();
  });

  it('확정 전이면 금액이 "—"', async () => {
    const live = flatLive();
    Object.assign(live.flat!.lastClosed!, { ledgerState: 'PENDING', koreaKrw: null, foreignKrw: null, costKrw: null, totalKrw: null });
    await renderWith(live);
    expect(screen.getByTestId('last-total')).toHaveTextContent('—');
    expect(within(panel('마지막 정리')).getByText('미확정')).toBeTruthy();
  });
});

describe('USDT 표기', () => {
  it('signedUsdt: 반올림해 0 이면 부호 없음, 천 단위', () => {
    expect(signedUsdt(56.91)).toBe('+56.91 USDT');
    expect(signedUsdt(-2.85)).toBe('-2.85 USDT');
    expect(signedUsdt(-0.004)).toBe('0.00 USDT');
    expect(signedUsdt(1234.5)).toBe('+1,234.50 USDT');
  });
});
