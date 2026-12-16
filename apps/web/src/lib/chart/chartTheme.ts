import { CrosshairMode, LineStyle, type ChartOptions, type DeepPartial, type Time } from 'lightweight-charts';
import { formatChartTime } from '@/lib/time';

/**
 * 차트(canvas)는 CSS 변수를 직접 못 읽으므로 globals.css 토큰을 읽어 색 문자열로 넘긴다.
 * 테마가 바뀌면 다시 읽어 applyOptions 한다(useTheme 의 값이 바뀔 때).
 */
export interface ChartTheme {
  text: string;
  grid: string;
  border: string;
  crosshair: string;
  premium: string;
  fx: string;
  up: string;
  down: string;
  entry: string;
  exit: string;
  /** 내 진입 김프 점선(노랑, #199 D7) */
  warn: string;
  fontFamily: string;
}

const TOKENS: Record<Exclude<keyof ChartTheme, 'fontFamily'>, string> = {
  text: '--chart-axis',
  grid: '--chart-grid',
  border: '--border',
  crosshair: '--chart-crosshair',
  premium: '--chart-premium',
  fx: '--chart-fx',
  up: '--up',
  down: '--down',
  entry: '--entry',
  exit: '--exit',
  warn: '--status-warn',
};

export function readChartTheme(root: HTMLElement = document.documentElement): ChartTheme {
  const style = getComputedStyle(root);
  const read = (name: string) => style.getPropertyValue(name).trim();
  const colors = Object.fromEntries(
    Object.entries(TOKENS).map(([key, token]) => [key, read(token)]),
  ) as Omit<ChartTheme, 'fontFamily'>;
  // Geist Mono 변수는 body 에 붙는다(next/font)
  const mono = getComputedStyle(document.body).getPropertyValue('--font-geist-mono').trim();
  return { ...colors, fontFamily: mono ? `${mono}, ui-monospace, monospace` : 'ui-monospace, monospace' };
}

export const PRICE_SCALE_MIN_WIDTH = 72;

/** 공통 차트 옵션: 옅은 그리드, muted 축 글자, 크로스헤어, KST 시각 표기 (design D11·D12). */
export function baseChartOptions(theme: ChartTheme): DeepPartial<ChartOptions> {
  return {
    autoSize: true,
    layout: {
      background: { color: 'transparent' },
      textColor: theme.text,
      fontFamily: theme.fontFamily,
      fontSize: 11,
      attributionLogo: false,
    },
    grid: {
      vertLines: { color: theme.grid },
      horzLines: { color: theme.grid },
    },
    crosshair: {
      mode: CrosshairMode.Normal,
      vertLine: { color: theme.crosshair, style: LineStyle.Dashed, labelBackgroundColor: theme.crosshair },
      horzLine: { color: theme.crosshair, style: LineStyle.Dashed, labelBackgroundColor: theme.crosshair },
    },
    // 위아래 패널의 가격 축 폭을 같게 두어야 같은 시각이 같은 x 에 놓인다(축 글자 길이가 패널마다 다르다)
    rightPriceScale: { borderColor: theme.border, minimumWidth: PRICE_SCALE_MIN_WIDTH },
    timeScale: { borderColor: theme.border, timeVisible: true, secondsVisible: false },
    localization: { locale: 'ko-KR', timeFormatter: (time: Time) => (typeof time === 'number' ? formatChartTime(time) : String(time)) },
  };
}
