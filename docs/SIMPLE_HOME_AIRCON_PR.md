# Simple Home — Simplified Aircon Card

Simplifies the Climate page inside the Simple Home left pane (`SimplePane.ClimatePage`) to reduce visual clutter, unify the Fan control with Temperature, replace the crowded 4×2 tile grid with a single row of 4 large cycling buttons, and use a mode-aware hero layout.

## Summary of Changes

File modified: `app/src/main/java/app/mg4dash/ui/SimplePane.kt`

- **Removed** heated seats, heated steering wheel, and the redundant `More` tile (tapping the temperature or fan hero, or the Climate dock icon, opens the full Climate page).
- **Mode-aware hero layout:**
  - **AUTO / OFF:** Hides the Fan controls and centers a large (`132sp`) Temperature hero (`−  22° / Heating  +`).
  - **Fan only:** Hides the Temperature controls and centers a large (`124sp`) Fan hero (`−  4 / Fan  +`) with the full-width 11-segment horizontal bar underneath.
  - **A/C (manual):** Shows both Temperature and Fan controls cleanly stacked.
- **Single bottom row of 4 cycling buttons (`116dp` tall):**
  1. **Power** — master HVAC on/off (long-press opens Climate Hold when enabled; `contentDescription = R.string.cd_power`).
  2. **Mode** — cycles **`Auto → A/C → Fan (vent only) → Auto`** (turns climate on in Auto if currently off; long-press still starts intermittent A/C).
  3. **Airflow** — cycles **`Face → Face+Feet → Feet → Feet+Screen → Screen → Face`** with matching outlet icons and accessibility descriptions.
  4. **Intake** — cycles **`Outside → Recirculated → Auto → Outside`** with icon + label (highlights when Recirculated is active).

## Screenshots

### Before (`v1.9.2-beta23`)
![Before](screenshots/home_simple_aircon_before.png)

### After — A/C (Manual: Temperature + Fan)
![After A/C](screenshots/home_simple_aircon_after.png)

### After — AUTO Hero (Temperature focus)
![After AUTO](screenshots/home_simple_aircon_auto.png)

### After — Fan-Only Hero (Fan focus)
![After Fan](screenshots/home_simple_aircon_fan.png)

## Verification

- **Unit tests:**
  ```bash
  ./gradlew :app:testEmulatorDebugUnitTest \
    --tests app.mg4dash.SimpleHomeTest \
    --tests app.mg4dash.SimpleHomeTouchTest
  ```
  All 18 tests passed, including `nothingCutInAnyLanguage` across all 9 supported languages.
- **Emulator:** Built `:app:assembleEmulatorDebug` (`versionName=1.9.2-beta23`, `versionCode=366`), installed and launched on `MG4Dash_1920x720`, verified all mode transitions and zero crashes in `logcat -d -b crash`.
