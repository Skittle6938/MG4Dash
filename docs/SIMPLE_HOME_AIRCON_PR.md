# Simple Home — Simplified Aircon Card

Simplifies the Climate page inside the Simple Home left pane (`SimplePane.ClimatePage`) to reduce visual clutter, unify the Fan control with Temperature, and replace the crowded 4×2 tile grid with a single row of 4 large cycling buttons.

## Summary of Changes

File modified: `app/src/main/java/app/mg4dash/ui/SimplePane.kt`

- **Removed** heated seats, heated steering wheel, and the redundant `More` tile (tapping the temperature readout or the Climate dock icon still opens the full Climate page).
- **Fan control** now matches Temperature's layout: `−` | big fan readout + `Fan` / `AUTO` subtitle | `+`, with a full-width 11-segment horizontal bar underneath for touch scrubbing.
- **Single bottom row of 4 cycling buttons (`116dp` tall):**
  1. **Power** — master HVAC on/off (long-press opens Climate Hold when enabled; `contentDescription = R.string.cd_power`).
  2. **Mode** — cycles **`Auto → A/C → Fan (vent only) → Auto`** (turns climate on in Auto if currently off; long-press still starts intermittent A/C).
  3. **Airflow** — cycles **`Face → Face+Feet → Feet → Feet+Screen → Screen → Face`** with matching outlet icons and accessibility descriptions.
  4. **Intake** — cycles **`Outside → Recirculated → Auto → Outside`** with icon + label (highlights when Recirculated is active).

## Screenshots

### Before (`v1.9.2-beta23`)
![Before](screenshots/home_simple_aircon_before.png)

### After (Default: `A/C`, `Face+Feet`, `Outside`)
![After Default](screenshots/home_simple_aircon_after.png)

### After (Cycled: `AUTO`, `Feet`, `Recirculated`)
![After Cycled](screenshots/home_simple_aircon_cycled.png)

## Verification

- **Unit tests:**
  ```bash
  ./gradlew :app:testEmulatorDebugUnitTest \
    --tests app.mg4dash.SimpleHomeTest \
    --tests app.mg4dash.SimpleHomeTouchTest
  ```
  All 18 tests passed, including `nothingCutInAnyLanguage` across all 9 supported languages.
- **Emulator:** Built `:app:assembleEmulatorDebug` (`versionName=1.9.2-beta23`, `versionCode=366`), installed and launched on `MG4Dash_1920x720`, verified cycling buttons and zero crashes in `logcat -d -b crash`.
