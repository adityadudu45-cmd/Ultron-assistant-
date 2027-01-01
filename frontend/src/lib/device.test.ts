import { beforeEach, describe, expect, it, vi } from 'vitest';

const native = vi.hoisted(() => ({
  calls: [] as [string, Record<string, unknown>][],
  reply: (_c: string, _a: Record<string, unknown>): unknown => undefined,
}));
vi.mock('@tauri-apps/api/core', () => ({
  invoke: async (c: string, a: Record<string, unknown>) => (native.calls.push([c, a]), native.reply(c, a)),
}));

import { applyTier, describe as describePhone, deviceProfile, gemmaOffer, resetDeviceCache, specOf, tier, TIERS, GB, type DeviceProfile } from './device';

const phone = (ram: number, free: number, lowRam = false) => ({ ramBytes: ram * GB, freeBytes: free * GB, lowRam });
const full = (ram: number, free: number): DeviceProfile => ({
  ...phone(ram, free),
  cores: 8,
  sdk: 35,
  soc: 'Qualcomm SM8650',
  screenW: 1080,
  screenH: 2400,
  dpi: 420,
});

beforeEach(() => {
  native.calls = [];
  native.reply = () => undefined;
  resetDeviceCache();
});

describe('the tier a phone lands in', () => {
  it('reads the numbers the phone really reports, a little under the name on the box', () => {
    expect(tier(phone(5.7, 22))).toBe('B'); // a "6 GB" phone reports ~5.7 GB
    expect(tier(phone(7.6, 30))).toBe('A'); // a "8 GB" phone
    expect(tier(phone(11.6, 60))).toBe('S'); // a "12 GB" phone
    expect(tier(phone(4.1, 10))).toBe('C');
  });
  it('takes the free space into account', () => {
    expect(tier(phone(11.6, 5))).toBe('A'); // 12 GB of RAM but only 5 GB free: not S
    expect(tier(phone(7.6, 4))).toBe('B'); // 8 GB of RAM, 4 GB free: not A
    expect(tier(phone(5.7, 1.5))).toBe('C'); // no room for the 2.5 GB model
  });
  it('sends a low-RAM phone and anything under ~3.5 GB to D; a "4 GB" phone is C', () => {
    expect(tier(phone(3.7, 30))).toBe('C'); // a "4 GB" phone reports ~3.7 GB
    expect(tier(phone(3.4, 30))).toBe('D');
    expect(tier(phone(8, 30, true))).toBe('D'); // Android itself says low-RAM
  });
  it('writes the line Settings shows', () => {
    expect(describePhone(full(5.7, 22))).toBe('6 GB RAM · 22 GB free → Tier B');
    expect(describePhone(full(11.6, 60))).toBe('12 GB RAM · 60 GB free → Tier S');
  });
  it('does not offer Gemma to a tier D phone, and says why', () => {
    expect(gemmaOffer('D', false)).toBe('Too little memory for Gemma. Use an AI key or link your PC.');
    expect(gemmaOffer('B', false)).toContain('2.5 GB');
    expect(gemmaOffer('D', true)).toBe('Ready: Google Gemma'); // already downloaded: nothing to gate
  });
  it('keeps the same limits the doc lists', () => {
    expect(TIERS.S.maxTokens).toBe(8192);
    expect(TIERS.D.gemma).toBe(false);
    expect(TIERS.C.maxTokens).toBe(2048);
    expect(specOf(null)).toEqual(TIERS.C); // unread phone: the safe middle
  });
});

describe('reading the phone and applying its tier', () => {
  it('reads the profile once and keeps it', async () => {
    native.reply = () => full(5.7, 22);
    const a = await deviceProfile();
    const b = await deviceProfile();
    expect(a).toEqual(b);
    expect(native.calls.filter(([c]) => c === 'plugin:ultrondevice|profile')).toHaveLength(1);
  });
  it('is null in a browser, and applyTier changes nothing', async () => {
    native.reply = () => {
      throw new Error('plugin not found');
    };
    expect(await deviceProfile()).toBeNull();
    expect(await applyTier()).toBeNull();
    expect(native.calls.some(([c]) => c.includes('gemmaconfig'))).toBe(false);
  });
  it('tells BrainPlugin the max tokens of the tier: 6 GB phone → 4096, 3 GB phone → 1024', async () => {
    native.reply = () => full(5.7, 22);
    expect(await applyTier()).toBe('B');
    expect(native.calls.find(([c]) => c === 'plugin:ultronbrain|gemmaconfig')?.[1]).toEqual({ maxTokens: 4096 });

    resetDeviceCache();
    native.calls = [];
    native.reply = () => full(3, 8);
    expect(await applyTier()).toBe('D');
    expect(native.calls.find(([c]) => c === 'plugin:ultronbrain|gemmaconfig')?.[1]).toEqual({ maxTokens: 1024 });
  });
});
