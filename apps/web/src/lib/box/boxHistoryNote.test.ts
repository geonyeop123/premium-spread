import { describe, expect, it } from 'vitest';
import { boxHistoryNote } from './boxChartStates';

describe('boxHistoryNote — 과거 조회 상태 문구 (H11, AC6)', () => {
  it('진행 중이면 불러오는 중', () => {
    expect(boxHistoryNote(true, false)).toBe('과거 구간 불러오는 중');
  });

  it('실패면 다시 끌라는 안내', () => {
    expect(boxHistoryNote(false, true)).toBe('과거 구간 불러오기 실패 — 왼쪽으로 다시 끌면 다시 시도합니다');
  });

  it('진행 중이 실패보다 우선(다시 시도 중)', () => {
    expect(boxHistoryNote(true, true)).toBe('과거 구간 불러오는 중');
  });

  it('둘 다 아니면 null', () => {
    expect(boxHistoryNote(false, false)).toBeNull();
  });
});
