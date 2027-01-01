# What changed in this build

Three things were added to Ultron-assistant- for Android, on top of the source you sent:

1. **Device tier — the phone sets itself up from its RAM and storage.**
2. **A self-improving loop — an outcome log, a learned route order, and suggestions.**
3. Wiring and tests for both.

The UI is the same PhoneHud. The only visible additions are one line in the first-run screen
("6 GB RAM · 22 GB free → Tier B") and a **This phone** page in Settings.

## New files

| File | What it is |
|---|---|
| `android/src-tauri/gen/android/app/src/main/java/com/ultron/phone/DevicePlugin.kt` | Tauri plugin with one command, `profile`: total RAM, low-RAM flag, free storage, cores, Android version, SoC, screen. |
| `frontend/src/lib/device.ts` | `tier()` (S to D), `TIERS` (max tokens, Gemma on/off), `describe()`, `deviceProfile()`, `applyTier()`, `gemmaOffer()`. |
| `frontend/src/lib/device.test.ts` | 9 tests: boundaries, the 6 GB phone reporting 5.7 GB, free-space rules, caching, applyTier → gemmaconfig. |
| `frontend/src/lib/outcomes.ts` | The outcome log (`ultron.outcomes` in localStorage, last 400): class, route, ok, ms. `routeStats()`, `bestRoutes()`. |
| `frontend/src/lib/outcomes.test.ts` | 6 tests: roundtrip, cap, broken storage, stats, best routes. |
| `frontend/src/lib/learnedRouter.ts` | `intentClass()` (weather, news, search, memory, reminder, message, app, picture, long, short, question), `learnedOrder()` (best route first after 3 outcomes), `suggestions()`. |
| `frontend/src/lib/learnedRouter.test.ts` | 18 tests: classes, order, per-class learning, no invented routes, suggestions. |

## Changed files

| File | Change |
|---|---|
| `android/src-tauri/src/lib.rs` | `device()` plugin builder, registered in `run()`. |
| `android/src-tauri/build.rs` | Declares `ultrondevice` (`profile`) and adds `gemmaconfig` to `ultronbrain`. |
| `android/src-tauri/capabilities/default.json` | Adds `ultrondevice:default`. |
| `.../BrainPlugin.kt` | `gemmaconfig` command + `GemmaConfigArgs`; Gemma's `maxNumTokens` now reads the `maxtokens` pref (default 4096) instead of the hardcoded 4096; changing it closes a loaded engine so the next answer reloads with the new size. |
| `frontend/src/components/PhoneSetup.tsx` | Shows the tier line; a tier D phone gets "On this phone" disabled with the reason. |
| `frontend/src/components/PhoneSettings.tsx` | New **This phone** page: profile, tier, what it runs, "What I've learned" (best routes, suggestions, Forget button). New menu row. |
| `frontend/src/pages/UltronPage.tsx` | `applyTier()` once at start; the standalone answer loop runs `learnedOrder(cls, alone)` and records an outcome for each route tried; instant commands, routines, lessons, notices and the linked PC are recorded too. |
| `frontend/src/components/PhoneSettings.test.tsx` | Updated topic list; new render test for the This phone page. |
| `android/README.md` | Documents the tier table and the learning loop. |

## How the tier is decided

| Tier | The phone | Gemma | max tokens |
|---|---|---:|---:|
| S | RAM ≥ 11.5 GB and free ≥ 8 GB | yes | 8192 |
| A | RAM ≥ 7.5 GB and free ≥ 5 GB | yes | 4096 |
| B | RAM ≥ 5.5 GB and free ≥ 3 GB | yes | 4096 |
| C | RAM ≥ 3.5 GB | yes | 2048 |
| D | under 3.5 GB, or Android's low-RAM flag | no | 1024 |

(The steps sit 0.5 GB under the box name because a "6 GB" phone reports about 5.7 GB.)

## Build (unchanged commands)

```
cd frontend && npm run build:tauri
cd ../android && ../frontend/node_modules/.bin/tauri android build --apk --debug --target aarch64
```

Needs JDK 17, Android SDK (platform 35, NDK 27) and Rust's Android targets, as before.
