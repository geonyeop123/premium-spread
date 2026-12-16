'use client';

import Link from 'next/link';
import type { ReactNode } from 'react';
import { useAuth } from '@/lib/auth';
import { Button } from '@/components/ui/button';
import { Card, CardContent } from '@/components/ui/card';

/** 화면 전체를 대신하는 안내 카드(#223 D14) — 로딩·권한 없음·오류·로그인 안내가 같은 자리·모양으로 보인다. */
export function ScreenNotice({ children }: { children: ReactNode }) {
  return (
    <div className="mx-auto max-w-6xl px-4 py-4">
      <Card>
        <CardContent className="py-12 text-center">{children}</CardContent>
      </Card>
    </div>
  );
}

const MESSAGE = {
  loading: '로딩 중...',
  denied: '볼 수 없는 화면입니다',
  error: '불러올 수 없습니다 — 잠시 뒤 다시 시도해 주세요.',
} as const;

/** 정해진 안내 문구 한 줄. */
export function ScreenMessage({ kind }: { kind: keyof typeof MESSAGE }) {
  return (
    <ScreenNotice>
      <p className="text-muted-foreground">{MESSAGE[kind]}</p>
    </ScreenNotice>
  );
}

/**
 * 로그인한 사용자에게만 화면을 그린다. 인증 확인 중이면 로딩, 비로그인이면 로그인 안내를 보인다.
 * `subject` 는 "거래통계"처럼 목적격 조사 `를` 이 붙는 이름이다. `children` 은 사용자 id 로 화면을 만든다 — 사용자가
 * 바뀌면 상태를 새로 시작하도록 부르는 쪽이 `key` 로 쓴다.
 */
export function AuthGate({ subject, children }: { subject: string; children: (userId: number) => ReactNode }) {
  const { user, loading } = useAuth();
  if (loading) return <ScreenMessage kind="loading" />;
  if (!user) {
    return (
      <ScreenNotice>
        <p className="mb-4 text-muted-foreground">{subject}를 보려면 로그인이 필요합니다.</p>
        <Button asChild>
          <Link href="/login">로그인</Link>
        </Button>
      </ScreenNotice>
    );
  }
  return children(user.id);
}
