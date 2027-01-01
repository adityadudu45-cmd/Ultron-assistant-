/**
 * This phone: memory, storage, cores and screen, read once from DevicePlugin.kt and turned into
 * a tier. The tier is the phone setting itself up: how many tokens Gemma may use, and whether
 * Gemma is offered at all. Pure functions, so vitest checks them.
 */
import { invoke } from '@tauri-apps/api/core';

export type DeviceProfile = {
  ramBytes: number;
  lowRam: boolean;
  freeBytes: number;
  cores: number;
  sdk: number;
  soc: string;
  screenW: number;
  screenH: number;
  dpi: number;
};

export type Tier = 'S' | 'A' | 'B' | 'C' | 'D';

/** What a tier turns on: Gemma at all, and its answer room (BrainPlugin.gemmaconfig). */
export type TierSpec = { maxTokens: number; gemma: boolean };

export const TIERS: Record<Tier, TierSpec> = {
  S: { maxTokens: 8192, gemma: true },
  A: { maxTokens: 4096, gemma: true },
  B: { maxTokens: 4096, gemma: true },
  C: { maxTokens: 2048, gemma: true },
  D: { maxTokens: 1024, gemma: false },
};

export const GB = 1e9;

/**
 * S to D from what the phone reports. Phones sold as "6 GB" report a little less (5.5–5.8 GB),
 * so every step sits 0.5 GB under its name. A phone Android calls low-RAM is always D.
 */
export function tier(p: Pick<DeviceProfile, 'ramBytes' | 'lowRam' | 'freeBytes'>): Tier {
  const gb = p.ramBytes / GB;
  const free = p.freeBytes / GB;
  if (p.lowRam || gb < 3.5) return 'D';
  if (gb >= 11.5 && free >= 8) return 'S';
  if (gb >= 7.5 && free >= 5) return 'A';
  if (gb >= 5.5 && free >= 3) return 'B';
  return 'C';
}

/** "6 GB RAM · 22 GB free → Tier B": the line Settings shows. */
export function describe(p: DeviceProfile): string {
  const gb = Math.round(p.ramBytes / GB);
  const free = Math.round(p.freeBytes / GB);
  return `${gb} GB RAM · ${free} GB free → Tier ${tier(p)}`;
}

/** The small print under "On this phone" in setup: a tier D phone is not offered Gemma. */
export function gemmaOffer(t: Tier | null, ready: boolean): string {
  if (ready) return 'Ready: Google Gemma';
  return t === 'D' ? 'Too little memory for Gemma. Use an AI key or link your PC.' : 'Google Gemma. No key, private, works offline. 2.5 GB.';
}

/** A tier's spec; a phone that could not be read (a browser, no plugin) gets the safe middle. */
export function specOf(t: Tier | null): TierSpec {
  return TIERS[t ?? 'C'];
}

let cached: DeviceProfile | null = null;

/** Read the profile once and keep it. Null in a browser, or when the plugin is not there. */
export async function deviceProfile(refresh = false): Promise<DeviceProfile | null> {
  if (cached && !refresh) return cached;
  try {
    cached = await invoke<DeviceProfile>('plugin:ultrondevice|profile');
    return cached;
  } catch {
    return null;
  }
}

/** Forget the cached profile (tests, or a re-check). */
export function resetDeviceCache(): void {
  cached = null;
}

/** Tell BrainPlugin how many tokens this tier allows. Called once when the phone app starts. */
export async function applyTier(): Promise<Tier | null> {
  const p = await deviceProfile();
  if (!p) return null;
  const t = tier(p);
  await invoke('plugin:ultronbrain|gemmaconfig', { maxTokens: TIERS[t].maxTokens }).catch(() => undefined);
  return t;
}
