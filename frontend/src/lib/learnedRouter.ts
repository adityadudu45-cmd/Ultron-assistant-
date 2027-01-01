/**
 * The phone's small learning loop: a class for the question, and the answer route that worked
 * best for that class (from outcomes.ts). Routes only move within the list brain.ts already
 * allows — a paid AI you did not switch on, or a key you turned off, can never come back.
 */
import { MIN_SAMPLES, readOutcomes, routeStats, type Outcome } from './outcomes';

export type RouteLike = { name: string };

const RULES: [string, RegExp][] = [
  ['weather', /\b(weather|temperature|rain|forecast|sunrise|sunset)\b/i],
  ['news', /\b(news|headlines?)\b/i],
  ['search', /\b(search|google|look (it )?up|find out|who is|what is|define|meaning of)\b/i],
  ['memory', /\b(remember|forget|what do you (know|remember))\b/i],
  ['reminder', /\b(remind|reminder|alarm|timer)\b/i],
  ['message', /\b(message|whatsapp|reply|text|tell .{1,30} that)\b/i],
  ['app', /\b(open|launch|turn (on|off)|volume|flashlight|torch|call|set)\b/i],
  ['picture', /\b(translate|picture|photo|camera|look at|what is this|what’s this|what's this)\b/i],
];

/** What kind of question this is — the key the outcome log is grouped by. */
export function intentClass(text: string): string {
  const s = text.trim();
  if (!s) return 'other';
  for (const [name, re] of RULES) if (re.test(s)) return name;
  if (s.length > 180) return 'long';
  if (s.length < 40) return 'short';
  return 'question';
}

/**
 * The routes in the order to try them: the one that has worked best for this class first,
 * once it has at least MIN_SAMPLES outcomes. The sort is stable, so routes without enough
 * outcomes (or with the same rate) keep the order brain.ts gave them.
 */
export function learnedOrder<T extends RouteLike>(cls: string, routes: T[], all: Outcome[] = readOutcomes()): T[] {
  if (routes.length < 2) return routes;
  const stats = new Map<string, { n: number; ok: number }>();
  for (const o of all) {
    if (o.cls !== cls) continue;
    const s = stats.get(o.route) ?? { n: 0, ok: 0 };
    s.n++;
    if (o.ok) s.ok++;
    stats.set(o.route, s);
  }
  const score = (r: T) => {
    const s = stats.get(r.name);
    return s && s.n >= MIN_SAMPLES ? s.ok / s.n : -1;
  };
  return [...routes].sort((a, b) => score(b) - score(a));
}

/** Plain sentences for the This phone page: what the log says could be better. */
export function suggestions(all: Outcome[] = readOutcomes()): string[] {
  const out: string[] = [];
  const stats = routeStats(all);
  const failed = stats
    .filter((s) => s.n >= MIN_SAMPLES && s.rate < 0.5 && !['PC', 'command', 'routine', 'lesson'].includes(s.route))
    .sort((a, b) => a.rate - b.rate);
  for (const s of failed.slice(0, 3)) {
    out.push(
      s.route === 'Gemma'
        ? `Gemma answered ${s.ok} of ${s.n} ${s.cls} questions. On this phone it is slow or runs out of room — a free AI key or your PC answers those better.`
        : `${s.route} answered ${s.ok} of ${s.n} ${s.cls} questions. Check its key or quota in AI and keys.`,
    );
  }
  const lessons = stats.filter((s) => s.route === 'lesson' && s.n >= 2 && s.rate < 0.5);
  if (lessons.length) out.push('A taught task didn’t work the last two times. Teach it again, or forget it in Pilot.');
  return out;
}
