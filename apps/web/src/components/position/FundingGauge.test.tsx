import { describe, it, expect } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import { PositionCardView } from './PositionCard';
import { FIXTURE_OBSERVED_AT, holdingLive } from '@/test/liveFixtures';
import type { AccountLive, LiveBreakdown } from '@/lib/account/accountLiveApi';

const NOW = Date.parse(FIXTURE_OBSERVED_AT);

/** liveFixtures 보유 중 응답에서 breakdown 만 바꾼다(수수료 합계 48,441원, 3줄 막대 10,425 / 75,738 / −48,441) */
function holdingWith(patch: (b: LiveBreakdown) => void): AccountLive {
  const live = holdingLive();
  patch(live.holding!.observation!.breakdown!);
  return live;
}

function renderCard(live: AccountLive) {
  return render(<PositionCardView live={live} liveError={false} summary={null} ownerKnown now={NOW} />);
}

/** "+10,425원" · "-48,441원" → 숫자 */
function krwNumber(text: string): number {
  return Number(text.replace(/[원,+]/g, ''));
}

describe('보유 중 카드 펀딩 게이지', () => {
  it('정상: 3줄 막대 아래에 펀딩 금액·USDT·회수율 게이지·캡션을 보이고 막대 값과 합은 그대로다', () => {
    renderCard(
      holdingWith((b) => {
        b.costs.fundingKrw = 7660;
        b.foreign.fundingUsdt = 5.61;
      }),
    );

    const block = screen.getByTestId('funding-gauge');
    expect(block).toHaveTextContent('펀딩 수익');
    expect(within(block).getByTestId('funding-krw')).toHaveTextContent('+7,660원');
    expect(within(block).getByTestId('funding-krw')).toHaveClass('text-up');
    expect(within(block).getByTestId('funding-usdt')).toHaveTextContent('+5.61 USDT');
    expect(within(block).getByTestId('funding-fill')).toHaveStyle({ width: '15.81%' });
    const caption = within(block).getByTestId('funding-caption');
    expect(caption).toHaveTextContent('수수료 48,441원 중 15.8% 회수');
    expect(caption).toHaveTextContent('수수료 전액 회수까지 40,781원');

    // 블록은 3줄 막대 뒤에 온다
    const bars = screen.getByTestId('leg-bars');
    expect(bars.compareDocumentPosition(block) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();

    // 3줄 막대 값·순서·합 불변
    const legs = screen.getAllByTestId('leg-value').map((e) => e.textContent);
    expect(legs).toEqual(['+10,425원', '+75,738원', '-48,441원']);
    const sum = legs.reduce((a, t) => a + krwNumber(t ?? ''), 0);
    expect(sum).toBe(krwNumber(screen.getByTestId('net-krw').textContent ?? ''));
  });

  it('펀딩 미확보: 금액 자리에 "미확보", 게이지·캡션·USDT 가 없다', () => {
    renderCard(
      holdingWith((b) => {
        b.costs.fundingKrw = null;
        b.costs.fundingUnrecovered = true;
        b.foreign.fundingUsdt = null;
      }),
    );

    const block = screen.getByTestId('funding-gauge');
    expect(within(block).getByTestId('funding-krw')).toHaveTextContent('미확보');
    expect(within(block).queryByTestId('funding-usdt')).toBeNull();
    expect(within(block).queryByTestId('funding-fill')).toBeNull();
    expect(within(block).queryByTestId('funding-caption')).toBeNull();
  });

  it('펀딩 0 이면 게이지는 비어 있고 캡션은 "회수 없음" 한 마디다', () => {
    renderCard(holdingLive());

    const block = screen.getByTestId('funding-gauge');
    expect(within(block).getByTestId('funding-krw')).toHaveTextContent('0원');
    expect(within(block).getByTestId('funding-fill')).toHaveStyle({ width: '0%' });
    expect(within(block).getByTestId('funding-caption').textContent).toBe('회수 없음');
  });

  it('breakdown 이 없는 관측이면 펀딩 블록을 그리지 않는다', () => {
    const live = holdingLive();
    live.holding!.observation!.breakdown = null;
    renderCard(live);

    expect(screen.getByText('거래소별 손익 없음')).toBeTruthy();
    expect(screen.queryByTestId('funding-gauge')).toBeNull();
  });
});
