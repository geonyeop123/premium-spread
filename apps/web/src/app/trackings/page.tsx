'use client';

import Link from 'next/link';
import { useAuth } from '@/lib/auth';
import { Card, CardContent } from '@/components/ui/card';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { Button } from '@/components/ui/button';
import { TrackingList } from '@/components/TrackingList';
import { RecordTrackingForm } from '@/components/RecordTrackingForm';
import { StatTile } from '@/components/StatTile';
import { useTrackingList } from '@/hooks/useTrackings';

export default function TrackingsPage() {
  const { user, loading: authLoading } = useAuth();
  const { activeTrackings, history, summary, loading, reload } = useTrackingList(
    user?.id ?? null,
  );

  if (authLoading) {
    return (
      <div className="mx-auto max-w-6xl px-4 py-4">
        <p className="text-center text-muted-foreground">로딩 중...</p>
      </div>
    );
  }

  if (!user) {
    return (
      <div className="mx-auto max-w-6xl px-4 py-4">
        <Card>
          <CardContent className="py-12 text-center">
            <p className="mb-4 text-muted-foreground">
              포지션 기록을 이용하려면 로그인이 필요합니다.
            </p>
            <Button asChild>
              <Link href="/login">로그인</Link>
            </Button>
          </CardContent>
        </Card>
      </div>
    );
  }

  return (
    <div className="mx-auto max-w-6xl space-y-3 px-4 py-4">
      {summary && (
        <div className="grid grid-cols-3 gap-3">
          <StatTile label="전체 기록" value={summary.totalTrackings} />
          <StatTile
            label="추적 중"
            value={summary.activeTrackings}
            status={{ kind: 'ok', label: '추적 중' }}
          />
          <StatTile label="종료됨" value={summary.archivedTrackings} />
        </div>
      )}

      <Tabs defaultValue="open">
        <TabsList>
          <TabsTrigger value="open">추적 중</TabsTrigger>
          <TabsTrigger value="history">종료된 기록</TabsTrigger>
        </TabsList>
        <TabsContent value="open">
          <Card>
            <CardContent>
              {loading ? (
                <p className="py-8 text-center text-muted-foreground">
                  로딩 중...
                </p>
              ) : (
                <TrackingList trackings={activeTrackings} />
              )}
            </CardContent>
          </Card>
        </TabsContent>
        <TabsContent value="history">
          <Card>
            <CardContent>
              {loading ? (
                <p className="py-8 text-center text-muted-foreground">
                  로딩 중...
                </p>
              ) : (
                <TrackingList trackings={history} />
              )}
            </CardContent>
          </Card>
        </TabsContent>
      </Tabs>

      <RecordTrackingForm onSuccess={reload} />
    </div>
  );
}
