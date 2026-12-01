import { BoxTodayTiles } from '@/components/BoxTodayTiles';
import { BoxChart } from '@/components/BoxChart';
import { BoxTable } from '@/components/BoxTable';

/** 박스 화면 `/box` (design I12·D13): 지표 타일 줄 → 박스 차트 → 오늘 박스 표. */
export default function BoxPage() {
  return (
    <div className="mx-auto max-w-6xl space-y-3 px-4 py-4">
      <BoxTodayTiles />
      <BoxChart />
      <BoxTable />
    </div>
  );
}
