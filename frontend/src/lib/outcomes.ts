/**
 * What worked, on this phone only: one line per ask — which brain answered, how long it took and
 * whether it worked. learnedRouter.ts reads it back and tries the best route first, and the
 * "This phone" page in Settings shows what it found. It never leaves the phone.
 */
export type Outcome = {
  ts: number;
  cls: string; // intent class of the question (learnedRouter.intentClass)
  route: string; // who answered: 'Gemma', 'NVIDIA', 'Google', 'command', 'routine', 'lesson', 'PC' …
  ok: boolean;
  ms: number;
};

const KEY = 'ultron.outcomes';
const MAX = 400;
/** How many outcomes a class needs before its best route moves ahead of the default order. */
export const MIN_SAMPLES = 3;

export function readOutcomes(): Outcome[] {
  try {
    const all: unknown = JSON.parse(localStorage.getItem(KEY) || '[]');
    return Array.isArray(all) ? (all as Outcome[]) : [];
  } catch {
    return [];
  }
}

export function recordOutcome(o: Outcome): void {
  try {
    const all = readOutcomes();
    all.push(o);
    localStorage.setItem(KEY, JSON.stringify(all.slice(-MAX)));
  } catch {
    /* storage full or blocked: the log is a nicety, never a reason an answer fails */
  }
}

export function clearOutcomes(): void {
  try {
    localStorage.removeItem(KEY);
  } catch {
    /* nothing to clear */
  }
}

export type RouteStat = { cls: string; route: string; n: number; ok: number; rate: number; avgMs: number };

/** Success rate and average time per (class, route). */
export function routeStats(all: Outcome[] = readOutcomes()): RouteStat[] {
  const by = new Map<string, { cls: string; route: string; n: number; ok: number; ms: number }>();
  for (const o of all) {
    const k = `${o.cls}|${o.route}`;
    const s = by.get(k) ?? { cls: o.cls, route: o.route, n: 0, ok: 0, ms: 0 };
    s.n++;
    if (o.ok) s.ok++;
    s.ms += o.ms;
    by.set(k, s);
  }
  return [...by.values()].map((s) => ({ cls: s.cls, route: s.route, n: s.n, ok: s.ok, rate: s.ok / s.n, avgMs: Math.round(s.ms / s.n) }));
}

/** The ones that answered fastest, for the This phone page: best first. */
export function bestRoutes(all: Outcome[] = readOutcomes(), limit = 5): RouteStat[] {
  return routeStats(all)
    .filter((s) => s.n >= 2)
    .sort((a, b) => b.rate - a.rate || a.avgMs - b.avgMs || b.n - a.n)
    .slice(0, limit);
}
