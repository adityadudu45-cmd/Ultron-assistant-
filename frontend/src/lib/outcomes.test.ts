import { beforeEach, describe, expect, it, vi } from 'vitest';
import { bestRoutes, clearOutcomes, readOutcomes, recordOutcome, routeStats, type Outcome } from './outcomes';

const kept = new Map<string, string>();
const o = (cls: string, route: string, ok: boolean, ms = 100): Outcome => ({ ts: 1, cls, route, ok, ms });

beforeEach(() => {
  kept.clear();
  vi.stubGlobal('localStorage', {
    getItem: (k: string) => kept.get(k) ?? null,
    setItem: (k: string, v: string) => void kept.set(k, v),
    removeItem: (k: string) => void kept.delete(k),
  });
});

describe('the outcome log', () => {
  it('keeps a line per ask, and reads it back', () => {
    recordOutcome(o('weather', 'Gemma', true));
    recordOutcome(o('weather', 'NVIDIA', false));
    expect(readOutcomes()).toHaveLength(2);
    expect(readOutcomes()[1]).toMatchObject({ cls: 'weather', route: 'NVIDIA', ok: false });
  });
  it('keeps only the last 400 lines', () => {
    for (let i = 0; i < 405; i++) recordOutcome(o('short', 'Gemma', i % 2 === 0));
    expect(readOutcomes()).toHaveLength(400);
  });
  it('survives broken or blocked storage', () => {
    kept.set('ultron.outcomes', 'not json');
    expect(readOutcomes()).toEqual([]);
    vi.stubGlobal('localStorage', {
      getItem: () => {
        throw new Error('blocked');
      },
      setItem: () => {
        throw new Error('full');
      },
      removeItem: () => undefined,
    });
    expect(() => recordOutcome(o('short', 'Gemma', true))).not.toThrow();
    expect(readOutcomes()).toEqual([]);
  });
  it('clears', () => {
    recordOutcome(o('short', 'Gemma', true));
    clearOutcomes();
    expect(readOutcomes()).toEqual([]);
  });
  it('works out the success rate and average time per class and route', () => {
    const s = routeStats([o('weather', 'Gemma', true, 200), o('weather', 'Gemma', false, 400), o('weather', 'NVIDIA', true, 50)]);
    expect(s).toContainEqual({ cls: 'weather', route: 'Gemma', n: 2, ok: 1, rate: 0.5, avgMs: 300 });
    expect(s).toContainEqual({ cls: 'weather', route: 'NVIDIA', n: 1, ok: 1, rate: 1, avgMs: 50 });
  });
  it('names the routes that answered best', () => {
    const all = [o('weather', 'Gemma', true, 900), o('weather', 'Gemma', true, 900), o('weather', 'NVIDIA', true, 100), o('weather', 'NVIDIA', true, 100), o('weather', 'Google', false, 100), o('weather', 'Google', false, 100)];
    expect(bestRoutes(all).map((s) => s.route)).toEqual(['NVIDIA', 'Gemma', 'Google']); // same rate: the faster first
  });
});
