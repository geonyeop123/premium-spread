import { apiClient } from '@/lib/api';

/** `GET /premiums/current/{symbol}` 응답. 숫자는 JSON number, 시각은 ISO 문자열. */
export interface CurrentPremium {
  symbol: string;
  premiumRate: number;
  koreaPrice: number;
  foreignPrice: number;
  foreignPriceInKrw: number;
  fxRate: number;
  observedAt: string;
}

export function fetchCurrentPremium(symbol: string): Promise<CurrentPremium> {
  return apiClient<CurrentPremium>(`/premiums/current/${encodeURIComponent(symbol)}`);
}
