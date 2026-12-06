# Changelog

Every published version of MG4Dash, newest first. English notes; each release page (https://github.com/Skittle6938/MG4Dash/releases) also has them in the other languages.

## 1.9.0 (2026-12-06)

**MG4Dash 1.9.0**: everything since 1.8.0 (the 1.8.1 betas 1 to 16, plus the latest changes). Install over 1.8.0 or any beta.

**New**
- **Android Auto map**: the phone's Android Auto screen, GPS map and guidance, right in a home screen widget, at the exact size of its slot. One touch opens it full screen. With [MG4Link 2.3.0](https://github.com/Skittle6938/MG4Link/releases/tag/v2.3.0) or later.
- **Car card**: the car as on the Vehicle page, with windows, lights, tyre pressures and gear, locking and windows at a touch, charging flap and plug animated while charging.
- **Charging and V2L history**: energy, curve, cost and place of every charge, live curve, calendar.
- **Your own images**: light and dark home backgrounds and startup screen from the USB stick, per profile, with an adjustable opacity for the widgets' background.
- **Climate shortcuts on the steering wheel**: the original climate pop-up improved (black background, calibrated set temperature, indicator lamps), and long presses on the joystick for front and rear defrost, recirculation, A/C and switching off, on every firmware. A steering wheel setting brings back the original pop-up and joystick.
- **Climate at start**: do nothing, as it was when parked, always on or always off.
- **Profile at start**, also applied after a real stop.
- **Heated seats and steering wheel** on the Climate page, in the Shortcuts and on the steering wheel stars.
- **Windows**: open, close or stop them all, position memory, calibration of each window, closing when leaving (option).
- **Battery**: battery on arrival during guidance (with MG4Link), reset of the health estimate.

**Improvements**
- **Larger text** in Settings and on the Vehicle and Energy pages, with an "i" help next to the settings.
- **The car on a real floor**, in perspective, with a reflection in side view.
- **Full throttle**: the peak power shown large at the top of the screen, in the colour of the animation.
- **Less wear on the car's memory**: far fewer writes from Dash, map cache limited to 200 MB, speed camera areas kept under control, and the SAIC debug log switched off, by far the biggest writer.
- **4G data per calendar month**, like the MG plan.
- **Pinch menu redesigned**, media settings on the Media card, Language and formats window.
- **Climate**: neutral air when the set temperature is close to the outside temperature.
- **Profile switches** faster, without a black screen.
- **Updates** more reliable on a slow network, log kept for 7 days.

**Fixes**
- Changing tracks with CarPlay (#142).
- Android Auto map cut off (#164), brightness curve (#165) and missing heated seats (#166) on SWI68.
- Side bar during a call (#161), cards in the same slot (#158).
- False "setting not applied" at start, installation of the OSM map engine (#180).

**Notable changes**
- **Maintenance mode**: MG4Dash no longer acts on anything and no longer records anything. The climate pop-up, the brightness, the bars and the SAIC debug log are back to original, and no profile is applied. Everything resumes when leaving Maintenance mode.
- The SAIC debug log is off by default. It is switched back on in Maintenance mode and when MG4Dash is uninstalled: switch to Maintenance mode before a service at the dealer.
- Uninstalling MG4Dash also brings back the original climate pop-up and SAIC bars.
- A steering wheel star set in MG4Dash to an action or to "No action" no longer has a function in the car, even in Maintenance mode or after uninstalling: set it in the car's settings to give it one again.
- Sky blue becomes the default colour (a colour already chosen is kept).
- In large display, the menu bar stays vertical (#175).
