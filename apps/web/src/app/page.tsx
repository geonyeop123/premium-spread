import { PremiumDisplay } from '@/components/PremiumDisplay';
import { PremiumChart } from '@/components/PremiumChart';
import { DashboardBoxTile } from '@/components/DashboardBoxTile';

export default function Home() {
  return (
    <div className="mx-auto max-w-6xl space-y-3 px-4 py-4">
      <PremiumDisplay trailing={<DashboardBoxTile />} />
      <PremiumChart />
    </div>
  );
}
