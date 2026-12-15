import { describe, expect, it, vi } from 'vitest';
import { DEFAULT_TOGGLES, loadToggles, parseToggles, saveToggles, TOGGLES_STORAGE_KEY, type Toggles } from './chartToggles';

function memoryStorage() {
  const map = new Map<string, string>();
  return {
    getItem: (key: string) => map.get(key) ?? null,
    setItem: (key: string, value: string) => void map.set(key, value),
    map,
  };
}

describe('토글 기본값 (#199 D1)', () => {
  it('최고/최저만 꺼져 있고 나머지 6개는 켜져 있다', () => {
    expect(DEFAULT_TOGGLES).toEqual({
      premium: true,
      entry: true,
      mid: true,
      exit: true,
      extreme: false,
      mine: true,
      fx: true,
    });
  });
});

describe('parseToggles', () => {
  it.each([[null], ['not json'], ['[]'], ['3'], ['null']])('%s 이면 기본값', (raw) => {
    expect(parseToggles(raw)).toEqual(DEFAULT_TOGGLES);
  });

  it('boolean 인 아는 키만 쓰고, boolean 이 아닌 값은 그 키만 기본값, 모르는 키는 버린다', () => {
    const parsed = parseToggles('{"extreme":true,"fx":false,"zzz":true,"entry":"no"}');
    expect(parsed).toEqual({ ...DEFAULT_TOGGLES, extreme: true, fx: false });
    expect('zzz' in parsed).toBe(false);
  });
});

describe('loadToggles·saveToggles', () => {
  it('저장한 값을 다음 방문에 그대로 읽는다', () => {
    const storage = memoryStorage();
    const toggles: Toggles = { ...DEFAULT_TOGGLES, entry: false, extreme: true };
    saveToggles(storage, toggles);
    expect(JSON.parse(storage.map.get(TOGGLES_STORAGE_KEY)!)).toEqual(toggles);
    expect(loadToggles(storage)).toEqual(toggles);
  });

  it('getItem 이 던지면(저장소 차단) 기본값', () => {
    const storage = {
      getItem: vi.fn(() => {
        throw new Error('SecurityError');
      }),
    };
    expect(loadToggles(storage)).toEqual(DEFAULT_TOGGLES);
  });

  it('저장소가 없으면 기본값', () => {
    expect(loadToggles(null)).toEqual(DEFAULT_TOGGLES);
    expect(loadToggles(undefined)).toEqual(DEFAULT_TOGGLES);
  });

  it('setItem 이 던져도(용량 초과·차단) 던지지 않는다', () => {
    const storage = {
      setItem: vi.fn(() => {
        throw new Error('QuotaExceededError');
      }),
    };
    expect(() => saveToggles(storage, DEFAULT_TOGGLES)).not.toThrow();
    expect(() => saveToggles(null, DEFAULT_TOGGLES)).not.toThrow();
  });
});
