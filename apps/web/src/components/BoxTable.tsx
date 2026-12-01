'use client';

import { Card, CardContent } from '@/components/ui/card';
import { DAY_MS, fetchBoxRange, kstBoxDateRange, kstDate } from '@/lib/box/boxApi';
import { toBoxTableRows } from '@/lib/box/boxTable';
import { usePolling } from '@/lib/usePolling';
import { cn } from '@/lib/utils';

const SYMBOL = 'BTC';
const DAYS = 7;
const REFRESH_MS = 5 * 60_000;

/** 오늘부터 6일 전까지의 박스 구간과 그 기준 "오늘"(KST)을 함께 받는다 — 표의 날짜 기준이 조회 시각과 맞는다. */
async function loadWeek() {
  const now = new Date();
  const { from, to } = kstBoxDateRange(new Date(now.getTime() - (DAYS - 1) * DAY_MS), now);
  const range = await fetchBoxRange(SYMBOL, from, to);
  return { range, today: kstDate(now) };
}

const VALUE_COLUMNS = ['P30', 'P50', 'P80', '최고', '최저', '표본', '입력 구간', '계산 시각'] as const;
const NUM = 'px-2 py-1.5 text-right font-mono tabular-nums whitespace-nowrap';

/** 차트 아래 "오늘 박스" 표(design I11·D18). 최근 7일, 날짜 내림차순, 결손 날은 "박스 없음". 5분 주기. */
export function BoxTable() {
  const { data, error } = usePolling(loadWeek, REFRESH_MS, 'week');
  const rows = data ? toBoxTableRows(data.range, data.today, DAYS) : [];

  return (
    <Card>
      <CardContent className="overflow-x-auto">
        <table className="w-full border-collapse text-xs">
          <caption className="pb-2 text-left text-sm font-semibold text-foreground">
            오늘 박스 · 최근 7일
            {error && data != null && <span className="ml-2 text-xs font-normal text-muted-foreground">갱신 실패 — 다음 주기에 다시 시도합니다</span>}
          </caption>
          <thead>
            <tr className="border-b text-muted-foreground">
              <th scope="col" className="px-2 py-1.5 text-left font-medium">
                날짜
              </th>
              {VALUE_COLUMNS.map((name) => (
                <th key={name} scope="col" className="px-2 py-1.5 text-right font-medium whitespace-nowrap">
                  {name}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {data == null ? (
              <tr>
                <td colSpan={VALUE_COLUMNS.length + 1} className="px-2 py-6 text-center text-muted-foreground">
                  {error ? '불러올 수 없음 — 다음 갱신 때 다시 시도합니다' : '불러오는 중…'}
                </td>
              </tr>
            ) : (
              rows.map((row) => (
                <tr
                  key={row.date}
                  aria-current={row.today ? 'date' : undefined}
                  className={cn('border-b last:border-b-0', row.today && 'bg-accent font-semibold')}
                >
                  <th scope="row" className="px-2 py-1.5 text-left font-mono font-medium tabular-nums whitespace-nowrap">
                    {row.date}
                    {row.today && <span className="ml-1.5 font-sans text-muted-foreground">오늘</span>}
                  </th>
                  {row.missing ? (
                    <td colSpan={VALUE_COLUMNS.length} className="px-2 py-1.5 text-center text-muted-foreground">
                      박스 없음
                    </td>
                  ) : (
                    <>
                      <td className={NUM}>{row.entry}</td>
                      <td className={NUM}>{row.mid}</td>
                      <td className={NUM}>{row.exit}</td>
                      <td className={NUM}>{row.high}</td>
                      <td className={NUM}>{row.low}</td>
                      <td className={NUM}>{row.samples}</td>
                      <td className={NUM}>{row.window}</td>
                      <td className={NUM}>{row.computedAt}</td>
                    </>
                  )}
                </tr>
              ))
            )}
          </tbody>
        </table>
      </CardContent>
    </Card>
  );
}
