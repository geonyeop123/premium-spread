import type { AccountLive, AccountLiveSeries } from '@/lib/account/accountLiveApi';
import type { PnlSummary } from '@/lib/pnl/pnlApi';

/**
 * 테스트와 화면 확인용 응답 예시. 숫자는 시안(`mockups/dashboard.html`·`stats.html`) 값이다 —
 * 빗썸 10,425 + 바이낸스 75,738 + 비용 −48,441 = 순손익 37,722, 마지막 정리 −512,300 + 963,820 − 58,137 = 393,383.
 * 앱 코드는 이 파일을 import 하지 않는다.
 */

/** 관측 시각 KST 02:17:48, 진입 65분 전 */
export const FIXTURE_OBSERVED_AT = '2026-12-14T17:17:48Z';
export const FIXTURE_OPENED_AT = '2026-12-14T16:12:48Z';

export function holdingLive(overrides: { stale?: boolean } = {}): AccountLive {
  return {
    state: 'HOLDING',
    asOf: '2026-12-14T17:18:00Z',
    cash: { bithumbKrwBalance: 122986, binanceAvailableUsdt: 25.65, bithumbUsdtPriceKrw: 1353, observedAt: FIXTURE_OBSERVED_AT },
    holding: {
      episodeId: 3,
      openedAt: FIXTURE_OPENED_AT,
      hedgeStatus: 'HEDGED',
      observation: {
        observedAt: FIXTURE_OBSERVED_AT,
        stale: overrides.stale ?? false,
        netKrw: 37722,
        netPercent: 0.14,
        fxRate: 1330.84,
        premium: { entryPercent: 1.3, currentPercent: 1.62, gapPercentPoint: 0.32, observedAt: FIXTURE_OBSERVED_AT },
        breakdown: {
          koreaPnlKrw: 10425,
          foreignPnlKrw: 75738,
          costKrw: -48441,
          grossKrw: 86163,
          koreaValueKrw: 27136336,
          costs: {
            koreaEntryFeeKrw: 10852,
            foreignEntryFeeKrw: 13386,
            koreaExitFeeKrw: 10852,
            foreignExitFeeKrw: 13351,
            fundingKrw: 0,
            koreaEntryFeeUnrecovered: false,
            foreignEntryFeeUnrecovered: false,
            fundingUnrecovered: false,
          },
          korea: { quantity: 0.441, averagePrice: 61510000, exitPrice: 61533641, pnlKrw: 10425 },
          foreign: {
            quantity: 0.441,
            entryPrice: 45614.6,
            exitPrice: 45485.56,
            pnlUsdt: 56.91,
            pnlKrw: 75738,
            entryFeeUsdt: 10.06,
            exitFeeUsdt: 10.03,
            fundingUsdt: 0,
          },
        },
        risk: {
          leverage: 3,
          marginType: 'ISOLATED',
          markPrice: 45490.57,
          liquidationPrice: 60554.44,
          // 서버 계산 (마크 − 진입) / (청산가 − 진입) — 숏이 이익이라 음수, 화면은 0.0%
          liquidationProgressPercent: -0.83,
          nextAlertLevel: 50,
          isolatedMargin: 6750,
          maintMargin: 80.2,
        },
      },
      events: [
        {
          seq: 1,
          type: 'OPENED',
          occurredAt: FIXTURE_OPENED_AT,
          koreaQuantity: 0.44099,
          koreaAveragePrice: 61510000,
          foreignSignedQuantity: -0.441,
          foreignEntryPrice: 45614.6,
          hedged: true,
        },
        {
          seq: 2,
          type: 'INCREASED',
          occurredAt: '2026-12-14T16:13:48Z',
          koreaQuantity: 0.441,
          koreaAveragePrice: 61510000,
          foreignSignedQuantity: -0.441,
          foreignEntryPrice: 45614.6,
          hedged: true,
        },
      ],
    },
    flat: null,
  };
}

export function flatLive(): AccountLive {
  return {
    state: 'FLAT',
    asOf: '2026-12-14T17:18:00Z',
    cash: { bithumbKrwBalance: 122986, binanceAvailableUsdt: 25.65, bithumbUsdtPriceKrw: 1353, observedAt: FIXTURE_OBSERVED_AT },
    holding: null,
    flat: {
      lastClosed: {
        episodeId: 2,
        openedAt: '2026-11-13T01:00:00Z',
        closedAt: '2026-11-14T02:30:00Z',
        ledgerState: 'CONFIRMED',
        koreaKrw: -512300,
        foreignKrw: 963820,
        costKrw: -58137,
        totalKrw: 393383,
      },
      reentryPremium: { entryPercent: 1.3, currentPercent: 1.58, gapPercentPoint: 0.28, observedAt: FIXTURE_OBSERVED_AT },
    },
  };
}

export const FIXTURE_SUMMARY: PnlSummary = {
  confirmedTotalKrw: 605793,
  counts: { confirmed: 2, manual: 0, pending: 0 },
  months: [{ month: '2026-11', totalKrw: 605793, count: 2 }],
  curve: [],
  seedKrw: 35480000,
  returnPercent: 1.71,
};

export const FIXTURE_SERIES: AccountLiveSeries = {
  episodeId: 3,
  from: FIXTURE_OPENED_AT,
  to: '2026-12-14T17:18:00Z',
  bucketSeconds: 60,
  points: Array.from({ length: 58 }, (_, i) => ({
    observedAt: new Date(Date.parse(FIXTURE_OPENED_AT) + (i + 7) * 60_000).toISOString(),
    // 마지막 점은 관측 순손익(37,722)과 같다
    netKrw: i === 57 ? 37722 : Math.round(-20000 + i * 1000 + Math.sin(i / 3) * 8000),
    netPercent: 0,
    premiumGapPercentPoint: 0,
  })),
};
