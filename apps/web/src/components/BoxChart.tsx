'use client';

import { useEffect, useRef, useState } from 'react';
import type { CandlestickData, UTCTimestamp } from 'lightweight-charts';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { ChartPanelState } from '@/components/chart/ChartPanelState';
import { bindCrosshairSync, bindTooltip, ChartTooltip, PanelLabel } from '@/components/chart/ChartParts';
import { BoxChartChips, BoxChartModeButtons } from '@/components/box/BoxChartControls';
import { useChartToggles } from '@/components/box/useChartToggles';
import { formatFxRate, formatPercent } from '@/lib/format';
import { cn } from '@/lib/utils';
import { DEFAULT_SYMBOL } from '@/lib/symbol';
import { useTheme } from '@/lib/useTheme';
import { usePolling } from '@/lib/usePolling';
import { readChartTheme } from '@/lib/chart/chartTheme';
import { toPremiumSeries } from '@/lib/chart/premiumSeries';
import { paintHollowCandles, toPremiumCandles } from '@/lib/chart/premiumCandles';
import { entryLine } from '@/lib/chart/entryLine';
import { seriesVisibility, type ChartStyle } from '@/lib/chart/chartToggles';
import { logicalRangeScaleOf, setSharedTimeRange, syncVisibleRange } from '@/lib/chart/syncVisibleRange';
import { boxAt, timeAnchor, toBoxOverlay, type BoxLine, type BoxSegment } from '@/lib/chart/boxSeries';
import { BOX_LINE_KEYS } from '@/lib/chart/boxLineOptions';
import {
  applyBoxTheme,
  applyBoxVisibility,
  clearBoxCharts,
  createBoxCharts,
  removeBoxCharts,
  syncBoxLabels,
  type BoxCharts,
} from '@/lib/chart/boxChartSetup';
import { bindHistoryTrigger, keepViewAfterPrepend, prependedCount } from '@/lib/chart/keepViewAfterPrepend';
import { boxChartView, boxHistoryNote, boxTooltipRows } from '@/lib/box/boxChartStates';
import { boxChartApi, intervalConfig, type BoxInterval } from '@/lib/box/boxChartData';
import { BoxChartSession } from '@/lib/box/boxChartSession';

const PREMIUM_HEIGHT = 280;
const FX_HEIGHT = 160;
const API = boxChartApi(DEFAULT_SYMBOL);
const EMPTY_RANGE = { boxes: [], missingDates: [] };

/**
 * 박스 차트(design I3~I8, #199). 김프 패널(김프 봉·선 + P30·P50·P80 계단선 + 30일 최고·최저 점선 + 내 진입 김프 점선 +
 * 진입·정리 음영 + 백필 구간 배경)과 환율 패널을 위아래로 두고 logical range·크로스헤어를 동기화한다. 김프 패널 시간축에는
 * 박스선만의 시각이 더 있으므로 환율 패널에 같은 시각을 가진 보이지 않는 계열을 둔다 — 김프·환율 계열에는 whitespace 를 끼우지 않는다.
 *
 * 표시 토글(#199 D1·D2): 칩마다 계열 `visible` 만 바꾼다. 숨긴 계열은 가격 축 자동 범위에서도 빠진다. 봉/선은 김프 봉·선 계열의
 * `visible` 을 바꾸는 것이라 다시 조회하지 않는다. 환율을 끄면 환율 패널을 접되 차트 크기는 그대로 둬 동기화가 흔들리지 않는다(D8).
 *
 * 과거 구간(#181): 김프 패널을 왼쪽 끝 가까이 끌면 한 덩어리씩 더 받아 앞에 붙이고, 앞에 생긴 점 수만큼 두 패널을
 * 같이 밀어 보던 자리를 지킨다. 폴링과 과거 조회는 `BoxChartSession` 이 한 줄로 직렬화한다.
 *
 * @param entryPremium 보유 중일 때 내 진입 김프(%). 없으면 칩·선 모두 없다. 대시보드(`components/dashboard/Dashboard.tsx`)가 내 포지션 카드의 응답에서 넘긴다(#202).
 */
export function BoxChart({ entryPremium }: { entryPremium?: number | null } = {}) {
  const premiumBoxRef = useRef<HTMLDivElement>(null);
  const fxBoxRef = useRef<HTMLDivElement>(null);
  const premiumTipRef = useRef<HTMLDivElement>(null);
  const fxTipRef = useRef<HTMLDivElement>(null);
  const chartsRef = useRef<BoxCharts | null>(null);
  const segmentsRef = useRef<BoxSegment[]>([]);
  /** 툴팁 "백필" 줄 판정(마지막으로 그린 봉 기준) */
  const backfillAtRef = useRef<(time: number) => boolean>(() => false);
  /** 백필 표시가 켜져 있다(김프 토글) — 꺼지면 배경·라벨과 함께 툴팁 "백필" 줄도 뺀다 */
  const backfillShownRef = useRef(true);
  /** 박스선 라벨 판정용 P30 줄(다섯 줄의 결손 날은 같다)과 지금 라벨 표시 상태 */
  const entryLineRef = useRef<BoxLine>([]);
  const labelsShownRef = useRef<boolean | null>(null);
  /** 박스 조회가 실패해 박스 정보가 아예 없다(툴팁이 범례와 같은 문구를 쓴다) */
  const boxUnavailableRef = useRef(false);
  const needsFitRef = useRef(true);
  /** 지금 그려진 패널 시각 합집합(`timeAnchor`) — 다음 그리기에서 앞에 생긴 점 수를 센다 */
  const shownTimesRef = useRef<number[]>([]);
  /** 지금 그려진 봉(속 빈 봉 색 칠하기 전) — 테마가 바뀌면 새 색으로 다시 칠한다 */
  const candlesRef = useRef<CandlestickData<UTCTimestamp>[]>([]);
  /** 지금 그려진 김프 시각 — 진입 값이 바뀌면 이 시각으로 가로선을 다시 그린다 */
  const premiumTimesRef = useRef<UTCTimestamp[]>([]);
  const [activeInterval, setActiveInterval] = useState<BoxInterval>('1h');
  const [style, setStyle] = useState<ChartStyle>('candle');
  const { toggles, toggle } = useChartToggles();
  /** 스냅숏·간격 세대·과거 조회 가드를 가진 세션(H7). 화면 하나에 하나 */
  const [session] = useState(() => new BoxChartSession(API, () => new Date(), '1h'));
  /** 과거 조회가 끝날 때마다 올려 다시 그린다(폴링 결과는 usePolling 의 data 로 온다) */
  const [historyVersion, setHistoryVersion] = useState(0);
  const [historyLoading, setHistoryLoading] = useState(false);
  const theme = useTheme();
  const hasEntry = entryPremium != null && Number.isFinite(entryPremium);
  /** 그리기 effect 가 읽는 최신 진입 값(진입 값이 바뀌어도 그리기 effect 를 다시 돌리지 않는다) */
  const entryPremiumRef = useRef(entryPremium);

  useEffect(() => {
    if (!premiumBoxRef.current || !fxBoxRef.current || !premiumTipRef.current || !fxTipRef.current) return;

    const charts = createBoxCharts(premiumBoxRef.current, fxBoxRef.current, readChartTheme());
    const { premiumChart, fxChart, premium, fx } = charts;
    chartsRef.current = charts;

    const unsync = syncVisibleRange(logicalRangeScaleOf(premiumChart.timeScale()), logicalRangeScaleOf(fxChart.timeScale()));
    const unbindPremiumTip = bindTooltip(premiumChart, premium, premiumTipRef.current, formatPercent, (time) =>
      boxTooltipRows(
        boxAt(segmentsRef.current, time),
        boxUnavailableRef.current,
        backfillShownRef.current && backfillAtRef.current(time),
      ),
    );
    const unbindFxTip = bindTooltip(fxChart, fx, fxTipRef.current, (v) => `${formatFxRate(v)} KRW`);
    const unbindCrosshair = bindCrosshairSync({ chart: premiumChart, series: premium }, { chart: fxChart, series: fx });

    const onTimeRange = () => {
      if (chartsRef.current) syncBoxLabels(chartsRef.current, entryLineRef.current, labelsShownRef);
    };
    premiumChart.timeScale().subscribeVisibleTimeRangeChange(onTimeRange);

    // 왼쪽 끝 가까이 끌면 과거 한 덩어리(H8). 두 패널이 동기화돼 있어 김프 패널만 본다
    const unbindHistory = bindHistoryTrigger(premiumChart.timeScale(), () => {
      const pending = session.loadHistory();
      if (!session.historyLoading) return; // 끝·데이터 없음 — fetch 없이 끝났다(진행 중이면 그 조회가 표시를 내린다)
      setHistoryLoading(true);
      pending
        .then((next) => {
          if (next) setHistoryVersion((v) => v + 1);
        })
        .catch(() => undefined) // loadBoxHistory 는 실패를 historyError 로 돌려준다. 예상 밖 예외만 여기서 삼킨다
        .finally(() => setHistoryLoading(session.historyLoading));
    });

    return () => {
      premiumChart.timeScale().unsubscribeVisibleTimeRangeChange(onTimeRange);
      unbindHistory();
      unsync();
      unbindPremiumTip();
      unbindFxTip();
      unbindCrosshair();
      removeBoxCharts(charts);
      chartsRef.current = null;
    };
  }, [session]);

  // 표시 토글·봉/선: 계열 visible 만 바꾼다(숨긴 계열은 축 범위에서도 빠진다, #199 D2)
  useEffect(() => {
    const charts = chartsRef.current;
    if (!charts) return;
    const v = seriesVisibility(toggles, style, hasEntry);
    applyBoxVisibility(charts, v);
    backfillShownRef.current = v.backfill;
  }, [toggles, style, hasEntry, session]);

  // 봉 간격 전환: 기준 데이터·맞춤 상태를 비운다. usePolling 보다 먼저 선언해 첫 조회 전에 실행되게 한다.
  useEffect(() => {
    session.switchInterval(activeInterval);
    shownTimesRef.current = [];
    premiumTimesRef.current = [];
    candlesRef.current = [];
    needsFitRef.current = true;
    segmentsRef.current = [];
    entryLineRef.current = [];
    backfillAtRef.current = () => false;
    boxUnavailableRef.current = false;
    if (chartsRef.current) clearBoxCharts(chartsRef.current);
  }, [activeInterval, session]);

  const { data: polled, error } = usePolling(() => session.poll(), intervalConfig(activeInterval).refreshMs, activeInterval);
  // 세션 스냅숏이 가장 최신이다(폴링 결과 + 그 뒤에 붙인 과거). 이번 간격의 첫 폴링 전에는 없다 — 그때 usePolling 이
  // 이전 key 값을 잠깐 돌려줘도 그것(다른 간격 데이터)으로 그리지 않는다
  const data = polled == null ? null : session.snapshot;

  useEffect(() => {
    const charts = chartsRef.current;
    if (!charts || !data) return;

    // 다시 그리기 전 범위 — 앞에 과거가 붙으면 그만큼 민다(H9)
    const before = charts.premiumChart.timeScale().getVisibleLogicalRange();
    const { premium, fx } = toPremiumSeries(data.rows);
    const { candles, backfillRuns, isBackfillAt } = toPremiumCandles(data.rows, intervalConfig(activeInterval).unitMinutes);
    const times = premium.map((p) => p.time);
    const overlay = toBoxOverlay(data.range ?? EMPTY_RANGE, times);

    charts.premium.setData(premium);
    const colors = readChartTheme();
    candlesRef.current = candles;
    charts.candles.setData(paintHollowCandles(candles, colors.up, colors.down));
    charts.fx.setData(fx);
    for (const key of BOX_LINE_KEYS) charts.lines[key].setData(overlay.lines[key]);
    charts.backfill.setRuns(backfillRuns);
    backfillAtRef.current = isBackfillAt;
    premiumTimesRef.current = times;
    // 보이는 오른쪽 끝 날이 결손이면 투명 점 값이 가격 축 라벨로 나오지 않게 한다(CR2, 범위가 바뀌면 다시 본다)
    entryLineRef.current = overlay.lines.entry;
    syncBoxLabels(charts, overlay.lines.entry, labelsShownRef);
    // 진입선도 같은 그리기 안에서 새 김프 시각으로 바꾼다 — 따로 그리면 창이 밀린 순간 김프 패널에만 옛 첫 시각이 남는다
    charts.mine.setData(entryLine(entryPremiumRef.current, times));
    // 김프 패널 시간축 = 김프 점 ∪ 박스선 점. 환율 패널에 같은 시각 집합을 둬 logical 인덱스를 맞춘다(I3)
    const anchor = timeAnchor(times, overlay);
    charts.anchor.setData(anchor);
    charts.zones.setSegments(overlay.segments);
    segmentsRef.current = overlay.segments;
    boxUnavailableRef.current = boxChartView(data, false).boxUnavailable;

    // 첫 데이터: 두 패널을 같은 [from, to] 로 맞춘다
    if (needsFitRef.current && times.length > 0) {
      needsFitRef.current = false;
      setSharedTimeRange([charts.premiumChart.timeScale(), charts.fxChart.timeScale()], {
        from: times[0],
        to: times[times.length - 1],
      });
    }
    const panelTimes = anchor.map((point) => point.time as number);
    keepViewAfterPrepend(
      [charts.premiumChart.timeScale(), charts.fxChart.timeScale()],
      before,
      prependedCount(shownTimesRef.current, panelTimes),
    );
    shownTimesRef.current = panelTimes;
    // historyVersion: 과거를 붙이면 polled 는 그대로라 data 참조가 같을 수 있다 — 이 값으로 다시 그린다
  }, [data, historyVersion, activeInterval]);

  useEffect(() => {
    // 진입 값만 바뀌었을 때: 지금 그려진 김프 시각으로 가로선을 다시 그린다(시각이 바뀌는 그리기는 위 effect 가 함께 한다)
    entryPremiumRef.current = entryPremium;
    chartsRef.current?.mine.setData(entryLine(entryPremium, premiumTimesRef.current));
  }, [entryPremium]);

  useEffect(() => {
    // 테마 전환: 토큰을 다시 읽어 색만 바꾼다(차트를 다시 만들지 않는다)
    if (chartsRef.current) applyBoxTheme(chartsRef.current, readChartTheme(), candlesRef.current);
  }, [theme]);

  const { panel: panelStatus, boxStatus, note } = boxChartView(data, error);
  // 간격을 바꾸면 세션이 진행 중 표시를 바로 내린다 — 이전 간격의 조회가 끝나기 전에도 문구가 남지 않게 함께 본다
  const historyNote = boxHistoryNote(historyLoading && session.historyLoading, data?.historyError ?? false);

  return (
    <Card>
      <CardHeader className="flex items-center justify-between">
        <CardTitle>{DEFAULT_SYMBOL} 김프 박스</CardTitle>
        <BoxChartModeButtons style={style} onStyle={setStyle} interval={activeInterval} onInterval={setActiveInterval} />
      </CardHeader>
      <CardContent className="space-y-3">
        <section aria-label="김프 차트">
          <div className="flex min-h-6 flex-wrap items-center gap-x-3 gap-y-1 px-1 pb-1">
            <BoxChartChips toggles={toggles} onToggle={toggle} hasEntry={hasEntry} />
            {boxStatus && <span className="text-xs text-muted-foreground">{boxStatus}</span>}
          </div>
          <div className="relative" style={{ height: PREMIUM_HEIGHT }}>
            <div ref={premiumBoxRef} className="absolute inset-0" />
            {note && (
              // 이전 데이터를 계속 그리되 갱신이 멈췄음을 알린다(D20). 다음 조회가 성공하면 사라진다
              <div
                role="status"
                className="pointer-events-none absolute top-1 left-1 z-10 flex items-center gap-1.5 rounded-sm border bg-card/90 px-1.5 py-0.5 text-xs text-muted-foreground"
              >
                <span aria-hidden className="inline-block size-1.5 rounded-full bg-status-warn" />
                {note}
              </div>
            )}
            {historyNote && (
              // 과거 구간 조회 상태(H11). 절대 위치라 차트 높이가 바뀌지 않는다(D20)
              <div
                role="status"
                className="pointer-events-none absolute bottom-1 left-1 z-10 rounded-sm border bg-card/90 px-1.5 py-0.5 text-xs text-muted-foreground"
              >
                {historyNote}
              </div>
            )}
            <ChartTooltip tooltipRef={premiumTipRef} extraRows />
            {panelStatus && (
              <div className="absolute inset-0 z-20">
                <ChartPanelState status={panelStatus} height={PREMIUM_HEIGHT} />
              </div>
            )}
          </div>
        </section>
        {/* 환율을 끄면 섹션만 접는다 — 차트 상자 크기는 그대로라 두 패널 logical range 동기화가 흔들리지 않는다(#199 D8) */}
        <section
          aria-label="환율 차트"
          aria-hidden={!toggles.fx}
          className={cn('border-t pt-3', !toggles.fx && 'invisible h-0 overflow-hidden border-t-0 pt-0')}
        >
          <PanelLabel swatchClass="bg-chart-fx" name="환율" unit="KRW" />
          <div className="relative" style={{ height: FX_HEIGHT }}>
            <div ref={fxBoxRef} className="absolute inset-0" />
            <ChartTooltip tooltipRef={fxTipRef} />
            {panelStatus && (
              <div className="absolute inset-0 z-20">
                <ChartPanelState status={panelStatus} height={FX_HEIGHT} />
              </div>
            )}
          </div>
        </section>
      </CardContent>
    </Card>
  );
}
