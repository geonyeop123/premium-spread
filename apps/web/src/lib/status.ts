/** 상태 표식(점·글자 색) 한 곳(#223 D13). 색만으로 뜻을 전하지 않도록 쓰는 쪽이 문구를 함께 보인다. */
export type StatusKind = 'ok' | 'warn' | 'crit';

export const STATUS_DOT_CLASS: Record<StatusKind, string> = {
  ok: 'bg-status-ok',
  warn: 'bg-status-warn',
  crit: 'bg-status-crit',
};

export const STATUS_TEXT_CLASS: Record<StatusKind, string> = {
  ok: 'text-status-ok',
  warn: 'text-status-warn',
  crit: 'text-status-crit',
};
