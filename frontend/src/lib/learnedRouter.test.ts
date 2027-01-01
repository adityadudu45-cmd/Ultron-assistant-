import { describe, expect, it } from 'vitest';
import { intentClass, learnedOrder, suggestions } from './learnedRouter';
import type { Outcome } from './outcomes';

const o = (cls: string, route: string, ok: boolean, ms = 100): Outcome => ({ ts: 1, cls, route, ok, ms });
const R = (...names: string[]) => names.map((name) => ({ name }));

describe('what kind of question it is', () => {
  it.each([
    ['What’s the weather in Pune?', 'weather'],
    ['Any news today?', 'news'],
    ['Who is the prime minister?', 'search'],
    ['Remember that I park on level 3', 'memory'],
    ['Remind me in 20 minutes', 'reminder'],
    ['Reply to Ravi that I am on my way', 'message'],
    ['Turn on the flashlight', 'app'],
    ['Translate this menu', 'picture'],
    ['Hi', 'short'],
  ])('%s → %s', (said, want) => expect(intentClass(said)).toBe(want));
  it('calls a long question long and an empty one other', () => {
    expect(intentClass('Explain how a transistor works inside a phone’s processor, step by step, from the gate voltage through the channel to the current that switches a logic gate, and why smaller transistors leak more power when they are left on.')).toBe('long');
    expect(intentClass('   ')).toBe('other');
    expect(intentClass('Explain how a transistor switches a current in a simple way')).toBe('question');
  });
});

describe('the order the routes are tried in', () => {
  it('keeps the default order with no outcomes', () => {
    expect(learnedOrder('weather', R('Gemma', 'NVIDIA', 'OpenRouter'), [])).toEqual(R('Gemma', 'NVIDIA', 'OpenRouter'));
  });
  it('moves the route that has worked best for this class to the front', () => {
    const all = [o('weather', 'Gemma', false), o('weather', 'Gemma', false), o('weather', 'Gemma', false), o('weather', 'NVIDIA', true), o('weather', 'NVIDIA', true), o('weather', 'NVIDIA', true)];
    expect(learnedOrder('weather', R('Gemma', 'NVIDIA', 'OpenRouter'), all).map((r) => r.name)).toEqual(['NVIDIA', 'Gemma', 'OpenRouter']);
  });
  it('does not move a route with fewer than 3 outcomes', () => {
    const all = [o('weather', 'Gemma', false), o('weather', 'Gemma', false), o('weather', 'NVIDIA', true), o('weather', 'NVIDIA', true)];
    expect(learnedOrder('weather', R('Gemma', 'NVIDIA'), all).map((r) => r.name)).toEqual(['Gemma', 'NVIDIA']);
  });
  it('learns per class: a weather failure does not reorder a code question', () => {
    const all = [o('weather', 'Gemma', false), o('weather', 'Gemma', false), o('weather', 'Gemma', false), o('weather', 'NVIDIA', true), o('weather', 'NVIDIA', true), o('weather', 'NVIDIA', true)];
    expect(learnedOrder('question', R('Gemma', 'NVIDIA'), all).map((r) => r.name)).toEqual(['Gemma', 'NVIDIA']);
  });
  it('never invents a route or drops one', () => {
    const all = [o('short', 'Ghost', true), o('short', 'Ghost', true), o('short', 'Ghost', true)];
    const out = learnedOrder('short', R('Gemma', 'NVIDIA'), all);
    expect(out.map((r) => r.name).sort()).toEqual(['Gemma', 'NVIDIA']); // Ghost is not a route on this phone
  });
});

describe('the suggestions from the log', () => {
  it('says nothing when everything answered', () => {
    expect(suggestions([o('weather', 'Gemma', true), o('weather', 'Gemma', true), o('weather', 'Gemma', true)])).toEqual([]);
  });
  it('names a route that keeps failing, in plain words', () => {
    const s = suggestions([o('weather', 'Gemma', false), o('weather', 'Gemma', false), o('weather', 'Gemma', true), o('weather', 'Gemma', false)]);
    expect(s).toHaveLength(1);
    expect(s[0]).toContain('Gemma answered 1 of 4 weather questions');
  });
  it('names a taught task that stopped working', () => {
    const s = suggestions([o('app', 'lesson', false), o('app', 'lesson', false)]);
    expect(s.some((x) => x.includes('taught task'))).toBe(true);
  });
});
