<div align="center">

<img src="docs/brand/logo.svg" width="112" alt="MG4Dash logo">

# MG4Dash

**Simply your Dash**

**English** · [Français](README.fr.md)

</div>

MG4Dash replaces the home screen of the **MG4** with a full-screen dashboard made for its 1920 × 720 screen: climate, battery and range, a map or the app of your choice, weather and media on one screen, plus pages for climate, energy, vehicle, sound and phone. Every card can be moved or swapped, and the whole look follows the car's lights in dark, light or automatic mode.

It runs on every known MG4 head unit firmware (SWI69, SWI131/132/173, SWI68, SWI133, SWI165, SWI181), in English, French, German, Spanish, Italian, Dutch, Turkish, Czech, Greek and European Portuguese, with km or miles. It is free software, made by an MG4 owner, not by SAIC / MG.

> [!NOTE]
> Latest stable version: **1.9.3** ([releases](https://github.com/Skittle6938/MG4Dash/releases)). This page describes the current version on `main`; what comes after 1.9.3 is first published as betas, which the app offers by default; turn off *Include beta versions (MG4Dash and MG4Radio)* in Settings › **System** (with *Advanced* on) to get only stable versions ([Updates](#updates-backups-and-companion-apps)).

![MG4Dash home screen](docs/screenshots/home.png)

## Contents

1. [Before you install](#before-you-install)
2. [Install MG4Dash](#install-mg4dash)
3. [First steps](#first-steps)
4. [The home screen](#the-home-screen)
5. [Cards: what each one shows](#cards-what-each-one-shows)
6. [Arrange the home screen](#arrange-the-home-screen)
7. [Shortcuts menu](#shortcuts-menu)
8. [Media, radio and Android Auto](#media-radio-and-android-auto)
9. [Pages: climate, energy, vehicle, sound, phone, trips](#pages-climate-energy-vehicle-sound-phone-trips)
10. [Settings](#settings)
11. [Look: themes, colours and brightness](#look-themes-colours-and-brightness)
12. [Profiles](#profiles)
13. [Speed camera alerter](#speed-camera-alerter)
14. [Updates, backups and companion apps](#updates-backups-and-companion-apps)
15. [Maintenance mode and going back to the SAIC home](#maintenance-mode-and-going-back-to-the-saic-home)
16. [Gestures](#gestures)
17. [Troubleshooting](#troubleshooting)
18. [Build and propose a home card (widget)](#build-and-propose-a-home-card-widget)
19. [Build MG4Dash from source](#build-mg4dash-from-source)
20. [Credits, support and licence](#credits-support-and-licence)
21. [Recovery: head unit stuck on the MG logo](#recovery-head-unit-stuck-on-the-mg-logo)

## Before you install

| You need | Why |
|---|---|
| An MG4 with the 1920 × 720 head unit | The layout is made for that screen. |
| A data connection in the car (4G or Wi-Fi) | Only for the map, weather, updates and the speed camera data. Everything about the car works offline. |

**Firmware support**: MG4Dash reads the firmware version at startup and talks to the car the way that firmware allows. A feature the firmware does not expose is hidden instead of failing.

| Firmware | Status | Notes |
|---|---|---|
| SWI69 | Tested daily by the author | Everything works, including the built-in Radio (formerly [MG4Radio](https://github.com/Skittle6938/MG4Radio)). |
| SWI131, SWI132, SWI173 | Beta, same car access as SWI69 | SWI173 reported in [#33](https://github.com/Skittle6938/MG4Dash/issues/33) and [#35](https://github.com/Skittle6938/MG4Dash/issues/35). |
| SWI68 | Beta, tested by users ([#19](https://github.com/Skittle6938/MG4Dash/issues/19)) | Climate, charging, V2L, built-in radio (via bridge) and driving aids through the stock launcher's SDK. Confirmed on R46, R59 and R67. |
| SWI133 | Beta ([#13](https://github.com/Skittle6938/MG4Dash/issues/13)) | Like SWI68; battery and range read from the car properties. Built-in radio via bridge (confirmed on R36). |
| SWI165 | Beta, tested by users ([#28](https://github.com/Skittle6938/MG4Dash/issues/28), [#37](https://github.com/Skittle6938/MG4Dash/issues/37)) | Like SWI68. On R11, built-in radio via bridge (FM, AM, DAB+, cluster and steering wheel). |
| SWI181 | Reported by a user ([#198](https://github.com/Skittle6938/MG4Dash/issues/198)) | Not identified by name yet: each feature is used if the car answers it; the climate answers through the old SDK, as on SWI68. |
| Others | Not tested | Send the compatibility report (below) to help support it. |

<details>
<summary>What differs between firmwares, and how to help support yours</summary>

- **Charge limit** (40 to 100 %): on every firmware, for the 64 and 77 kWh cars. A 51 kWh car ignores it, so it is hidden there. MG4Dash cannot stop a charge for the car: it is shut down when the car is locked.
- **Connection bars** (mobile network) need a readable T-box, so they are missing on older firmwares.
- **Old firmwares** (SWI68, SWI133, SWI165): the stock launcher opens its own climate screen; MG4Dash can come back in front of it (climate card options).
- **Built-in Radio** (formerly standalone [MG4Radio](https://github.com/Skittle6938/MG4Radio), archived after v1.6.6) is integrated into MG4Dash since v2.0.0. On SWI68, SWI133 and SWI165 R11, a bridge redirects the top bar, cluster and steering wheel to it (toggleable in Radio settings › *Stock radio*, and disabled in maintenance mode).
- **Recent web engine** (for the web app card): offered on the firmwares where it can replace the car's own.

All known MG4 firmwares share the screen and the system signature, so the same APK installs on every one of them.

To help support your firmware, open Settings › **System**, turn on *Advanced*, then *Diagnostics* › *Run the test*, and scan the QR code with your phone. It opens a pre-filled [compatibility issue](https://github.com/Skittle6938/MG4Dash/issues/new?template=compatibility.md) with a short report: versions, which car services answer and a few readings. It contains no position, VIN or account, and nothing is sent automatically.

</details>

## Install MG4Dash

1. **The first install**: copy the latest `MG4Dash-<version>.apk` from the [releases](https://github.com/Skittle6938/MG4Dash/releases) onto a USB stick, plug it into the car, open the head unit's Android system through its developer mode, and install the APK from the stick. How to turn developer mode on depends on your MG4's version: Ciro “Kankunen” Cunato's video [Find and re-enable developer mode](https://youtu.be/vcSrf5ON90U) shows it; on an older firmware, [Update the MG4 firmware using a USB stick](https://youtu.be/Vxz-bg7UuNo) first (both are also linked in [MG4Link's README](https://github.com/Skittle6938/MG4Link#updating-an-older-infotainment-firmware)). When the install ends, tap **Open** in the installer, or open MG4Dash from the list of apps. After that, everything goes through the app's buttons.
2. **Make it the home screen**: in MG4Dash, tap the **gear** on the bar, open the **System** tab and tap **Replace SAIC home** and confirm with **Replace**, then answer *Keep MG4Dash as the home screen?* with **Yes, keep it** within 30 seconds (without that tap, the SAIC home comes back on its own). MG4Dash now opens at startup and with the car's Home button.
3. **Updates** then come from the app itself: it checks for them automatically, or tap Settings › **System** › *Check for updates*, then *Install* ([Updates](#updates-backups-and-companion-apps)).

**Nothing is uninstalled.** *Replace SAIC home* only stops the SAIC home screen from being the home screen. The SAIC launcher app stays installed, and its service keeps running the camera, the audio sources and the system bar. You can go back at any time with [Maintenance mode](#maintenance-mode-and-going-back-to-the-saic-home).

> [!IMPORTANT]
> **MG4Dash Rescue**, a tiny companion app, is installed by MG4Dash itself. If MG4Dash is your home screen and does not start, freezes or keeps crashing, even right after the car starts, Rescue relaunches it, and puts the SAIC home back within one or two minutes if that is not enough. You can always get the SAIC home back yourself too, even with a frozen screen: see [Going back to the SAIC home without the screen](#maintenance-mode-and-going-back-to-the-saic-home). While it optimizes MG4Dash after an update, it shows an *Updating MG4Dash…* screen in your theme's colours. If MG4Dash is not your home screen, Rescue does nothing.

## First steps

- **The gesture tour** opens after the first install and shows the main gestures in a few steps (*Skip* closes it for good). See it again in Settings › **Home** › *Show the gesture tour*. Run it again after each stable update: each release adds gestures that are not easy to guess.
- **Long press any card** for its settings. Most settings now live where they act: in the card's window, not in the Settings page.
- **Pinch the home screen** with two fingers to choose which cards show where.
- **Slide one finger down from the top** of the screen for the shortcuts menu (fog light, ESP, driving aids, brightness…).
- Tap the gear on the bar to open Dash **settings**; a long press on it opens the car's own settings.

> Screenshots on this page are rendered on a PC with simulated data and the default settings, unless stated otherwise, with two exceptions: the cards are picked to show as many as possible, and the side bar is the narrow one (*Wide side bar*, on by default on a new install, makes it a third wider).

## The home screen

![Home screen in light mode](docs/screenshots/home_light.png)

The default home screen (*Standard* style, *Full* layout) shows, from left to right:

- **The bar**: Settings, Android Auto, Phone, Climate, Energy, Vehicle and Home, vertical on the driver's side by default. Each icon also has a long press, see [Gestures](#gestures).
- **Climate**: set temperature and outside temperature (with a snowflake at 3 °C or below: risk of ice), fan, power, A/C, AUTO, ECO, air directions and recirculation, and heated seats and wheel on equipped cars.
- **Energy**: battery % to the tenth, range, average consumption, drive mode and the regeneration gauge (*KERS*).
- **App card**: the OpenStreetMap map following the car, or another app of your choice.
- **Weather**: forecast for the car's position, by hour or by day, with the connection icons.
- **Media**: the source playing, with its picture (with MG4Radio, the FM station's logo).
- **Power or phone**: the bottom-right card; swipe it for the next one (installs updated from an earlier version also keep *Energy use* there).

MG4Dash is always full screen: the SAIC side bar and the top bar stay hidden, also during calls. During a call, the vertical bar leaves a gap where the car's call bar shows, so none of its icons is covered.

To put a picture of your own behind the cards, see [Background pictures](#background-pictures-and-startup-screen).

<details>
<summary>Climate card details</summary>

- Fan minus at the lowest speed turns the climate off; a long press on it jumps to the lowest speed, and a long press on plus jumps to the highest.
- Long press **A/C** for intermittent A/C: the compressor runs and rests in cycles; tap A/C to stop.
- Tap the temperature area for the Climate page.
- Long press the power button for [Keep climate on](#keep-climate-on).
- **Long press the card** for its settings: calibration of the displayed set point (−5° to +5°, display only), the intermittent A/C cycle times and *Resume on the next trip* (on by default; off, the cycle ends with the trip), *Heating / cooling on the card* (*Off*, *Text only*, *Text and animation*), *Air colour always neutral*, *Climate at start* (*Do nothing* by default, *As at the stop*, *Always on*, *Always off*), *Heated seats and steering wheel* (*Auto* shows what the car declares it has, or follows the battery model on firmwares that do not tell; *Yes* or *No* forces it), Keep climate on, and on old firmwares, keeping MG4Dash in front of the SAIC climate screen.

</details>

<details>
<summary>Energy card details: range, consumption sources and live power</summary>

The **range bar** is green, orange below 30 % and red below 15 %; the % at the start of the trip is marked on it.

A tap on the right half of the card changes the consumption shown, and the range follows it. A small logo says which one is shown:

| Logo | Consumption | Range |
|---|---|---|
| lightning bolt | since the last charge | energy left ÷ this consumption |
| route | current trip | same |
| live | the last km, sliding | same, it moves more |
| car | the one the car's range assumes | the car's own range |

Energy left is the charge level × estimated battery health × usable capacity when new (Energy page). A consumption not known yet (under 0.5 km) shows "—". The energy is measured every second from battery voltage × current, regeneration deducted.

**Long press the card** for its settings:

- *Live power in the energy card*: a live power bar replaces the drive mode and the gauge.
- *Voltage and current under the power bar*.
- The map layout's stack going back to the battery when plugged in.
- *Start V2L when the cable is plugged in*.
- *Record charges* (on by default) and the *Charge history* (see [Charges](#charges)).
- *Open the charge page when a cable is plugged in* and *Switch the car off on a slow charger* (once an AC charge has started, in P); both off by default.

While a charge or V2L is flowing, the card shows its live curve, with a Stop button and the price of the charge.

![Live power in the energy card, driving](docs/screenshots/home_energy_card_power_driving.png)

</details>

## Cards: what each one shows

Every place of the home screen holds one or more cards; a swipe on a place shows its next card. Long press a card for its settings.

| Card | What it shows | Long press |
|---|---|---|
| **Climate** | Temperature, fan, air, heated seats | calibration, intermittent A/C, Keep climate on |
| **Energy** | Battery, range, consumption, drive mode, regeneration; the live curve while charging | live power, voltage and current, V2L, charge history, what to do when plugged in |
| **Energy flow** | Live battery power. Arrows run towards the wheels when driving and back to the battery during regeneration, in the Energy card's power bar colours (green for regeneration and charging). The front axle is drawn only on all-wheel-drive cars and lights up when the car reports all-wheel drive; regeneration only lights the rear axle. The label says *Rear-wheel drive*, *All-wheel drive*, *Regeneration* or *At rest*. While charging or during V2L, the battery fills with a rising sweep. | *Tyres*: the pressure and temperature at each wheel (off by default) |
| **App** (map) | OpenStreetMap map following the car, or another app | default zoom, map colours, offline switch, rain radar, guidance panel; menu of apps |
| **Consumption** | Consumption curves by trip, since the last charge or over 12 months | periods, consumption at rest, clear the curve |
| **Shortcuts** | Apps and Home Assistant actions | Home Assistant settings |
| **Web app** | A web page of your choice (a Home Assistant dashboard, ABRP…) | its addresses |
| **Weather by hour / by day** | Open-Meteo forecast | weather model, fallback city |
| **Energy use** | Trip energy: driving, climate and accessories (formerly *Trip*; no longer on the default home screen of a new install) | |
| **Power** | Live kW, peak, average; full-throttle effects | MG4 XPower, effects and their sound |
| **Phone** | Favourite contacts; tap to call | |
| **Recent trips** | Current trip, previous trips, today | |
| **Driving** | Drive mode, regeneration, Custom mode steering and brake pedal, lane keeping and collision warning, changed from the card. Lane keeping offers only the modes the car itself offers; one-pedal driving is hidden on cars that do not have it | *One-pedal driving*: Auto / Yes / No |
| **Speed cameras** | Speed limit and speed camera zones; both can also show over the Android Auto card's map | [the whole alerter](#speed-camera-alerter) |
| **Guidance** | Turn-by-turn from MG4Link / Headunit Revived, and the stops Google Maps plans | |
| **Lyrics** | Lyrics of the song playing, synchronized when available; a tap opens the karaoke view | Wi-Fi only, cache, lyrics timing, floating pill and its previous line |
| **Chrono** | 0-50, 0-100 and 80-120 km/h timing, last 10 runs and records | Sport mode and climate off during a run, history, each run's power curve |
| **Voice memos** | Records voice memos, even when another screen is shown | play back, rename, delete, copy or move to a USB stick, recording settings |
| **Car** | Your car in your colours, with tyre pressures and temperatures; the indicators blink, the stop lights come on when braking and the wheels turn with the speed, in profile in the floor's reflection too; a cable plugged in for charging or V2L shows going into the charge port | animations, colours and style |
| **Android Auto** | The phone's Android Auto picture (MG4Link's extra map), with your speed, the limit and the speed camera zones over it if you turn them on; a tap opens Android Auto | |

Energy flow, Recent trips, Driving, Speed cameras, Guidance, Lyrics, Chrono, Voice memos and Android Auto only show where you place them, from the home screen's edit mode.

<details>
<summary>Android Auto card</summary>

With [MG4Link](https://github.com/Skittle6938/MG4Link) and its *Extra map*, the phone draws a second Android Auto picture straight into the card, at the card's exact size, while MG4Link's own screen is not in front. A tap opens Android Auto full screen. Until the picture is there, the card says why:

- *Waiting for Android Auto. Touch to open it.*
- the extra map goes to the cluster: choose *Other app* in MG4Link (*Extra map › Where to show it*);
- *Extra map* is off in MG4Link;
- the phone isn't sending the extra map;
- *Needs a recent MG4Link*.

The card needs MG4Link 2.2.8-beta13 or later; the reasons above come with MG4Link 2.2.8-beta26 or later.

Your speed, the speed limit and the speed camera zones can show over this map: see [Speed and zone on the map](#speed-and-zone-on-the-map).

</details>

| | | |
|---|---|---|
| ![Recent trips card](docs/screenshots/card_trips.png) | ![Speed cameras card](docs/screenshots/card_radar.png) | ![Guidance card](docs/screenshots/card_nav.png) |

<details>
<summary>App card: the map, another app, full screen and the detached window</summary>

- **Map**: follows the car, north up or heading up (tap the recenter button again). At rest a one-finger swipe changes card; touch the map once to wake it (its outline lights up), then one finger moves it and two fingers zoom. Without a data connection the map stays while the area is in the tile cache, then home can switch to the energy card (optional).
- **Rain radar** (*Rain radar*, off by default, in the App card's long press): rain from RainViewer over the map, refreshed every 10 min while the map is shown (a little mobile data). *Default map zoom* is set there with − / +.
- **Another app**: long press the card and pick the OpenStreetMap map, one of the last 3 apps or *Other app…*, for example ABRP or Waze. It runs live inside the card and rests and wakes like the map.
- **Full screen**: a double tap enlarges the card over the screen; a double tap, Home or any bar button brings it back.
- **Detached window** (off by default): in the edit mode, *Double tap* set to *Window* in the App card's place makes the double tap take the card out of its place into a window over home. Long press it › *Move / resize* to move it, pull a corner or a side, or use two fingers, then OK.
- **Turn-by-turn**: with [MG4Link](https://github.com/Skittle6938/MG4Link) or another Headunit Revived-based app, the next manoeuvre shows over the map. The stock Android Auto app does not give this information. *Guidance panel* (on by default, App card's long press) turns that panel off; the guidance still shows on the Guidance card. When MG4Link also sends the stops Google Maps plans, the **Guidance** card shows them under the guidance: time and distance of each leg, arrival time, battery on arrival and at departure, charging time. The tall place lists every stop; the medium place shows the next charger, a line for the stops left out and the destination; the small place shows the next stop. A touch on the small or medium card opens the whole route.

| EV route planner in the App card | Navigation banner over the map |
|---|---|
| ![EV route planner in the App card](docs/screenshots/home_map_app_planner.png) | ![Navigation banner](docs/screenshots/home_map_layout_nav.png) |

</details>

<details>
<summary>Consumption, shortcuts and web app cards in detail</summary>

- **Consumption**: a tap goes to the next period: since the last charge, current trip, or the last 12 months. The dashed line is the average (energy out of the battery minus regeneration, over the distance). *Regen* shows the energy recovered and the part of the distance it powered.
- **Shortcuts**: apps or Home Assistant actions (scripts, automations, scenes, gate, garage door…), 4 to 32 by the size of the place. Tap an empty slot or long press a slot to change it. A Home Assistant shortcut shows its live state under its name; a command can *Ask for confirmation first* in a big window before it is sent (gate, garage door…). The Home Assistant address and token are in the card's long press › *Home Assistant settings*, or Settings › **Car** › *Home Assistant*: type them with Dash's keyboard, or import them from a `mg4dash_ha.txt` file at the root of a USB stick (address on one line, token on another).
- **Web app** (off by default): place it in the edit mode and touch its *Web address* option for its list of addresses. At rest it behaves like the other cards; touch it once to use it as in a browser. On the car the page is shown by *MG4Dash Web*, a small app embedded in MG4Dash (Android refuses web pages to an app with system rights). Many recent sites need the [recent web engine](#updates-backups-and-companion-apps).

| Consumption | Shortcuts |
|---|---|
| ![Consumption card](docs/screenshots/home_map_layout_consumption.png) | ![Shortcuts card](docs/screenshots/home_map_layout_shortcuts.png) |

</details>

## Arrange the home screen

**Choose the cards of each place**: pinch the home screen with two fingers, or Settings › **Home** › *Edit the layout and the widgets*. Each place has its own block, headed by its size (large, medium or small place):

- **Cards | Media**: the place shows its cards in turn, or the media alone (the media then uses the swipes for its sources and tracks);
- touch a card's tile to show it there or remove it; the number on a tile gives the swipe order (a card is in one place at a time, the climate included);
- under the tiles, the place's options: the App card's app, the web app's addresses, what a *Double tap* does (*Full screen* or *Window*), how long a page stays awake after a touch, and the *Connection bar* there;
- **Default** puts the layout back as it was; **Done** or the Home key closes the edit mode.

![Edit mode](docs/screenshots/edit_cards.png)

**Cards offered**: Settings › **Home** › *Cards offered…* (with *Advanced* on) lists every card, in three columns sorted by name. Untick the ones you never use: they leave the home screen and the edit mode, and come back where they were when ticked again. On a new install, *Energy use* is unticked here: tick it to place it from the edit mode.

![Cards offered](docs/screenshots/cards_offered.png)

**Home styles** (Settings › **Home** › *Home style*):

- **Standard**: eight layouts: *Full* (default), the map on the right, left or in the centre, a big square on the left or right, a band at the top or bottom.
- **Large display** (*Grand affichage*): everything a third bigger, with stronger contrast. Seven layouts of two to four places (*Four* by default).
- **Simple**: three columns, nothing under 28 px, no cards to choose. Next to the driver, the climate, the driving and the energy, changed by a swipe or the tabs (*Left pane* chooses them and the one shown at the start). In the middle, by itself, the charge, Android Auto's picture during guidance, the next turn or the forecast, and below it the time, the connections and the weather. On the other side, the media and, below it, up to three shortcuts: an app, a Home Assistant action, a contact to call or a tile of the shortcuts menu, with the car's state (hold their place to choose). The bar stays on the driver's side, wide.
  - In the climate pane, one button goes through AUTO, A/C and A/C off (hold it for intermittent A/C), and the next one through the air directions. The fan reads *AUTO* while the car sets it. Hold the temperature to calibrate it and, on equipped cars, to hide the heated seats and steering wheel row.
  - Over Android Auto's picture, your speed, the limit and the speed camera zones can show: see [Speed and zone on the map](#speed-and-zone-on-the-map).

In **Settings › Home › Page layouts**, choose **Match home**, **Simple** or **Full** separately for Climate, Phone, Energy and Vehicle. By default, only the Simple home opens these pages with three panes. Tap a bottom tab or swipe either side pane. The controls stay on the driver's side.

![Simple home](docs/screenshots/home_simple.png)

| Climate, in three panes | Energy |
|---|---|
| ![Climate, in three panes](docs/screenshots/simple_climate.png) | ![Energy](docs/screenshots/simple_energy.png) |
| **Vehicle** | **Phone** |
| ![Vehicle](docs/screenshots/simple_vehicle.png) | ![Phone](docs/screenshots/simple_phone.png) |

| Large display, *Four* | Standard, map on the right |
|---|---|
| ![Large display, four places](docs/screenshots/big_quad.png) | ![Standard, map on the right](docs/screenshots/home_map_layout.png) |

The **bar** can be vertical on the driver's side (default), forced left or right, or horizontal at the bottom with the clock; *Wide side bar* gives it the Large display's bigger bar and icons, about a third wider (Settings › **Home** › *Bar*). It is on by default on a new install.

## Shortcuts menu

![Shortcuts menu](docs/screenshots/shortcuts_menu.png)

Slide one finger down from the very top of the screen. The panel follows the finger, over every MG4Dash screen and over other apps, Android Auto included. Slide it back up or touch beside it to close it.

- Each tile sends one command and shows the car's state: rear fog light, switch the car off (refused while driving), ESP, driving aids, rear defrost, drive mode, and to add: regeneration, one pedal, climate, battery preheat, charge limit (64 and 77 kWh cars), heated wheel, left and right heated seats (with their level), doors, charge lock, V2L, lane keeping and ACC / TJA (one icon per mode, on cars that have them), screen off, profile, speed cameras, Wi-Fi, Bluetooth, towing mode (cars with parking sensors) and the engine sound of MG4Zorst when it is installed. Tiles the car does not support are not offered.
- **Long press** the menu to choose its tiles. In this edit mode, the brightness bar is a tile of its own: touch it to hide or show the bar.
- **Screen brightness** under the tiles, with **AUTO** (see [brightness](#look-themes-colours-and-brightness)).
- Settings › **Home** › *Shortcuts menu* (on by default, shown with *Advanced* on, the same for all profiles) also hides MG's fog light button with an overlay, from the head unit's next start, and gives its corner back to the bar.

## Media, radio and Android Auto

The media card follows the car's active source (DAB / FM radio, Bluetooth, USB, Android Auto, CarPlay) and other apps playing music on the head unit.

- **Swipe** up / down for the next source, left / right for the next / previous track.
- **Tap the source name** for the source menu: it lists only the sources available now.
- **Tap the picture** to open the source's app (for MG4Dash's web app, its page); **long press play / pause** for the Sound page.
- **Long press the card** for its settings, by category: source and playback at startup, *Pause when leaving READY*, *Hide the album art*, MG4Radio's bands, and the FM station logos.
- **Station logos**: with MG4Radio, the FM station's logo (and the DAB+ station's) shows on the card, *On the right* or *As a watermark*; see-through logos get a background. The logos' options set the FM country (*Automatic* from the position, or a country), switch their download off, and show how many are kept, with *Clear all*.
- **Open Android Auto from anywhere**: with a phone connected, slide one finger in from the left or right edge of the screen.

**At startup** (long press the media card): the *Source at startup* is *Automatic* by default (back to the last source still available), the car's choice, or a fixed source. A fixed source (Android Auto, Bluetooth or USB) that is late or drops comes back on the card once it is there again for 5 s, unless you picked another source in the meantime. *Playback at startup* resumes as when the car was switched off, always paused or always playing. The startup sequence and the startup sound wait until the car is really in use: screen on, and READY, or playback started by you (unlocking or opening a door is not enough). Opening the boot of a locked car plays nothing ([#133](https://github.com/Skittle6938/MG4Dash/issues/133)). *Pause when leaving READY* (off by default) pauses playback when the car leaves READY; it plays again when READY comes back.

### Built-in Radio (formerly MG4Radio)

Since **v2.0.0**, the radio is built directly into MG4Dash (standalone [MG4Radio](https://github.com/Skittle6938/MG4Radio) stopped at v1.6.6; existing favourites and settings are imported automatically).

- **Bands & favourites**: DAB+ and FM (optional AM in media card settings). Switch between **Favourites** and **All** stations; steering wheel, home media card and ◀ ▶ follow the active list. Favourites track their station across cities (DAB+ multiplex codes/city names and FM RDS PI codes).
- **Scan & tuning**: FM/AM scan with seek and live station list, DAB+ refresh, and a manual tuning ruler with favourite dots.
- **Station logos**: FM logos are fetched once from the [FM-DX logo collection](https://tef.noobish.eu/logos/) (fallback RadioDNS) using the RDS PI code and country from MG4Dash, then cached locally (up to 10 MB). In DAB+, slideshows show for 5 minutes before falling back to the station logo.
- **Auto FM** (off by default, Radio settings › **DAB+**): switches to a previously heard FM frequency when DAB+ drops out, then retries DAB+ periodically.
- **Reception & cluster**: 4-bar DAB+ signal indicator, readable station names, and optional station artwork on the instrument cluster (`SWI68`/`SWI133`, supports `com.allgo.app.androidauto.CLUSTER_YIELD`).
- **Look & settings**: follows MG4Dash's dark/light/Auto mode, Soft/Classic style and 24 colours. On `SWI68`/`SWI133`/`SWI165 R11`, Radio settings › **Stock radio** controls replacing the stock radio via the bridge (off in maintenance mode).

| DAB+ favourites | FM favourites & ruler | Light mode (all stations) |
|---|---|---|
| ![Built-in Radio DAB+](docs/screenshots/radio_dab.png) | ![Built-in Radio FM](docs/screenshots/radio_fm.png) | ![Built-in Radio light mode](docs/screenshots/radio_light.png) |

### Synchronized lyrics

Place the optional **Lyrics** card from the home screen's edit mode. When a song is not cached, MG4Dash sends its artist, title and duration to LRCLIB to find synchronized or plain lyrics. Downloaded lyrics are cached on the head unit; the cache size and Wi-Fi-only option are in the card's long-press settings, and cached songs remain available offline. The radio (FM, AM, DAB) has no lyrics. The text size follows the place and the song, the next line is as big as the current one, and *Lyrics timing* (0.4 s early by default, in 0.1 s steps) shows each line a little before it is sung. In MG4Control, create a custom shortcut with **Send a broadcast**, action `app.mg4dash.action.TOGGLE_LYRICS_OVERLAY`, and MG4Dash as the target app to toggle the floating lyrics pill from a steering-wheel button or shortcut bubble.

<details>
<summary>Steering wheel, other apps and the Android Auto button</summary>

- **Steering wheel** left / right change track on the source shown, apps included. The car still hands these buttons to its last own source (often the radio); MG4Dash puts the radio back on its station and returns to the app at once.
- **Other apps** playing music (MG4Link, SimpMusic…) are offered as sources. Switching to an app sends it play, leaving it pauses it.
- **The Android Auto button of the bar** opens the original Android Auto, CarPlay or another app such as MG4Link: long press it to choose.
- With **MG4Radio**, DAB and FM can be two separate sources, and the AM band can be added where the car's radio has it (media card's long press): it is then a source too.
- A **startup sound** of your own (an audio file from a USB stick or the internal storage, 30 s and 20 MB at most) can play when the car starts, with its own volume (Settings › **Look** › *Startup sound*).

</details>

## Pages: climate, energy, vehicle, sound, phone, trips

### Climate

![Climate page](docs/screenshots/climate.png)

The car's real dashboard, with the air flowing from its vents: orange when it heats, blue when it cools, faster as the fan goes up. Touch the windscreen, face or feet to choose where the air goes. The glass panels hold the temperature and fan on the driver's side, and AUTO, A/C, ECO, recirculation and defrost on the other. On equipped cars the front seats and the steering wheel glow with their heat, the seats with their level; a touch on the wheel, or on the button at its centre, turns its heat on or off. The buttons are told by icons, the same size in every language. A long press on the picture switches between left- and right-hand drive. In the light theme it is a day picture. Open it from the bar's fan button or the temperature area of the climate card.

![Climate page, light theme](docs/screenshots/climate_light.png)

### Climate pop-up on the steering wheel

Set a star's short press to *Climate pop-up* (Settings › **Car** › *Steering wheel stars*): MG4Dash opens its own climate pop-up, on every firmware, and the right joystick is the climate's while it is open. The volume and the station do not move.

- **Up / down**: the temperature. **Left / right**: the fan. **Centre**: AUTO, and pressed again back to manual with the previous settings.
- **Held**: windscreen defrost (up), rear defrost (down), recirculation / automatic air (left), A/C (right), the climate off (centre). The key of each one that is on is lit.
- **By touch**: each half of a key does what it shows. AUTO held switches the climate off.

It opens on the short press only: a long or double press of the same star runs its own shortcut. Press the star again or touch the screen beside it to close it; it also closes by itself after 8 s without a press, and in reverse. While it is shown, the stars open no page and not Android Auto.

On a car where MG4Dash cannot take over, the car's pop-up stays, drawn in MG4Dash's style where it can be.

Settings › **Car** › *Steering wheel stars* › *MG4Dash joystick and climate popup* (on by default) turns all this off and gives back the car's own joystick and pop-up. They are also back in maintenance mode and after MG4Dash is uninstalled.

### Volume bar

The bar at the top when the volume changes is MG4Dash's own: half as high as the car's, with its theme and colours; a finger slides it. The car's bar is emptied meanwhile by an overlay of SystemUI. Only with MG4Dash as the home screen, and on the SystemUI versions whose bar is known (SWI69 R45, SWI132 R43, SWI173, SWI86 R14, SWI131 R27, SWI165, SWI68 R46 and R73, SWI133 R42); elsewhere the car's bar stays, and the compatibility report gives what is needed to add it. Turning it on or off can make the car's bars blink for a second. Settings › **Car** › *Steering wheel stars* › *MG4Dash volume bar* (on by default).

### Keep climate on

A camp mode for when you are away or sleeping in the car: long press the climate power button. Turn it on first in the climate card's settings (long press the card). It runs **now** (for a set time or without limit) or **at a set time**, in one or more runs.

- After a countdown, **MG4Dash locks the doors itself**: get out and take the key. Do not lock with the key fob, which switches the whole car off.
- A large status screen stays readable from outside.
- It ends after the last run, at the end of the set time or below 20 % battery, and stops when the doors are unlocked or the car drives off.
- **Never leave a child or an animal alone in the car**: the climate can stop at any time.

![Keep climate on, status screen](docs/screenshots/climhold_screen.png)

### Energy

![Energy page](docs/screenshots/energy.png)

A see-through car with its battery at its real place, filling with the charge. Battery heating sits right above it, and the charge port and cable light up when plugged in. Around it: charging (start / stop, charge limit on 64 and 77 kWh cars, current, time left, cable lock), scheduled charging, V2L (with what is left before the automatic stop), and consumption by period with the share of driving, climate, battery heating and accessories.

The charge limit also has a handle on the battery: slide it with a finger, a bubble shows the value, and it is sent when the finger leaves. The battery of the **Simple** home has the same handle.

The **battery** line under the car estimates the battery's health: while driving, MG4Dash measures the energy taken from the battery against the drop in %, and from a 15 % drop gives a dated measurement of the usable capacity. Its window (tap that line) sets the battery model and your own capacity when new. This is an estimate, not an official measurement. MG4Dash recognises the battery (51, 64 or 77 kWh) by itself from the pack voltage at rest, and shares it with MG4Link; choosing a model by hand in either app changes it in the other. *Reset the estimate* starts the health measurement again.

### Charges

Every AC and DC charge and every V2L session is recorded (energy card's long press › *Record charges*, on by default): its power curve, kWh, 10 → 80 % time, place (the nearest charging station from OpenStreetMap, else the address) and price (the Trips page's kWh price by default; per kWh, total paid or free for a given charge, asked on the card at the start of a fast charge).

- **While charging**, the energy card shows the live curve; a tap opens the charge page: power by battery level or over time, with the last charge at the same place dashed, and a button to start or stop the charge. With the three-pane Energy page, this button stops the charge after a question, and otherwise opens the Energy page.
- **Energy page › Charges**: the live charge and the last ones; *Whole history* opens the **Charge history**: sessions as cards to slide, filtered by fast, slow or V2L, and a month calendar. Each session can be renamed, priced or deleted.

### Vehicle

![Vehicle page](docs/screenshots/vehicle.png)

Your car in the centre, in your colours: touch it for the other view (three-quarter or profile), long press it for **Colours and style** (version, wheels, black roof, MG and fun colours, liveries). Tyre pressures and temperatures hang under the wheels. As on the Car card, the indicators blink, the stop lights come on when you brake and the wheels turn with the car's speed, in the floor's reflection too in profile. A label below each reading marks pressures under 2.40 bar in amber and under 2.20 bar in red. Warnings from the vehicle appear in red as “TPMS · Check”. Top right, the gear engaged (P R N D), with the parking brake telltale in P. The daytime running lights always glow softly; with the lights on, in the dark theme, the headlights, the rear lamp and the light on the road ahead come on too. On the left, drive mode, steering and brake pedal (Custom mode), regeneration and one-pedal driving, energy saving, lane keeping (only the modes the car offers for this model), emergency braking, cruise control (ACC or TJA), sign recognition and drowsiness warning, each changed with a touch, on the cars that have them. A cable plugged in for charging or V2L shows going into the charge port, in both views. On the right, range, today's trips, the car's state, and the running apps of the head unit (tap the head unit section). Right of the car, a padlock locks or unlocks the doors, and a toggle closes (up) or opens (down) all the windows, with Stop between them and *C* (*Memo* on the three-pane page) for the position you saved; the windows go down in the car's doors as they open. Where the firmware has no windows access, only the padlock stays.

![Vehicle page, light theme](docs/screenshots/vehicle_light.png)

### Sound

![Sound page](docs/screenshots/sound.png)

Open it from the Vehicle page or with a long press on play / pause. The car is seen from above in your colours, livery, roof and version. Drag the dot on the car to set balance and fader; 5-band equaliser with the car's presets or your own curve. These are the car's own settings.

### Phone

![Phone page](docs/screenshots/phone.png)

Recent calls, contacts with search and a keypad, from the phone connected over Bluetooth. Numbers are written the way the car's country does. The car's own phone screen never opens by itself, whether the call is made from MG4Dash, from the phone or answered: the screen you were on stays, and the call shows as a small card with *Hang up* (a red banner at the top of MG4Dash's screens on some firmwares). Touch it to open this page. The car's phone app stays within reach with a long press on the bar's phone icon (and with the button in the header of the full page), and Android Auto keeps its own phone screen. In three panes, the page also shows the call itself: *Answer* and *Decline* while it rings, then *Hang up* and its duration. A search with digits looks in the numbers and in the names.

### Trips

Every trip with its distance, energy and consumption. The *Price of a kWh* button gives each trip its cost. Open it from the Recent trips card.

## Settings

Tap the **gear** on the bar. Settings has four tabs, and the last one used opens next time. Beside them, the *Advanced* switch shows every setting or the everyday ones only, with the number of those the tab hides; each profile keeps its own choice. It is off on a new install and on after an update, so nothing disappears. Then comes the profile menu (*Profile: Main ▾*). Every window has the same design: a title, grouped rows, switches, a round ✕ at the top right, and a touch outside or the Home key closes it.

| Tab | What you find there |
|---|---|
| **Home** | Home style and layout, edit the layout and the cards, the gesture tour, the bar (position, wide bar), page layouts; *Advanced*: cards offered, shortcuts menu, page opened at startup (for each profile) |
| **Look** | Light, dark or automatic, background and button colours (24 each), brightness, [background pictures and startup screen](#background-pictures-and-startup-screen), startup sound; *Advanced*: night after sunset, panel outline, the learnt brightness curve |
| **Car** | One row each, with what is set now: climate, windows, steering wheel stars, speed cameras, energy and charging, battery, media and radio, weather, Home Assistant |
| **System** | *Language and formats*, 4G data, replace SAIC home, maintenance mode, updates, settings backup; *Advanced*: MG4Dash keyboard, beta versions, uninstalling, what the backup includes, diagnostics (compatibility test, log, storage and *Clean now*, *Limit the car's own system logs*) |

| Home | Look |
|---|---|
| ![Settings, Home](docs/screenshots/settings_home.png) | ![Settings, Look](docs/screenshots/settings_look.png) |
| **Car** | **System** |
| ![Settings, Car](docs/screenshots/settings_car.png) | ![Settings, System](docs/screenshots/settings_system.png) |

**Settings of a card or a page** (long press the card; most of these windows also open from Settings › **Car**):

| Setting | Where |
|---|---|
| Climate calibration, intermittent A/C, heated seats and wheel, Keep climate on, climate at start, air colour | Climate card |
| Live power in the energy card, voltage and current, V2L, charge recording and history, what to do when plugged in | Energy card |
| Source and playback at startup, pause when leaving READY, hide the album art, MG4Radio's bands, FM radio country, FM station logos | Media card |
| The app of the bar's Android Auto button | Long press that button |
| MG4 XPower, full-throttle effects and their sound | Power card |
| Map zoom, map colours, hide the zoom buttons, rain radar, guidance panel, switch to the energy widget when offline | App card (long press › gear) |
| Consumption at rest, clear a curve | Consumption card |
| Weather model, fallback city | Weather cards |
| Home Assistant address, token, test, USB import | Shortcuts card |
| Everything about the speed camera alerter | Speed cameras card |
| kWh price | Trips page |
| Battery model, capacity when new | Energy page › battery |
| Drive mode and regeneration kept by profile | Profile window |

![Climate card settings](docs/screenshots/climate_options.png)

<details>
<summary>The MG4Dash keyboard</summary>

Text fields in MG4Dash use its own keyboard with large keys (AZERTY in French, QWERTZ in German, QWERTY otherwise). Long press a letter for its accents, long press shift to keep it on, long press delete to clear the field. The web app card's page uses it too. Settings › **System** › *MG4Dash keyboard* (with *Advanced* on) goes back to Android's keyboard.

</details>

<details>
<summary>Weather: city search and models</summary>

The weather follows the car's position. Long press a weather card:

- *Fallback city* (used when the position is not known): *Current position*, or *Search for a city…*, typed with Dash's keyboard.
- *Weather model*: *Automatic* picks the best model for your region; you can also force Météo-France, European (ECMWF), German (DWD), British (Met Office), American (NOAA) or Canadian (GEM). Only force one if the forecast is often wrong.

When a refresh fails (no data connection) the last forecast stays for up to 3 hours.

</details>

<details>
<summary>4G data</summary>

Settings › **System** › *4G data* shows the car's 4G data this month: the counter starts again on the 1st, like MG's 1 GB plan. Its window shows it by use (MG4Link's and MG4Radio's own lines included) and day by day, the Wi-Fi's too, with a *Month* menu over the last 12 months, an *Alert threshold*, *Reset the counter* and *Updates on Wi-Fi only*.

</details>

<details>
<summary>Language and formats</summary>

Settings › **System** › *Language and formats* groups the *Language* (*Automatic (like the car)* or one of the nine; a chosen language no longer follows the car's), the *Units*, the *Tyre pressure* unit and the *Clock* (12 h or 24 h).

</details>

<details>
<summary>Windows: closing them when leaving the car</summary>

Settings › **Car** › *Windows*, where the car gives access to the windows:

- *Close the windows when leaving*: after a trip, when the car leaves READY in P (opening the driver's door). It arms after a *Speed reached* and / or a *Time in READY*, closes after a *Delay before closing*, with an optional *Warning beep* and its volume. *Last close* says how the last one went. If MG4Control also closes the windows, keep only one of the two on.
- *Window calibration*: only the driver's window reports its position; the three others are moved for a set time, 5 s each way by default. *Calibrate* times one (using a window switch stops it), or set its *Down* and *Up* times with the arrows by 0.1 s; *Default* puts every window back on 5 s.

The stars can also open, close or stop all the windows, and the Vehicle page has the same commands.

</details>

## Look: themes, colours and brightness

**Theme** (Settings › **Look**): **Auto** (default, follows the car's lights; the car's own day/night setting only counts at start-up, until the lights are read), **Dark** or **Light**. In Auto, *Night after sunset* (on by default) makes it dark from sunset to sunrise at the car's position, computed on the head unit. The switch waits for stable lights and fades smoothly.

**Style** (Settings › **Look**): **Classic**, with outlines and tight corners, or **Soft**, without outlines, with large corners and buttons filled when they are on. Until you choose, the Simple home is in Soft and the others in Classic; a choice then applies to every home, page and window, with the same colours.

**Colours**: 24 backgrounds and 24 button colours, the first ones on the tab and *More colours…* for the whole grid. They apply to every page and to [MG4Radio](https://github.com/Skittle6938/MG4Radio). Battery green, heating orange, cooling cyan and alert red keep their meaning.

### Background pictures and startup screen

![Home with a background picture](docs/screenshots/home_picture.png)

Settings › **Look** › *Background picture · Dark*, *Background picture · Light* and *Startup screen* each open the pictures found: JPG, PNG or WebP files at the root of the USB stick or in its `MG4Dash` folder, or in `Download/MG4Dash` in the car's memory. The one touched is copied into MG4Dash and cropped to the 1920 × 720 screen, centred and never stretched; the stick can then be removed. The first tile (*Plain colours*, or the *MG4Dash logo* for the startup screen) goes back to MG4Dash's own.

- Each profile has its own pictures; a picture no profile uses any more is deleted. They are part of the [settings backup](#updates-backups-and-companion-apps).
- *Widgets' background over a picture*: 0, 25, 50 (default), 75 or 100 %, black in the dark look and white in the light look. The map, the web app, the Android Auto, Guidance and media cards stay opaque.

![Settings, Look, the pictures' rows](docs/screenshots/settings_look_pictures.png)

**Brightness** (Settings › **Look** › *Brightness*): *Smart* is the default, *Original* is Android's own automatic mode. The car's light sensor gives Android no real reading, so the smart mode estimates the light outside from the sun's height at the car's position, the cloud cover of the forecast and the side lights. Each correction you make with the brightness bar of the shortcuts menu becomes a point of its curve.

![Smart brightness and its learnt curve](docs/screenshots/brightness_curve.png)

<details>
<summary>The brightness curve in detail</summary>

By default the curve gives 15 % at night, 35 % at dusk, 70 % on a grey day and 100 % in full sun. Leave a correction 4 s and it becomes a point; the curve stays smooth and rising. *See the curve ▾* shows it: slide a point, touch the curve to add one, select a point and *Delete this point*. **Dark | Light** picks the curve shown: each look and each profile has its own. A long press on an empty part of the graph erases this curve or both.

</details>

## Profiles

Choose one of up to five profiles at the top of **Settings** or from the *Profile* shortcut tile. In **Manage profiles**, tap the driver’s name to rename it and select the categories to apply. Under **Associated phone**, choose a paired phone. Its switch pauses or resumes automatic profile selection.

- **Dashboard** includes the layout, widgets, shortcuts, appearance (background pictures included), media and radar preferences. Leave it off to keep the dashboard already on screen.
- Dash applies **Driving aids** first, then **Driving**, **Dashboard** and **Comfort**. *Keep current* leaves an individual setting alone. *Read from the car…* copies selected readings into the editor. **Reapply profile** restores the saved values.
- **Copy from…** copies selected categories and keeps the destination’s switches. **Duplicate profile** copies the categories and their switches. You can then associate the new profile with its own phone.
- In **Settings › Car › Steering wheel stars**, assign a short, long or double press on **★ left** or **☆ right** to a profile, a Dash page, *Toggle Android Auto*, opening, closing or stopping all the windows, the heated seats or wheel (equipped cars), ACC / TJA in turn, the next lane keeping mode, a Home Assistant action if you’ve configured Home Assistant, or the [climate pop-up](#climate-pop-up-on-the-steering-wheel) (short press only).

![Profile window](docs/screenshots/profile_window.png)

## Speed camera alerter

Turn on *Speed cameras* in Settings › **Car**, with its tile in the shortcuts menu, or by placing the **Speed cameras** card on the home screen (pinch the home screen). The card shows the speed limit of the road and warns you in speed camera zones, from [OpenStreetMap](https://www.openstreetmap.org/copyright) data and, in France, the official list if you turn it on. The alerter runs while it is on, with or without its card, and its alerts show over Android Auto. A long press on its tile opens its settings.

![Speed camera alerter window](docs/screenshots/radar_window.png)

**Long press the card** for all its settings, in one window:

- **Thresholds**: a light (orange) and a strong (red) alert above the limit, in km/h, % or mixed, set with − and + or typed exactly; a GPS speed correction.
- **Display**: *Coloured speed* on the card; *Speed and zone on the map* (off by default, [below](#speed-and-zone-on-the-map)); and the *Banner over the apps*, shown only when you are over the limit in a camera zone (strong alert).
- **Sounds**: one per alert, among 9 sounds or none; touch a sound's row for its volume and its repeat.
- **Usual trips**: *Prepare my usual trips* downloads in advance the zones within 5 to 50 km around the car, so they are ready offline.
- **Speed camera sources**: *OpenStreetMap* (on by default) and the *Official list (France)* (off by default), the fixed cameras published by the French Ministry of the Interior, downloaded once a month. That list gives no direction, so a camera found only there is announced both ways; a camera in both sources is announced once.
- **While driving**: download over Wi-Fi only, and how often an area is refreshed.
- **Storage**: the space used, the data of this month, and *Clear*.

### Speed and zone on the map

![Speed, limit and camera zone over the Android Auto map](docs/screenshots/radar_on_map.png)

Turn on *Speed cameras*, then long press its card (or Settings › **Car** › *Speed cameras*) › *Display* › *Speed and zone on the map*. A small round then shows at the bottom left of the Android Auto map on the home screen, in the **Android Auto** card and in the middle of the **Simple** home during guidance:

- **Your speed**: white, orange a little over the limit, red well over it, with the thresholds you set for the alerter (it stays white with *Coloured speed* off).
- **The speed limit**, as a small sign beside it, in grey when it is estimated. Where the limit is not known, the speed shows alone.
- **A speed camera zone**: a red ring and a small camera while you are in the zone. The exact place of the camera is never shown.

It is drawn by MG4Dash over the picture, so it shows with Google Maps, Waze or any other app in it, and not in Android Auto in full screen. A touch on the map works as before. It needs MG4Link's *Extra map* ([Android Auto card](#cards-what-each-one-shows)).

## Updates, backups and companion apps

**Updates** (Settings › **System**): one line each for MG4Dash, MG4Radio and MG4Link, with the installed version. *Check for updates* checks the three at once; a line with something new gets its *Install* button, which shows the release notes and installs, also while driving (only maintenance mode blocks it). *Check automatically* (on by default) looks every day while *Include beta versions* is on (the default), or once a week without it. A new official release is also offered on the home screen. If GitHub's release list misses a new release, the newest tag is used instead. A download cut by the network goes on where it stopped; *Try again* after a failure checks GitHub afresh. With *Updates on Wi-Fi only* (in the *4G data* window), checks and downloads wait for the Wi-Fi. The published app is shrunk with R8 and its pictures and sounds are compressed: about 15 MB.

**Settings backup** (Settings › **System**): *Save to the USB stick* writes every setting, the profiles, the startup sound, the background pictures and the web addresses to `mg4dash_settings_YYYYMMDD_HHMM.json` at the root of the stick. *Include the history* (on by default) adds the trips, consumption and battery health (not the charge history, which stays on the head unit); *Include the Home Assistant token* adds the token, in plain text. *Restore…* lists the backups on the stick; MG4Dash replaces its settings and restarts.

<details>
<summary>MG4Radio, the recent web engine and uninstalling</summary>

- **[MG4Radio](https://github.com/Skittle6938/MG4Radio)** is now **built directly into MG4Dash** (standalone v1.6.6 is archived). Existing favourites and station lists are imported automatically. On SWI68, SWI133 and SWI165 R11, the bridge handles steering wheel and cluster integration.
- **Recent web engine**: a further line installs Chromium 138 over the car's own WebView (Chromium 66), so that today's sites open in the web app card (ABRP, Waze…). It is a 243 MB download from [MG4Dash-WebView](https://github.com/Skittle6938/MG4Dash-WebView), best over Wi-Fi. *Back to the original* puts the car's engine back; site data is lost either way.
- **Uninstall**: *Uninstall MG4Dash, MG4Radio or MG4Link…* on the same page, then *Hold to uninstall*. For MG4Dash, it puts the SAIC home back first, then removes MG4Dash, its rescue app and all its settings; MG4Radio and MG4Link stay installed. Reinstalling MG4Dash afterwards means a [first install](#install-mg4dash) again, from a USB stick.

</details>

## Maintenance mode and going back to the SAIC home

![Settings, System](docs/screenshots/settings_system.png)

Settings › **System** › **Maintenance mode** puts the SAIC home screen back in one tap, exactly as before: for a dealer visit or a problem.

- **Back to MG4Dash**: slide **three fingers** down from the top of the screen, over the SAIC home or any app, and tap **Back to MG4Dash** on the small banner. Choosing MG4Dash as the home app in Android's settings works too.
- While in maintenance mode, nothing of MG4Dash reacts: a shortcut or another app that opens one of its screens has it close at once.
- **Opened from another launcher's app list**, MG4Dash runs as a normal app and the SAIC home stays the home screen.
- If MG4Dash crashes 3 times within 3 minutes, the SAIC home comes back by itself.

**Going back to the SAIC home without the screen** (frozen or not answering), with MG4Dash Rescue:

- **Wait**: Rescue spots a frozen or crashing home screen and puts the SAIC home back within one or two minutes.
- **Steering wheel**: hold **both star buttons together for 10 seconds**. This works from the start of the car, even if MG4Dash is frozen.
- **USB stick**: plug in a USB stick with an empty file named `mg4dash_rescue.txt` at its root.

After each return, Rescue checks that the Home button really opens the SAIC home. Come back to MG4Dash with three fingers down › *Back to MG4Dash*.

## Gestures

The most useful ones; the [gesture tour](#first-steps) shows them on screen.

| Gesture | Where | What it does |
|---|---|---|
| Long press | any card | its settings |
| Pinch with two fingers | home screen | choose the cards |
| One finger down from the top | anywhere | shortcuts menu |
| One finger in from the left or right edge | anywhere | Android Auto, when a phone is connected |
| Long press | Android Auto button | Android Auto, CarPlay or another app |
| Long press | gear | the car's settings |
| Swipe | a card place | next card |
| Swipe up / down, left / right | media card | next source, next / previous track |
| Double tap | App card, web app | full screen, or detach as a window |

<details>
<summary>All gestures</summary>

- Long press "Home" in the bottom dock: installed apps. Long press the clock: clock or Wi-Fi settings.
- Bar: a tap on Vehicle, Climate, Energy, Phone or the gear opens Dash's page, a long press the car's own screen, whatever the home style.
- Tap the temperature area: Climate page. Long press fan minus: lowest fan speed. Long press A/C: intermittent A/C.
- Long press play / pause: Sound page. Tap the media card's source name: source menu.
- Tap a segment of the regeneration gauge: regeneration level; long press: one-pedal driving, on cars that have it.
- Swipe the weather card: by hour ↔ by day.
- Long press a shortcut: edit it. Long press a phone favourite: change it.
- Tap the connection icons: the connections in detail; the panel closes by itself after 10 s without a touch. Long press them: choose which show (USB-A and USB-C are off by default).
- Steering wheel stars: set in Settings › **Car** › *Steering wheel stars* (short, long or double press: a page, *Toggle Android Auto*, a profile, the windows, the climate pop-up…). A star left on the camera in the car's own settings opens the 360 camera.
- Guidance card in a small or medium place: a touch opens the whole route.
- Two fingers down from the top over another app: back to MG4Dash's home. Three fingers over MG4Link's projection end its session.
- App card or web app: a touch wakes it (lit outline); long press: *Back*, *Move / resize* when detached, and what it shows.
- Map recenter button: follow the car again; press again for north up or heading up.

</details>

## Troubleshooting

<details>
<summary>"Phone is starting…" after an update</summary>

That is Android's own waiting screen, shown while MG4Dash is stopped and optimized after an update (about 50 seconds). An *Updating MG4Dash…* screen replaces it. MG4Dash comes back by itself.

</details>

<details>
<summary>MG4Dash no longer starts after an install</summary>

MG4Dash Rescue repairs it by itself: it recompiles and relaunches MG4Dash, and puts the SAIC home back if that is not enough. If the screen stays frozen, hold both star buttons for 10 seconds, or plug in a USB stick with an empty `mg4dash_rescue.txt` ([more](#maintenance-mode-and-going-back-to-the-saic-home)). To remove MG4Dash: Settings › **System** › *Uninstall MG4Dash, MG4Radio or MG4Link…* (with *Advanced* on), then *Hold to uninstall*.

</details>

<details>
<summary>The SAIC home or a launcher chooser shows instead of MG4Dash</summary>

After an install, Android may ask which home to use: choose MG4Dash and *Always*. After a crash loop, MG4Dash's crash guard puts the SAIC home back; open MG4Dash from three fingers down › *Back to MG4Dash*.

</details>

<details>
<summary>A feature is missing on my car</summary>

The firmware probably does not expose it (see [Before you install](#before-you-install)). Tap *Run the test* (Settings › **System**, *Advanced* on, *Diagnostics*) and scan its QR code with your phone to open the issue it prepares.

</details>

<details>
<summary>Report a bug with the log</summary>

MG4Dash keeps its log on the head unit for 7 days (20 MB at most), across switching the car off, restarts and crashes. Official releases keep only the errors; turn on *Whole MG4Dash log* in the same panel before reproducing a problem. Settings › **System** › *Diagnostics* › *Log* (with *Advanced* on) shows the latest lines; *Export to the USB stick* writes `mg4dash_log_YYYYMMDD_HHMM.txt` with the compatibility report, Android's own records of MG4Dash's crashes and freezes (ANR) and of system restarts, the last crash's whole stack, then the log kept. Above 20 MB it is zipped, so it can be attached to a GitHub issue. *Eject the USB stick* before removing it. If the car refuses to write on the stick, the file goes to `Download/MG4Dash` in its memory.

</details>

## Build and propose a home card (widget)

A **card** (or widget) is what fills a place of the home screen. Every card follows one contract, so the home screen places it, sizes it, starts and stops it, and opens its settings on a long press, the same way for all. You only write the card.

### 1. Discuss it first

[Open an issue](https://github.com/Skittle6938/MG4Dash/issues/new?template=feature.yml) before coding: what the card shows, why it helps while driving, what it does in each size, and which data it needs (car, network, another app). We agree on the behaviour and the implementation choices there, so the pull request is quick.

### 2. The pieces you use

| Piece | File | Role |
|---|---|---|
| `HomeCard` | `app/src/main/java/app/mg4dash/cards/HomeCard.kt` | The contract: `card`, `view`, `place()`, `shown()`, `options()`, plus `optionsClosed()`, `framed` and `pausesWithHome` when needed |
| `HomeSlots.Card` | `app/src/main/java/app/mg4dash/ui/HomeSlots.kt` | The card's identity: id, name, icon, sizes |
| `HomeCards.factories` | `app/src/main/java/app/mg4dash/cards/HomeCards.kt` | One line that creates the card |
| `CardPlace` | `cards/HomeCard.kt` | The shape of its place: `small`, `medium`, `tall`, `wide`, `big` |
| `CardScope` | `cards/CardScope.kt` | What the card follows while shown, cancelled when hidden |
| `CardPrefs` | `cards/CardPrefs.kt` | Its settings, keys `card_<id>_<name>`, per profile and in the backup |
| `CardKit` | `cards/CardKit.kt` | Margins, title, text sizes, rows, dividers, buttons, "No data yet", in theme colours |
| `OptionsPopup` | `ui/OptionsPopup.kt` | The settings window of the long press: `toggle`, `check`, `choice`, `slider`, `stepper`, `action`, `note` |
| `Windows`, `Rows` | `ui/Windows.kt`, `ui/Rows.kt` | Any other window (`show`, `confirm`, `pick`) and its rows |
| `TemplateCard` | `app/src/testEmulator/java/app/mg4dash/cards/TemplateCard.kt` | A complete card to copy, rendered by the tests |

### 3. Step by step, with the Guidance card

The **Guidance** card (`ui/NavCard.kt`) is a good real example: it shows turn-by-turn guidance and the route's stops sent by MG4Link, adapts to every size, and only follows its data while shown.

**a. Copy the template.** Copy `TemplateCard.kt` to `app/src/main/java/app/mg4dash/cards/YourCard.kt`. It contains every part, in order.

**b. Declare it** with one entry in `HomeSlots.Card`:

```kotlin
NAV("nav", R.string.wc_nav, R.drawable.ic_map, big = true, manual = true),
```

`big = true` if it can fill a place two columns wide; `manual = true` so a new card only appears where the driver puts it.

**c. Register it** with one line in `HomeCards.factories`:

```kotlin
Card.NAV to ::NavCard,
```

That is all the wiring: no change in `MainActivity` or in the edit mode.

**d. Implement the contract.**

```kotlin
class NavCard(context: Context) : FrameLayout(context), HomeCard {
    override val card = HomeSlots.Card.NAV
    override val view: View get() = this

    // Size: read the shape of the place, never the screen
    override fun place(p: CardPlace) { form = formFor(p.size) }

    // Life: follow the data only while shown; everything stops when hidden
    private val follow = CardScope()
    override fun shown(on: Boolean) = follow.set(on) {
        launch { NavRepo.nav.collect { n -> show(n, n?.arrivalBattery, n?.stops.orEmpty()) } }
    }
}
```

- `place(p)` is called before the card is first shown and when it moves. Use `p.small`, `p.medium`, `p.tall`, `p.wide`; in the Large display (`p.big`) text is already bigger by itself.
- `shown(true)`: show the data at once, then follow it. `shown(false)`: stop collectors, timers and network. It may be called twice in a row.

**e. Settings.** Store them with `CardPrefs` and show them in `options()`, as the template does:

```kotlin
private val prefs = CardPrefs(context, card)
private var showRange: Boolean
    get() = prefs.bool("show_range", true)
    set(v) = prefs.setBool("show_range", v)

override fun options(popup: OptionsPopup): OptionsPopup =
    popup.toggle(context.getString(R.string.vh_range), null, { showRange }) { showRange = it; render(CarBridge.state.value) }
```

> [!WARNING]
> `options()` is also called once when the home screen is built, only to see whether the card has settings. That window is never shown, so **start nothing in `options()`**. Something live in the window (a refresh loop) starts when its view is attached and stops when it is detached. Return `null` if the card has no settings: it then takes no long press.

**f. Texts.** Every text the driver sees goes in `i18n/strings.psv` (key, then English, French, German, Spanish, Italian, Dutch, Turkish, Czech, Greek, European Portuguese), then:

```powershell
python i18n/gen.py
```

**g. Try it in the app.** Build the emulator version, or build the car version and install its APK from a USB stick, then pinch the home screen and touch your card in a place. If it doesn't show in the edit mode, check that it is ticked in Settings › **Home** › *Cards offered* (with *Advanced* on).

### 4. Reuse, for a consistent look and behaviour

- **Colours**: only the theme's, through `CardKit` or `Themes.color(context, R.color.…)`: `text_value` for values, `text_sub` for labels, `text_title` for the title, `panel_border` for dividers, `accent_action` for the accent. Never a fixed colour: the 24 backgrounds and accents, light and dark, then work by themselves.
- **Building blocks**: `CardKit.pad`, `CardKit.title`, `CardKit.text` (17, 44, 22 and 18 sp), `CardKit.row`, `CardKit.divider`, `CardKit.empty`.
- **Windows**: `OptionsPopup` for the card's settings and `Windows` for anything else, with `Windows.confirm` for a question. They bring the title, the round ✕ and the rows; no *Close* or *OK* button.
- **Touch**: make the whole card clickable (`isClickable = true`) so that a swipe on it still changes card. A tap may open the related page; a long press opens the settings.
- **Data**: car data from `CarBridge.state`, media from `MediaHub`. Use mobile data only while shown, and keep it small.
- **Safety**: nothing to read at length or type while driving, no animation that grabs the eye.

### 5. Tests to add

Cover these states: **no data yet**, loading, with data, an error (network or car value missing), **every size** the card accepts, **shown and hidden** (nothing runs when hidden), and its settings window.

| Test | What it checks |
|---|---|
| A unit test for the card's logic (Robolectric, like `HomeCardsTest`) | formatting, computations, the states above, `shown(false)` stops everything |
| `CardGalleryShots` | renders every registered card in every size it accepts, dark and light, into `app/build/screenshots/cards/`: nothing to add, it picks your card from `HomeCards.factories` |
| `WindowsFitTest` | every card's settings window fits the 1920 × 720 screen, in normal and Large display |
| `CardOptionsTest`, `HomeCardsTest` | the long press opens the window; the card is the one it is listed for; its settings keys follow the profile |

Commands, from the repository root:

```powershell
.\gradlew.bat testEmulatorDebugUnitTest
.\gradlew.bat testEmulatorDebugUnitTest -Pscreenshots --tests app.mg4dash.cards.CardGalleryShots
.\gradlew.bat testEmulatorDebugUnitTest --tests app.mg4dash.WindowsFitTest
python i18n/gen.py --check
```

The first runs every unit test (no screenshots); the second writes your card's pictures to `app/build/screenshots/cards/`; the third checks its settings window; the last checks the translations.

| The template card, in a medium place, dark | and light |
|---|---|
| ![Template card, dark](docs/screenshots/card_template_dark.png) | ![Template card, light](docs/screenshots/card_template_light.png) |

### 6. Submit it

Open a pull request with one card per PR, and say in it:

- what the card adds and for whom;
- how to try it (where to place it, what data it needs);
- which tests you ran and their result;
- a screenshot when it helps, from `app/build/screenshots/cards/` (dark and light).

The CI builds it, runs the tests and lint, and checks the translations. More rules (settings keys, code comments) are in [CONTRIBUTING.md](CONTRIBUTING.md).

## Build MG4Dash from source

```powershell
.\sign_platform.ps1                       # signed car build → dist\MG4Dash-<version>-dev.apk
.\gradlew.bat testEmulatorDebugUnitTest   # unit tests on the emulator flavour
.\gradlew.bat testEmulatorDebugUnitTest -Pscreenshots   # screenshots only → app\build\screenshots\
python i18n/gen.py                        # regenerate the translations after editing i18n\strings.psv
```

Install the signed APK on the car from a USB stick, as for the [first install](#install-mg4dash).

The car build needs the AOSP platform key, which is not in the repository (the car's own apps use the same public test key):

```powershell
$u = "https://android.googlesource.com/platform/build/+/refs/tags/android-9.0.0_r61/target/product/security/platform.pk8?format=TEXT"
[IO.File]::WriteAllBytes("keys\platform.pk8", [Convert]::FromBase64String((Invoke-WebRequest $u -UseBasicParsing).Content))
```

Release builds are shrunk, optimised and renamed with R8; what is looked up by name keeps its name (`app/proguard-rules.pro`), and each build's mapping file is kept with its workflow run to read crash reports.

<details>
<summary>Project layout</summary>

- `app/src/main/java/app/mg4dash/`: the app (Kotlin)
  - `cards/`: the card contract, the card list and the building blocks
  - `car/`: vehicle access (`CarBridge`, `CarProps`, `LegacyCar` for the old firmwares, `ReadyState`)
  - `energy/`: energy measured every second, consumption curves, battery health
  - `media/MediaHub.kt`: active player and audio sources, startup sequence, steering wheel for apps
  - `radar/`: the speed camera alerter (OpenStreetMap data through Overpass, the official French list)
  - `settings/`: the Settings page, profiles, Home Assistant window, compatibility report
  - `ui/`: home screen pieces, windows (`Windows`, `Rows`, `OptionsPopup`), themes
  - `system/`: firmware detection, updates, Rescue link, backup, maintenance mode
- `app/src/car/`: car manifest (`sharedUserId=android.uid.system`) and the embedded `rescue.apk`, `web.apk`, `overlay_nofog.apk`, `overlay_hvacpopup.apk`, `overlay_volume_*.apk`
- `app/src/emulator/`: build without the system uid, with simulated data
- `rescue/`: MG4Dash Rescue, the safety net
- `web/`: MG4Dash Web, which shows the web app card's page on the car
- `overlay/`: the SystemUI overlays that hide MG's fog light button, restyle the climate pop-up and empty the car's volume bar, each built apart by its own `build.sh` (`overlay/nofog/`, `overlay/hvacpopup/`, `overlay/volume/`) into `app/src/car/assets/`
- `i18n/`: translations (`strings.psv`) and their generator
- `keys/`: the AOSP platform test certificate

`rescue/` and `web/` are built apart (`.\gradlew.bat :rescue:assembleRelease`, `.\gradlew.bat :web:assembleRelease`), signed with the platform key, and their APK is committed in `app/src/car/assets/`. Raise the version in `system/Rescue.kt` or `system/WebViewer.kt` with the module's, so that MG4Dash installs the new one.

</details>

<details>
<summary>GitHub Actions</summary>

- **PR check**: unit tests, emulator and car builds, Android lint, translations and version progression. Its summary lists test results, lint findings and APK sizes.
- **R8 smoke test**: opens every page of the shrunk build in an Android 9 emulator; any crash fails it.
- **UI previews**: renders representative screens in dark, light and large display, plus the startup animation.
- **Publish beta**: run by hand on `main` with a version and release notes. It tests, runs the R8 smoke test, keeps the R8 mapping with the run, signs and publishes a prerelease. *dry_run* builds and verifies without publishing.
- **Security**: checks the app's permissions against an allowlist and looks for secrets (blocking), plus a code scan and known-vulnerable dependencies.
- **Housekeeping**: keeps only the newest betas published and deletes branches already merged.

</details>

## Credits, support and licence

- [MG4Control](https://github.com/SliDeeN/MG4Control) (SliDeeN): the A9 car API path.
- [MG4-Custom-Launcher](https://github.com/adammcdonagh/MG4-Custom-Launcher) (adammcdonagh): Bluetooth album art, the AOSP test keys and the stock launcher SDK on SWI68.
- [MG4_Simple_Launcher](https://github.com/Tommasov/MG4_Simple_Launcher) (Tommasov): notes on the vehicle adapter service of other firmwares.
- Maps and speed camera data © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors ([ODbL](https://opendatacommons.org/licenses/odbl/)), through osmdroid and the [Overpass API](https://wiki.openstreetmap.org/wiki/Overpass_API). Official list of speed cameras in France: Ministère de l'Intérieur, [data.gouv.fr](https://www.data.gouv.fr/), Licence Ouverte. Weather by [Open-Meteo](https://open-meteo.com/).

**Support**: MG4Dash is free and will stay free. If it is useful to you, you can leave a few euros on [Ko-fi](https://ko-fi.com/skittle6938). Entirely optional, thank you!

**Licence**: free software under the [GNU General Public License v3](COPYING) or later, for every published version. Parts of the firmware detection and of the old firmwares' climate code are adapted from [MG4Control](https://github.com/SliDeeN/MG4Control) (GPL v3; earlier code under the MIT licence, notice in [licenses/MG4Control-MIT.txt](licenses/MG4Control-MIT.txt)). The MG iSMART requests follow [saic-python-client-ng](https://github.com/SAIC-iSmart-API/saic-python-client-ng) (MIT licence, notice in [licenses/saic-python-client-ng-MIT.txt](licenses/saic-python-client-ng-MIT.txt)). Personal project, not affiliated with SAIC / MG. Use at your own risk.

<details>
<summary>Appendix: MG4 battery capacities used by default</summary>

The most likely usable energy of a new battery, measured from 100 % until the car stops:

- **51 kWh LFP: about 50 kWh**; from 100 % to 0 % shown: about 49 kWh.
- **64 kWh NMC: about 62.5 kWh**; from 100 % to 0 % shown: about 61 kWh.
- **77 kWh NMC: about 74.5 kWh**; from 100 % to 0 % shown: about 72.5 kWh.

MG4Dash recognises the battery from its voltage at rest after a few readings; a model chosen by hand on the Energy page › battery wins.

For range, rely on the "0 % shown" values: they are the ones MG4Dash uses by default. Your own can be set on the Energy page › battery.

</details>

## Recovery: head unit stuck on the MG logo

If the screen stays on the MG logo at every start, Android never finishes starting, so nothing installed can help: neither MG4Dash Rescue, nor its USB stick, nor the two stars. Android's **safe mode** gets the screen back: for one start, it turns off every app you installed.

1. Plug a USB keyboard that has a **Volume down** key into the USB-A port (the larger, rectangular one).
2. Restart the screen by holding the car's **Home** button.
3. As soon as it restarts, press the keyboard's **Volume down** key again and again, quickly, for about 30 seconds. On some cars it works only by keeping the key held down instead, so try both. If Volume down shares its key with another function (often F2 or F3), hold **Fn** at the same time.
4. *Safe mode* should then show at the bottom left of the screen. If it doesn't, try again with the other way (pressed again and again, or held down), then with another keyboard.
5. In safe mode, open Android's settings the same way as for the [first install](#install-mg4dash), uninstall the conflicting app or MG4Dash, then restart the car normally.

Only the keyboard's media key works: the head unit ignores the letter keys of USB keyboards (so S does nothing), and the car's own volume buttons are not read by Android at that point of the start.
