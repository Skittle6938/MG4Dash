# MG4Dash v2 — Architecture & 60 fps MT2712 Overhaul

MG4Dash v2 is a clean modular refactoring of `Skittle6938/MG4Dash` preserving **100% of features, SWI68/133/165/173/A9 compatibility, Bridge P v4/A9 wire protocols, Rescue v27, `SettingsBackup` FORMAT=1, `LegacyRadioImporter`, 10-language i18n, and all unit tests**.

## Monolith Decomposition (Measured Line Counts)

| File | Before | After | Reduction | Extracted Modules |
|---|---:|---:|---:|---|
| `car/CarBridge.kt` | 2,343 | **921** | −60.7% | `SaicHvacWindowGuard`, `SaicHvacWindowParser`, `CarCapabilityProber`, `HvacLimitsProber`, `CarHvacCommands`, `CarHoldStore`, `FullscreenRecovery` |
| `MainActivity.kt` | 2,346 | **1,007** | −57.1% | `HomeFloatHost`, `EmbeddedMapAppController`, `PowerTelemetrySampler`, `HomeTouchCoordinator`, `HomeBuildSpec`, `HomeConnectionsHost`, `HomeEnergyPresenter`, `HomeHost`, `PageRouter` |
| `pages/EnergyPage.kt` | 1,127 | **478** | −57.6% | `EnergyBmsRepository`, `EnergyChargesSection`, `EnergyConsumptionSection`, `EnergySimplePanels`, `EnergyFullPanels` |
| `ui/ShortcutsPanel.kt` | 1,321 | **571** | −56.8% | `GlobalTopStripOverlay`, `ShortcutsBrightnessBar`, `ShortcutsModalDialogs`, `ShortcutTileView` |
| `settings/SettingsActivity.kt` | 1,311 | **604** | −53.9% | `SettingsUiKit`, `UpdateAllCoordinator`, `HomeReplacementController`, `SettingsTabs` |
| `ui/Dock.kt` | 923 | **445** | −51.8% | `DockPolicy`, `EscIndicatorWatcher`, `ProjectionLauncher`, `DockWifiBadge` |
| `media/MediaHub.kt` | 2,925 | **1,588** | −45.7% | `CarAudioSourceCoordinator`, `ProjectionRelay`, `SourcePolicyEngine`, `WheelInterceptController` |
| `radio/RadioEngine.kt` | 1,973 | **1,494** | −24.3% | `RadioScanController`, `RadioArtworkCache`, `RadioSubtitleFilter` |

## Key Architectural & Cleanup Improvements
- **Zero inverted `car -> ui` dependency**: `CarBridge` invokes `FullscreenRecovery` wired once in `LauncherApp.startAll()`.
- **Unified Audio Source & Cluster state**: `CarAudioSourceCoordinator` is fed by `MediaHub.emitNow()` (every `_now.value` update) and `watchAudioSource()`; `ClusterOverlay` reads it first instead of polling `getCurrentSource()` / `getActiveSessions()` every 500 ms.
- **Dead code & standalone MG4Radio cleanup**: Removed `Panes.java`, 28 unused resource files (`rd_*.xml` ×25, `card_tile.xml`, `dock_tint.xml`, `ic_sc_big.xml`), 193 strictly unused i18n keys (`2,189 → 1,996` × 10 locales), obsolete `listenRdsText`/`cachedDabArt`/`TILE_LOGO`/`PENDING_KEY`/`UpdatePrompt.offered`, and unified triplicated `LogoBack` onto `app.mg4dash.ui.LogoBack`.
- **Shared utilities**: Added `ui/kit/UiKit.kt` and `system/GlobalSettings.kt`.
- **Build & test hygiene**: Unified Robolectric to SDK 28 (dropped unnecessary SDK 15 jar), switched `:rescue` to `enableKotlin = false`, made `scripts/build_bridges.ps1` prefer local `keys\`.

## MT2712 (Mali Android 9, API 28, `FboCache=0/0`) 60 fps & Startup Optimizations
- Eliminated per-frame `saveLayer` / `saveLayerAlpha` FBO thrashing in `CarMotion`, `CarImage` (pre-rendered off-UI-thread reflection + thread-safe `mirrorHoles()`), `ClusterCard` (cached inverse edge-vignette `SRC_OVER` + `sharedFadeColor`), `BeamOverlay`, `HeadLights`, and `PowerFx`.
- Removed `LAYER_TYPE_SOFTWARE` from `EnergyCar` (also dropped unused `wheels` decode), `Tutorial` (`EVEN_ODD` path), `HeadLights`, `OpeningsColumn`, and `GearView`.
- Moved `CarFloor.layer()` off the main thread in `CarImage`.
- Upgraded `ClimatePage.ScreenMirror.take()` to API 28 `PixelCopy` + off-main-thread downscaling with intermediate bitmap recycling and cached `srcPoly`.
- Eliminated per-frame shader/path/array allocations in `ClimateFx`, `PlugLayer` (quantized `DashPathEffect` buckets), `LiveOrb` (no nested concave `clipPath`), `ChronoScreen` (no unconditional 60 fps redraws in `Done`), and `Clock` (cached `Regex` + `ThreadLocal<SimpleDateFormat>`).
- Reused `closeReader` executor in `PopupLeds` instead of spawning threads every 50 ms.
- Cached `Backgrounds.homeDrawable()` in memory with reused `srcRect`.
- Made `Dock.rightSide()` non-blocking on cold start using `rhd_cached` with background refresh.
