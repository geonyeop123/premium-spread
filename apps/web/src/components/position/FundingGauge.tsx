import { TONE_TEXT_CLASS } from '@/lib/format';
import type { FundingGauge as FundingGaugeView } from '@/lib/account/positionView';
import { cn } from '@/lib/utils';

/**
 * 보유 중 카드의 펀딩 수익 블록(#235 design D5). 3줄 막대 아래 점선 뒤에 첫 줄(라벨·금액·USDT) + 회수율 게이지 + 캡션 한 줄.
 * 계산은 `fundingGauge` 가 한다. 게이지 색은 손익 빨강·파랑과 구분되는 `--funding`(D6).
 */
export function FundingGauge({ view }: { view: FundingGaugeView }) {
  const { gauge } = view;
  return (
    <div data-testid="funding-gauge" className="mt-2.5 border-t border-dashed pt-2.5 font-mono text-xs tabular-nums">
      <div className="flex items-baseline gap-2.5">
        <span className="whitespace-nowrap text-muted-foreground">펀딩 수익</span>
        <span data-testid="funding-krw" className={cn('font-medium whitespace-nowrap', TONE_TEXT_CLASS[view.tone])}>
          {view.text}
        </span>
        {view.usdtText && (
          <span data-testid="funding-usdt" className="ml-auto whitespace-nowrap text-muted-foreground">
            {view.usdtText}
          </span>
        )}
      </div>
      {gauge && (
        <>
          <span aria-hidden className="relative mt-1.5 block h-1.5 rounded-sm bg-muted">
            <span
              data-testid="funding-fill"
              className="absolute inset-y-0 left-0 rounded-sm bg-funding"
              style={{ width: `${gauge.fillPct}%` }}
            />
          </span>
          <div data-testid="funding-caption" className="mt-1 flex flex-wrap justify-between gap-x-2.5 text-muted-foreground">
            <span className="whitespace-nowrap">{gauge.left}</span>
            {gauge.right && <span className="whitespace-nowrap">{gauge.right}</span>}
          </div>
        </>
      )}
    </div>
  );
}
