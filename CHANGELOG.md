# Changelog

Every published version of MG4Dash, newest first. English notes; each release page (https://github.com/Skittle6938/MG4Dash/releases) also has them in the other languages.

## 2.0.0-beta14 (2027-01-01)

- **Radio (#282)**: added manual FM station renaming via long press on a tile in the **All** tab, or on the current station player panel (works from **Favourites** too, left or right depending on driving side). Custom names are protected from RDS overwrites and scans; clearing the field reverts to RDS / frequency.

## 2.0.0-beta13 (2027-01-01)

- **Radio (#294)**: temporarily suspend hardware RDS AF during FM scans, require a frequency change before wraparound once 2+ stations are found (preventing premature scan stops on delayed callbacks), and add concise FM scan logs.
- **Radio (#294)**: block stale FM RadioText echoes when the new station's name/brand conflicts with the previous one even if a stale PI code carries over after an AF jump.

## 2.0.0-beta12 (2027-01-01)

- **Home / Dock (CarPlay):** when **MG4Play** is installed over stock AllGo CarPlay, tapping the CarPlay button or the CarPlay map tile now opens MG4Play directly even when no phone is connected (so you can access Settings, Connect and Export logs), matching MG4Link's behaviour. Stock AllGo CarPlay still shows the No

## 2.0.0-beta11 (2027-01-01)

- **Radio (#282)**: persisted the DSP placeholder RDS filter (e.g. `RockBand` with no PI code) and re-ran cleanup right after hardware capability detection so manually-tuned frequencies stay cleared across restarts.
- **Radio (#282)**: on A9 firmwares (e.g. SWI173), FM/AM stations with no RDS name now send the formatted frequency (e.g. `101.4 MHz`) to the instrument cluster without duplicating the frequency on the Home media card.

## 2.0.0-beta10 (2026-12-31)

- **Radio (#294)**: possible fix for stale FM RadioText (and DAB+ DLS) from the previous station reappearing on a different station after a few seconds — the previous text is now tied to its source station (frequency, PI code and brand) so late HAL echoes stay blocked on other stations.

## 2.0.0-beta9 (2026-12-31)

- **Radio (#292)**: the integrated radio bridge is now always enabled on supported firmwares (the disable toggle has been removed and legacy `bridge_on = false` backups are ignored so a restore can no longer lock you back into the stock radio). Maintenance mode and unsupported firmwares are unchanged.

## 2.0.0-beta8 (2026-12-31)

- **Home (CarPlay secondary map tile):** the projection map card (and Simple Home navigation carousel) now automatically switches between **MG4Link** (Android Auto) and **MG4Play** (CarPlay) when a CarPlay session is active, displaying Apple Maps directly inside MG4Dash's home tile (including on single-screen `SWI69` head units). Includes dedicated CarPlay status labels across all 10 languages with zero impact on existing MG4Link tile behaviour.

## 2.0.0-beta7 (2026-12-31)

- **Updates**: added **MG4Play (experimental)** row in Settings › Updates & Uninstall with an info badge explaining it is a pre-release seeking tester feedback. **Update all** now only updates apps that are already installed and never installs missing ones.
- **Backup (#292)**: charge history sessions (including curves) are now saved and restored when the History option is enabled, without touching any live session in progress.
- **Radio (#290)**: reduced decoded DAB+ logo size, raised the in-memory logo cache budget and stopped loaded DAB+ tiles from flickering back to initials while scrolling or switching pages.
- **Radio (#290)**: possible fix for FM scan getting stuck at 87.9 MHz when the tuner reports a frequency change before locking or sends early RDS, plus a retry when a seek stalls.
- **Home (#273)**: built-in OpenStreetMap and its controls are now hidden behind embedded map apps so they no longer flash during the 5-finger 16:9 flip.

## 2.0.0-beta6 (2026-12-31)

- **Built-in Radio (UI freeze / ANR on large DAB+ lists, #290)**: pre-compiled regexes, added an ASCII fast path and caching for DAB+ logo lookups, coalesced artwork publish bursts, and skipped redundant tile image updates when artwork hasn't changed.

## 2.0.0-beta5 (2026-12-31)

- **Built-in Radio (FM DSP scan, #282)**: ignore repeated placeholder RDS names (e.g. `rockband` on SWI173) when no real RDS name is decoded and show the FM frequency instead; previously saved placeholder names are cleaned up automatically.
- **Media card (Fixed Android Auto, #282)**: keep a fixed Android Auto source selected when it starts paused instead of falling back to Radio after 6 seconds, until another source plays or you switch manually.
- **Built-in Radio (DAB+ artwork)**: crop uniform side bars on wide DAB+ slideshow covers to match standalone MG4Radio while keeping full resolution.

## 2.0.0-beta4 (2026-12-30)

- ABRP telemetry: stop sending \att_temp\ since the MG4 infotainment does not expose a real pack temperature (#286)
- 16:9 home layouts: place the medium side card on top and the small card at the bottom, and add a 5-finger tap to flip the 16:9 card between left and right in place with a slide animation without reloading the embedded app (#273)

## 2.0.0-beta3 (2026-12-30)

- Auto high beams (IHC) added to Driver assistances in the shortcuts menu, the Vehicle page (Full & Simple), and driver profiles — hidden automatically if the car doesn't support it (#283)
- Media card (Simple & Full): align wide DAB+ slideshow covers to the top above the text and controls with a bottom edge fade
- Simple Home: full-height weather by default with swipe to Android Auto / guidance when available; optional sober car and tyre pressures view under the weather forecast (off by default, long press the weather or Settings > Home) (#280)

## 2.0.0-beta2 (2026-12-30)

## What's new

- **Simple Home central swipe carousel (#280)**: swipe horizontally or vertically on the middle panel between **Weather**, the full **Car** card (side or three-quarter view with tyre pressures, temperatures, door padlock and windows — no charger button since it's already on the left while plugged in), and **Android Auto / guidance** when available. Navigation still comes forward automatically when guidance starts, lets you swipe away during a trip without being pulled back, and returns to your manual choice (saved per profile) once guidance ends. Tapping the Car card opens the Vehicle page inline.
- **Re-detect USB phone at start (#277)**: new opt-in setting under *Settings › System › Advanced* (off by default, hidden when MG4Link is installed, ignored while ADB over USB is active). Resets and re-announces an already-plugged CarPlay or Android Auto phone after startup without touching an already active session.
- **HVAC temperature range & limits probe fixes (#279)**: retries model/region detection at startup when `CarConfigService` isn't ready yet (including sentinel `<= 0` values), tightens A9 limits probing to valid stock values (`15.5/30.5`, `17.5/32.5`) without clobbering probed limits, and retries failed probes on the next startup with a daily backoff after 5 completed failures.
- **Energy page charge limit fix**: ignores stale out-of-order `refreshProps()` reads so the displayed charge limit no longer snaps back to its previous value right after dragging.

## 2.0.0-beta1 (2026-12-29)

## What's new

- **Built-in DAB+/FM Radio**: Radio Dash is now integrated directly inside MG4Dash (no separate MG4Radio app needed), with automatic import of your existing MG4Radio settings, favourites, station logos and presets, cluster sync, steering wheel controls, and full A9 / `_P` support.
- **MG4Dash v2 architecture & performance overhaul**: full modular rewrite across the car, home, media, radio, energy, dock and settings layers, 60 fps MT2712 rendering and startup optimisations, formalised state machines fixing 7 latent edge-case bugs, and a fix for an Activity/dock memory leak.
- **Strict 16:9 Home layouts (#273)**: added **16:9 on the left** and **16:9 on the right** layouts keeping the main card locked to an exact 16:9 aspect ratio (with vertical or bottom dock, swipeable carousel, and fullscreen map expand/restore), plus two stacked cards in the remaining space (small on top, medium below).
- **Cycle profiles from the steering wheel (#274)**: added a **Next profile** action under *Settings › Car › Steering wheel stars* to cycle through your saved profiles with one press.
- **Restore USB-C host mode when turning ADB off (#275)**: turning **ADB at start** (or the **ADB** shortcut tile) off now clears the persistent OTG gadget mode and restores USB-C host mode without needing a factory reset, with a clearer setting description.

## 1.9.3 (2026-12-29)

**MG4Dash 1.9.3**: everything significant since 1.9.2 (betas 1 to 15, plus the latest refinements). Install over 1.9.2 or any beta.

**New**
- **European Portuguese (pt-PT)** (#271): full translation across MG4Dash and MG4Dash Rescue, contributed by @sspt, with Portugal date and number formats.
- **MG4Dash call banner on all firmwares**: replaces SAIC's call pop-ups via platform-signed overlays on all SWIs (A9 and `_P`), matching your theme and auto-hiding under the 360° camera and Android Auto / CarPlay.
- **Embedded ABRP telemetry uploader** (#268): send live MG4 telemetry directly to A Better Routeplanner from *Settings › Advanced › ABRP*.
- **Steering wheel climate pop-up, rebuilt** (#255): MG4Dash's own pop-up from start to finish on every firmware, with touch buttons, instant visual feedback without flickering, and no accidental pop-up on star long/double press.
- **Inside temperature, optional** (#251): shown on the home screen and Climate page from your MG iSMART account, a Home Assistant sensor or a Bluetooth thermometer (Shelly BLU H&T / BTHome, Xiaomi ATC/pvvx, Govee H5072/H5075, SwitchBot Meter, RuuviTag).
- **Charge limit on every firmware** (#250): available from 40% (except 51 kWh), slidable along the battery gauge, plus a shortcut tile.
- **Charging speed in km/min (or mi/min)**: shown while charging across the home charge card, Energy widget, Energy page and live Charge page, with a compact 2-line AC status layout.
- **Empty swipeable widget & Full top band layout** (#267): frameless *Empty* card for carousels, and a new full-width top band + 3 small bottom widgets layout.
- **Update all apps in one tap**: downloads all APKs first, then installs offline in strict order (**MG4Radio → MG4Link → MG4Dash**) with per-app progress bars.
- **Radar-only mode on the Android Auto map**: *Speed and zone on the map* now offers **Off / Full / Radar only** and switches automatically to radar-only during Google Maps guidance.
- **Direct touches for App & Web cards** (#259), **open any app from steering wheel star buttons** (#262), **optional Vehicle gauges** (#263), and **Radio page layout** setting (MG4Radio #36).

**Improvements**
- **Silky 60 fps Climate airflow animation** (#272): smoother organic air ribbons with pre-faded cabin edges (zero per-frame GPU offscreen pass), natural non-synchronized stream rhythm, and long-press on fan **+** / **−** to jump directly to max / min on the Climate page.
- **Responsiveness, CPU & flash-wear optimisations**: inline Vehicle, Energy, Climate and Phone pages for instant switching, faster cold start, and reduced polling/drawing overhead.
- **True SOC details** (#223): curve and table header stay fixed so all 20 bands fit cleanly on screen, with sample passes shown per band.
- **Bottom bar aligned** with the vertical bar and MG4Radio, plus **AM** option in the media source menu (MG4Radio #33).
- **Air direction batching** (#251): first touch sent immediately, rapid taps send only the final choice.

**Fixes**
- **Hide SAIC's climate drawer without flashing on legacy `_P` firmwares** (#264): SystemUI overlays for SWI68, SWI133 (including R30), SWI165 and DBI68 TR, plus faster focus-loss dismissal across all MG4Dash screens (takes effect after a screen restart).
- **Android Auto wheel play button relay** (MG4Radio #38) and **Radio Dash startup reliability** (MG4Radio #37), plus steering wheel key recovery after MG4Radio updates on A9 firmwares.
- **Stop charging button on older A9 firmwares** (#260) and **speed camera alerter on phone hotspots** (IPv4-first DNS on selected Wi-Fi).
- **Sequential all-windows open/close** (#253), **PBAP phone book reconnection**, **tyre pressure unit on Car card** (#252), and **no call screen jump over the map**.

## 1.9.3-beta15 (2026-12-28)

## What's new

- **European Portuguese (pt-PT) localization (#271)**: full Portuguese translation across MG4Dash and MG4Dash Rescue (contributed by @sspt), selectable in *Settings › General › Language and formats*, with Portugal date/number formatting.

## 1.9.3-beta14 (2026-12-28)

## What's new

- **Faster SAIC climate drawer dismissal on all MG4Dash screens (#264)**: extended immediate focus-loss dismissal and fullscreen restoration on legacy _P firmwares (SWI68, SWI133, SWI165) to Settings, all MG4Dash pages and the Apps screen, active whenever the car opens the climate drawer (physical AC button, front defrost, or boot).

## 1.9.3-beta13 (2026-12-28)

## What's new

- **SWI133 R30 overlay support & longer mid-slide HVAC close retries (#264)**: added `SystemUI 1.0.0` (SWI133 R30) to the HVAC drawer, volume bar and call banner overlays (screen restart required after updating), and extended mid-slide `stopHVAC` retries up to 1.5 s (stopping as soon as focus returns) so the top status bar doesn't linger on slower slides.
- **Android Auto wheel play button relay (MG4Radio#38)**: pressing the right steering wheel centre button (`code 301`) now relays an explicit play command to Android Auto before its first playback, without affecting CarPlay, Radio or USB.
- **Standalone Radio Dash**: removed the integrated Radio page from MG4Dash; tapping the Radio media card now opens Radio Dash directly (keeping the media card controls and automatic MG4Radio updater intact).

## 1.9.3-beta12 (2026-12-28)

## What's new

- **Embedded ABRP telemetry uploader (#268)**: send live MG4 telemetry directly to A Better Routeplanner from *Settings â€º Advanced â€º ABRP* (token + optional personal API key, battery/charging/driving state, protected from backups, tracked in Data usage).
- **Radio Dash startup reliability (MG4Radio#37)**: deferred bridge startup until Radio Dash is ready with live-binder state/logo/list retries and a startup grace window so the wrong media source no longer flashes on boot.
- **Reduced top bar flash & faster overlay install on legacy SWIs (#264)**: faster focus-loss dismissal of SAIC's hidden climate drawer as soon as it finishes sliding, no redundant fullscreen toggle when no SAIC bar is visible, and improved home preference / overlay retry handling on multi-launcher setups after updates.

## 1.9.3-beta11 (2026-12-27)

## What's new

- **Radar-only overlay mode on the Android Auto map card**: *Speed and zone on the map* now offers three choices (**Off / Full / Radar only**). In **Radar only**, only the red camera badge appears inside a speed camera zone (without duplicating the speed bubble and limit sign already shown by Google Maps). In **Full**, it also switches automatically to the radar-only badge whenever Google Maps guidance is active, and returns to the full speed bubble for Waze or free driving.

## 1.9.3-beta10 (2026-12-27)

## What's new

- **Hide SAIC's climate drawer without flashing on SWI68, SWI133, SWI165 and DBI68 TR (#264)**: added 5 platform-signed SystemUI resource overlays (`layout_hvac_page.xml`) that keep the drawer invisible (`0dp × 0dp`) when *Hide SAIC climate* is on, so it never flashes on screen on key 288 or AC power-on. Includes exact version/ID checks, a SystemUI crash-loop guard, automatic cleanup in Rescue v26 (`1.22`), and keeps `SaicHvacPage.close()` as a fallback. Takes effect after a screen restart / reboot.

## 1.9.3-beta9 (2026-12-27)

## What's new

- **Global MG4Dash call banner (all SWIs, enabled by default)**: replaces SAIC's incoming, 3-way and active call popups/cards via 9 platform-signed RRO overlays across all SWIs (A9 and `_P`), with an event-driven floating banner matching your theme (0% idle CPU, auto-hidden under the 360° camera and Android Auto/CarPlay) and automatic recovery in Rescue v25.
- **Responsiveness, CPU & flash-wear optimisations**: Vehicle, Energy, Climate, Phone and Radio pages are now hosted inline inside the main activity for much faster page switching, with an optional dock long-press toggle, faster cold start, reduced polling/drawing overhead, and flash-wear guards.
- **Empty swipeable widget & Full top band layout (#267)**: new frameless *Empty* card (no frame/border, no pagination dots, repeatable across slots, swipeable in carousels and compatible with the connection bar) and a new *Full band at the top* layout (full-width 3-column band on top + 3 small widgets at the bottom).
- **Optional Vehicle gauges (#263)**: Vehicle page gauges can now be shown after the tyres (off by default).
- **Hardened SAIC climate overlay dismissal on legacy SWIs (#264)** and faster dismissal.
- **Compact Settings updates section**: tighter layout with per-app download progress bars inside each app section.

## 1.9.3-beta8 (2026-12-26)

## What's new

- **Charging speed in km/min (or mi/min)**: shown while charging across the Simple home charge card, the Energy widget, the Energy page (Simple & Full) and the live Charge page, based on the car's implied consumption (falling back to the car's recent consumption then the 12-month average). Hidden during V2L, pauses and trickle power.
- **Compact 2-line charging status on the Energy page**: power, charging speed and remaining time with monochrome icons on line 1, AC input voltage/current on line 2 (same layout in Simple and Full views).
- **Incoming call banner on SWI68/133/165**: MG4Dash's red call banner now waits until the call is answered or outgoing before showing, avoiding an overlap behind the car's incoming-call popup while ringing.
- **Phone book sync recovery**: when a Bluetooth phone is connected but the PBAP profile drops out, MG4Dash now logs the PBAP state, attempts to reconnect PBAP automatically and resets auto-sync on reconnection.

## 1.9.3-beta7 (2026-12-25)

## What's new

- **Update all — download everything first**: *Update all* now downloads every APK before starting any installation, then installs offline in strict order (**MG4Radio → MG4Link → MG4Dash**), so a temporary Wi-Fi drop when MG4Link reconnects cannot break the remaining installs. Installed APKs are cleaned up right away while the daily cleaner waits for *Update all* to finish.
- **Radio page layout** (MG4Radio #36): new *Radio* choice (Follow home, Simple, Full) in *Settings › Home › Page layouts* when MG4Radio is installed, independent of the Soft / Classic visual style.
- **Open any app from steering wheel star buttons** (#262): new *Application* option for the star buttons. Pressing the star opens the chosen app, and pressing it again while the app is in front returns to MG4Dash.
- **True SOC details layout** (#223): the curve and table header stay fixed so all 20 bands fit cleanly on screen (with internal scrolling on Large display / larger fonts).

## 1.9.3-beta6 (2026-12-24)

## What's new

- **Speed camera alerter on phone hotspots**: Overpass requests now resolve DNS directly on the selected Wi-Fi network, prefer IPv4 before IPv6, and try every returned address in turn instead of failing on a single unreachable IPv6 address.

## 1.9.3-beta5 (2026-12-24)

## What's new

- **Bottom bar aligned with the vertical bar and MG4Radio**: the horizontal bottom bar now uses the same order (**Home, Vehicle, Energy, Climate, Phone, Android Auto / CarPlay, Settings**) and the same neutral projection icon for both Android Auto and CarPlay (another third-party app keeps its icon in greyscale).

## 1.9.3-beta4 (2026-12-23)

## What's new

- **Update all apps in one tap**: in *Settings › System › Updates*, a new *Update all* button appears when 2 or more installed apps have an update available. It updates them sequentially in strict order (**MG4Radio → MG4Link → MG4Dash** last) and stops before MG4Dash if an earlier app fails.
- **Fewer GitHub checks & clearer limit message**: recent update checks are cached (10 min automatically, 2 min on manual check), MG4Link's latest known version is remembered, and GitHub rate-limit messages now advise waiting a few minutes before trying again.
- **Steering wheel controls after MG4Radio updates (A9 firmwares)**: on SWI69/131/132/173, MG4Dash now restarts the stock launcher service in the background after updating MG4Radio so steering wheel keys reconnect without restarting the head unit.

## 1.9.3-beta3 (2026-12-23)

## What's new

- **Stop charging button on older A9 firmwares** (#260): the *Stop charging* button now shows whenever the car reports an active charge (AC or DC fast charging), even on firmwares that do not expose the charge switch state (such as SWI69 R21 and SWI131 R05).
- **Direct touches for App and Web app cards** (#259): new *Direct touches* option (off by default) in edit mode (pinch the home screen with two fingers) when the card is alone in its place. Touches go straight to the app or map without needing a wake tap first; long press still opens the card menu.
- **Steering wheel climate pop-up** (#255): MG4Dash now takes over straight away on known firmwares without waiting for a first move of the right joystick.

## 1.9.3-beta2 (2026-12-22)

## What's new

- **Climate pop-up of the steering wheel, MG4Dash's own from start to end** (#255), on every firmware. It opens on the star's short press only: a long or double press of the same star runs its own shortcut and no longer opens the pop-up too. While it is open, the right joystick only sets the climate: neither the volume nor the station moves. It closes with the star, a touch beside it, or by itself after 8 s.
  Its buttons also work by touch, each one does what it shows (AUTO held switches the climate off). What you choose is shown at once and stays while the car takes it, without flickering; the climate pages follow the same rule.
  The first time, MG4Dash waits until it has seen the right joystick move once: until then the car's own pop-up opens as before.
- **Inside temperature, optional** (idea from #251): shown with the climate, on the Standard and Simple homes and on the Climate page. The car does not give it to its screen, so you choose where it comes from in Settings › Car › Inside temperature: your MG iSMART account, a Home Assistant sensor or a Bluetooth thermometer left in the car (Shelly BLU H&T and other BTHome ones, Xiaomi with the ATC or pvvx firmware, Govee H5072 and H5075, SwitchBot Meter, RuuviTag). Off by default. The weather and the outside temperature stay as they are.
  With MG iSMART, share the car with a second account and use that one here: an account can only be open in one place at a time, the phone app and MG4Dash would sign each other out. The account is kept encrypted in the car, never in a backup.
- **Air direction** (idea from #251): the first touch goes to the car at once; when others follow, only the last choice is sent, one second after the last touch.
- **Calls**: a call placed from the home no longer opens MG4Dash's Phone page over the map.
- **Opening or closing all the windows** (#253): the windows now start one after the other instead of all at the same moment, which could leave one or two behind. Every move is also in the log.
- **Car card** (#252): the tyre pressures use the unit chosen in the settings, as on the Vehicle page.
- **Energy page**: the limit just chosen no longer shows the old value again for a moment.
- **Settings › Car**: the short line under each entry is written properly again (it could read “nO” or “uSB”).

So far I could try the climate pop-up on SWI69 only, and the inside temperature with Home Assistant only: with another firmware, MG iSMART or a Bluetooth thermometer, please tell me whether it works.

If a window still stays open, please export the log right after (Settings › System, turn on Advanced, then Diagnostics › Log) and send it to me in #253.

## 1.9.3-beta1 (2026-12-22)

## What's new

- **Charge limit on every firmware** (#250) for the 64 and 77 kWh cars, now from 40 to 100 %. MG4Dash used to show it on some firmwares only; it now looks at the battery alone. A 51 kWh car ignores the limit, so it stays hidden there.
- **Slide the limit with a finger**: the battery of the Energy page now has a handle, and so does the one of the Simple home (Energy pane, and in the middle while plugged in). A bubble shows the value, and it is sent to the car when you lift your finger.
- **Full Energy page**: a single button shows the current limit and opens the list of values, as in the Simple style.
- **Charge limit tile** for the shortcuts, to be added by hand.
- **AM in the media card's source menu**, beside DAB and FM, and when you swipe between sources. It needs MG4Radio and its *AM band* option (long press on the media card), on SWI68, SWI133 and SWI165.

With a 64 or 77 kWh car, please tell me in #250 whether the charge really stops at the limit once the car is locked.

## 1.9.2 (2026-12-21)

**MG4Dash 1.9.2**: everything significant since 1.9.1 (betas 1 to 26, plus the latest changes). Install over 1.9.1 or any beta.

**New**
- **Simple home, rebuilt** (#232): what you use on every drive, in three columns. Climate, driving and energy next to the driver; in the middle, by itself, the charge, the Android Auto map during guidance, the next turn or the weather; on the other side, the media and three shortcuts of your choice. With it, Climate, Phone, Energy and Vehicle open in three panes with large buttons. Climate pane thanks to tuckj3569 (#247).
- **Soft style**: rounder shapes, calmer colours and no outlines, next to the Classic one (Settings › Look › Style). It is the default with the Simple home only.
- **Speed, limit and speed camera zone on the Android Auto map** of the home screen: your speed, orange or red above the limit, the limit sign beside it, and a red ring inside a zone. Off by default: Settings › Car › Speed cameras › Speed and zone on the map. Needs MG4Link's extra map.
- **Volume bar in MG4Dash's style**, thinner than the car's, on SWI69, SWI86, SWI131, SWI132, SWI173, SWI68, SWI133 and SWI165, for the software versions already checked. The climate pop-up of the steering wheel stars is now drawn by MG4Dash too.
- **Calls**: Answer, Decline, Hang up and the call's duration on the new Phone page, and numbers written as in your country. On every firmware, the car's own phone screen no longer opens by itself, not even for a call dialled on the phone: MG4Dash's Phone page stays in front, and on its other screens only the small call banner shows, with its hang-up button (#213).
- **Energy flow card** (#197): where the energy goes, live, between the battery, the motors and the wheels.
- **Google Maps' stops on the Guidance card**: battery on arrival and at departure, charging time and arrival time for each charging stop. With MG4Link 2.3.1 or later.
- **ACC / TJA and lane keeping within reach** (#231): on a steering wheel star, in the shortcuts menu and on the Vehicle page. A profile can also set the cruise mode. On cars that have them.
- **New tiles in the shortcuts menu**: towing mode (#214), Wi-Fi and Bluetooth (#217), speed cameras, and the engine sound of MG4Zorst 0.2.10 or later.
- **Speed cameras**: the official French list as a second source for the zones, off by default. The alerter now also works without its card.
- **Station logos** in FM and DAB+ on the media card (#210), with MG4Radio 1.6.5.
- **Rain radar** on the OpenStreetMap map (#200), off by default.
- **Page opened at startup** (#239), for each profile: Settings › Home, with Advanced on.
- **Two battery options**, off by default: True SOC (trial), the battery % as the energy really left, learned while driving, and the instant consumption instead of the power (#224).
- **First start**: a new install first asks which home you want (Simple, Standard or Large display), then opens the gesture tour. Settings › Home changes it at any time.
- **Greek** (#237), with its keyboard, thanks to the Greek community.

**Improvements**
- **Simpler Settings**: four tabs, larger text, one line per car function, and an Advanced switch that hides the less common settings.
- **Climate page** one touch away in the bar of every home, with icons instead of long texts (#242).
- **Updates**: found even when GitHub limits the requests (#201, #238) and installed while driving too. MG4Link and MG4Radio are no longer stopped in the middle of their update.
- **Your car recognised by itself**: 51, 64 or 77 kWh battery, heated seats and steering wheel (#195, #206), and one-pedal driving hidden on cars without it (#213).
- **Drawn car**: every wheel turns in both views (#202), in the floor's reflection too, and the light no longer turns with the 18-inch wheels.
- **Lyrics**: a button on the media card opens them in full screen, with a much larger title.
- **Guidance card**: larger arrow and distance in the tall places (#216).
- **Smaller app**: 15 MB instead of 21 MB.

**Fixes**
- **Automatic theme** stuck on dark all day (#202, #212).
- **Head unit stuck on the MG logo** with another launcher installed (#222): MG4Dash's start-up screen now stays off in that case, and a launcher chosen in Android is no longer replaced at the next start.
- **SAIC side bar** staying over the home screen on SWI68, SWI133 and SWI165.
- **Fog light button and climate pop-up** missing after a pre-heat or a quick start.
- **Screen turning on by itself** with the car locked (#203), and **a trip split in two** (#205).
- **Lane warnings of a profile** not applied at start (#209).
- **Charge page** empty when plugging in (#240), and **window calibration** refused on SWI181 (#198).
- **SWI68 and SWI165**: the 360 camera is now opened the way these cars do it (#238, feedback welcome). On SWI68, the left star of the steering wheel can be set too.
- **Fixes by tuckj3569** (#225 to #228): crash in the charge history, STOP while a window moves, 4G data counter and others.

**Good to know**
- With the Simple home, the full pages can be put back one by one: Settings › Home › Page layouts.
- The volume bar can be turned off: Settings › Car › Steering wheel stars.
- The lyrics button looks each song up on lrclib.net by its artist and title. To turn it off: long press on the media card.
- The Cut Android Auto and Large display tiles are gone from the shortcuts menu. Large display stays in Settings › Home, and an Android Auto that was cut comes back by itself.
- The trial setting that switched off the stock radio is gone too: on SWI68, SWI133 and SWI165 R11, MG4Radio 1.6.5 takes its place by itself. If MG4Dash had switched the stock radio off, it is switched on again once.
- The Trip card is now called Energy use.

Companion apps: [MG4Link 2.3.1](https://github.com/Skittle6938/MG4Link/releases/tag/v2.3.1) · [MG4Radio 1.6.5](https://github.com/Skittle6938/MG4Radio/releases/tag/v1.6.5)

![Simple home](https://raw.githubusercontent.com/Skittle6938/MG4Dash/main/docs/screenshots/home_simple.png)

![Speed, limit and speed camera zone on the map](https://raw.githubusercontent.com/Skittle6938/MG4Dash/main/docs/screenshots/radar_on_map.png)

## 1.9.2-beta26 (2026-12-21)

## What's new

- **Simple Home climate**: in AUTO mode, the fan bar is now hidden and replaced by the fan icon and **AUTO** centred between − and +, instead of showing the previous manual speed.
- **Steering wheel climate popup**: shows **AUTO** instead of the last manual fan speed when AUTO is active, and replaces SystemUI's delayed darkening with a synchronised backdrop (overlay v6) so popup and scrim appear and disappear together.
- **Simple Vehicle page**: replaced the locked/unlocked text above the car with a padlock toggle button on the right, matching the gear badge on the left.

## 1.9.2-beta25 (2026-12-21)

## What's new

- **Simple Home climate card**: simplified to 4 cycling buttons (Power, Mode, Airflow, Recirculation) and removed More (thanks to @tuckj3569, #247). Cars with heated seats/wheel keep a 2nd row (seats, wheel, ECO), which can also be hidden from the temperature long-press menu.
- **Connections panel**: closes automatically after 10 s of inactivity, and tapping outside closes it without clicking tiles behind it (#249).
- **Steering wheel climate popup**: extended immersive policy to all firmwares (including SWI68, SWI133 and SWI165) so SAIC's bars stay hidden.
- **Car tile**: larger, easier-to-read tyre pressure and temperature readings (#246).
- **Shortcuts & top menu**: removed the Large display and Cut Android Auto tiles. Large display stays in Settings › Home, and an Android Auto that had been cut comes back by itself.

## 1.9.2-beta24 (2026-12-20)

## What's new

- **CarPlay**: the media card shows CarPlay's music again. MG4Dash no longer reconnects to CarPlay's player, which cut its music info (#245).
- If AllGo refuses MG4Dash's link to its CarPlay service, MG4Dash asks again once a minute instead of every second.

## 1.9.2-beta23 (2026-12-20)

## What's new

- **Radio Dash side bar style**: MG4Dash now shares the **Soft** / **Classic** style and Simple Home setting with Radio Dash so its side bar matches MG4Dash's look.
- **CarPlay media card**: fixed CarPlay service reconnection after a disconnect or dead binder (for example with a wireless dongle), and preferred the freshest active session when multiple projection sessions exist (#245).

## 1.9.2-beta22 (2026-12-20)

## What's new

- **Full-screen lyrics**: the song's title and artist are much larger. A very long title shrinks just enough to show whole.
- **Light and dark**: MG4Link and Radio Dash, which can follow MG4Dash's look, no longer flash dark while MG4Dash starts in daylight.
- **Updating MG4Link and Radio Dash from MG4Dash**: the app is no longer stopped in the middle of its install, which could leave it unable to start. It restarts once the install is over.

## 1.9.2-beta21 (2026-12-20)

## What's new

- **Radio Dash takes the stock radio's place by itself** (SWI68 and SWI133): the two trial settings, "Switch off the stock radio" and "Take the radio back", are gone from MG4Dash. With Radio Dash 1.6.5 beta 20, one setting in Radio Dash does it all. If MG4Dash had switched the stock radio off, it switches it on again once. Maintenance mode then leaves Radio Dash on, and uninstalling Radio Dash puts the stock radio back.
- **Calls placed from MG4Dash keep its page in front** (SWI69 and the other cars with the same phone app): the car's call screen shrinks to its small card instead of covering the whole screen. Not tried on a real call yet, feedback is welcome.
- **Phone numbers written as in your country**: "06 12 34 56 78" in France, for example, instead of the American way.
- **Climate page, three panes**: the air streams are easier to see, blue when cooling and orange when heating.
- **Energy page**: a new icon for consumption.
- **MG4Dash Rescue 1.20**: if Radio Dash is gone but its replacement of the stock radio was left behind, Rescue puts the stock radio back.

![Climate, three panes](https://raw.githubusercontent.com/Skittle6938/MG4Dash/main/docs/screenshots/simple_climate.png)

## 1.9.2-beta20 (2026-12-20)

## What's new

- **New pages with the Simple home**: Climate, Phone, Energy and Vehicle now open in three panes, with larger buttons and tabs at the bottom, the controls on the driver's side. This is on by default with the Simple home only. To change it, page by page: Settings › Home › Page layouts (Match home, Simple or Full).
- **Climate in every bar**: the bar now has seven buttons on every home, with a fan for the Climate page. A long press on Vehicle, Climate, Energy, Phone or the gear still opens the car's own screen.
- **Calls on the new Phone page**: Answer and Decline while a call comes in, then Hang up and the time since the call began. Searching digits also finds names that hold them. Not tried on a real incoming call yet, feedback is welcome.
- **Stop a charge from the charge page**: with the new Energy page, "Stop the charge" is now on the live charge page, after a confirmation.
- **Full Climate page** (#242): icons instead of long texts, buttons of the same size in every language, and a button in the middle of the heated steering wheel.
- **Energy flow card** (#241): a new option, off by default, shows the pressure and temperature of each tyre (long press on the card › Tyres).
- **Simple home shortcuts** (#243): the three shortcuts can now also hold the tiles of the shortcuts menu.
- **Gesture tour**: two new steps for the Simple home, on its pages and its three shortcuts.
- **Updates** (#238): a new beta is now found even when GitHub limits the requests, instead of "up to date".
- **Other fixes**: from #244, the Simple home now says when the car refuses a drive setting, the lane keeping setting has a second way to reach the car on SWI133, the start-up sound preview gives the volume back, and a city search no longer opens a list after leaving the page.

![Climate, three panes](https://raw.githubusercontent.com/Skittle6938/MG4Dash/main/docs/screenshots/simple_climate.png)

![Phone, three panes](https://raw.githubusercontent.com/Skittle6938/MG4Dash/main/docs/screenshots/simple_phone.png)

## 1.9.2-beta19 (2026-12-19)

## What's new

- **Volume bar on more firmwares**: MG4Dash's volume bar now replaces the car's on SWI69, SWI86, SWI131, SWI132, SWI173, SWI68, SWI133 and SWI165, for the versions already checked. The car's bar is now hidden another way, so the car's quick panel at the top opens again. Tried on a real car on SWI69 only so far: feedback from the other firmwares is welcome, SWI68, SWI133 and SWI165 above all. On a version not known yet, the car's bar stays. The bar can be turned off in Settings › Car › Steering wheel stars › MG4Dash volume bar; the car's bars can blink for a second when it changes.
- **ACC / TJA and lane keeping within reach** (#231): a steering wheel star or a shortcut can now switch between ACC and TJA, or go to the next lane keeping mode, each mode with its own icon. The Vehicle page has a Cruise control tile, and a profile can choose the cruise mode. Only where the car has these modes, and not available in towing mode.
- **Page opened at startup** (#239): Settings › Home › At startup, shown with the Advanced switch on. Choose the page MG4Dash opens when the car starts, for each profile. The Home button still goes to the home screen.
- **Simple home** (#238): the Android Auto map now only shows during guidance, then the centre goes back to the weather or the charge. Simple and the apps drawer now follow day and night while they stay on screen.
- **360 camera on SWI165 and SWI68** (#238): MG4Dash now opens it the way these cars do. Not tried on a real car yet, feedback is welcome.
- **Plugging in** (#240): the live charge page no longer opens empty. The Energy page shows first, then the charge page once the charge is being recorded.
- **Climate pop-up**: larger icons and a larger close cross.
- **Other fixes**: the shortcuts menu scrolls when its tiles do not all fit, the floating lyrics follow the theme while open, and the Greek corrections are in (#237). MG4Dash Rescue 1.19 also gives back the car's volume bar.

## 1.9.2-beta18 (2026-12-18)

## What's new

- **New Simple home** (#232): the Simple home is rebuilt around what is used on almost every drive and isn't already on the driver's display, in three columns. On the left, the climate (temperature, fan, on/off, AUTO, A/C, windscreen demist, heated seats and steering wheel when fitted), with two optional pages, Driving (drive mode, regeneration, lane keeping) and Energy, reached with a swipe or the tabs below (Settings › Home › Left pane). In the centre, a panel that changes by itself: charging or V2L when the cable is plugged in, otherwise the Android Auto picture from MG4Link, otherwise the next turn while navigating, otherwise the weather, with the time, the connections (phone, Wi-Fi, 4G) and the weather in the band below. On the right, the media, with three shortcuts below (an empty one shows a discreet +, a long press chooses it). With right-hand drive, the home is mirrored.
- **Choosing the home at first start**: on a new install, MG4Dash now starts by offering Simple, Standard or Large display, before the tutorial. It can be changed at any time in Settings › Home.
- **New Settings**: four tabs, Home, Look, Car and System, with larger text. An Advanced switch shows the less common settings (off on a new install, on after an update). The Car tab has one line per car function (climate, energy, media, windows, steering wheel stars, speed cameras, battery, weather, Home Assistant) with its current value, opening the same window as the long press on its card. Speed camera warnings now have their own switch there and a tile in the shortcuts menu, so they also work without the Speed cameras card.
- **Soft style**: Settings › Look › Theme › Style: Classic (as before) or Soft, with calmer colours, rounder shapes, no outlines and a veiled album cover on the media card. The button colour you chose is kept. Soft is the default with the Simple home, Classic with the others, until you choose.
- **Climate pop-up in MG4Dash style**: when a steering wheel star opens the climate pop-up through MG4Dash, the whole panel is now drawn by MG4Dash, in its style and in the light or dark theme, from the moment of the press. It shows OFF when the climate is off, like the car's pop-up. Turning off "MG4Dash joystick and climate popup" brings back the car's pop-up.
- **Volume bar in MG4Dash style**: when the volume changes, MG4Dash now shows its own bar at the top of the screen in place of the car's, half as tall and on one line (icon, name, slider, number), following the theme, style and button colour, with an icon for each volume (media, guidance, phone, ringtone, voice, muted). The slider works with a finger and the bar closes after 3 seconds. While it's on, the car's own quick panel at the top of the screen no longer opens; turning it off brings both back. For now only on the car software where it was checked (SWI69 R45, SystemUI 1.0.0.222); on others the car's bar stays and the setting isn't shown. When the car's own home screen is kept and MG4Dash is only opened as an app, the car keeps its bar too. If MG4Dash stops, the volume buttons still work but no bar shows until MG4Dash or the screen restarts, and MG4Dash Rescue gives back the car's bar and quick panel when it puts the car's own home screen back. The bar can be turned off in Settings › Car › Steering wheel stars › MG4Dash volume bar.
- **Lyrics button**: when lyrics are found for the song playing, a round button on the media card opens the full-screen karaoke, on every home. On by default, in the media card options (long press). The karaoke buttons are larger.
- **Home Assistant confirmation per placement**: "Ask for confirmation first" is now set separately for a shortcut on the screen and for each steering wheel star. The current choice is kept everywhere.
- **Steering wheel stars on SWI68**: MG4Dash now sets the left star too, and "No action" should now leave a star without any function (the car refused the value used so far). Feedback from SWI68 owners is welcome. "Test presses" and "Identify a physical button" are removed from the stars window; buttons already learned are kept.
- **Greek** (#237): MG4Dash is now in Greek, thanks to the Greek community, with a Greek keyboard (the ABC key switches to Latin letters, which come first for addresses, passwords and e-mails).
- **Fixes**: the "Call in progress" banner could stay after a call (#234): ended calls are now ignored and a refused Bluetooth hands-free request is retried. The 2.5D wheels could stay still (#235): a failed turn signal read no longer stops the speed reading, and the wheels are prepared again if that fails. The media card buttons could be cut in Large display when there was no album cover. MG4Dash Rescue no longer makes Android write a warning file at each of its checks.

## 1.9.2-beta17 (2026-12-17)

## What's new

- **True SOC (trial)** (discussion 223): the car's battery % mostly counts the charge, while the energy held by each % changes with the voltage. MG4Dash now learns while driving how much energy each 5 % band of the car's % really holds, and the new option shows the battery % as the share of the energy really left, everywhere in MG4Dash (home, cards, Energy and Vehicle pages, MG4Dash's range estimate). Off by default: Energy page › Battery settings › True SOC (trial). Its Details page shows the curve (car's % across, True SOC up) and what was measured in each band. Until enough is measured, the table comes from the battery voltage, and learning runs even with the option off. The charge and V2L limits stay in the car's %. MG4Link follows the option from 2.3.1-beta14, with the same table.
- **Instant consumption instead of power** (#224): an option, off by default, in the Power card's options (long press on the card, or on the Energy card when it shows the power) and in the Car card's. From 10 km/h (6 mph), the power figure is replaced by the consumption of the moment, averaged over the last 3 s, in kWh/100 km (negative while recovering) or mi/kWh (a dash while recovering); the power comes back below 8 km/h (5 mph). This also applies to the live power under the car, in the Car card. The last km's consumption stays on the Consumption card.
- **Station logo below the connection bar** (#230): when the connection bar is placed on the media card, a station's logo now starts below the bar instead of being hidden under it, and only shrinks if it no longer fits.

## 1.9.2-beta16 (2026-12-17)

## What's new

- **Switch off the stock radio (trial) now also stops its service** (discussion 215, MG4Radio #6): on older firmwares (SWI68…), the option switched off the stock radio app, but its radio service kept running. That service also reacts to the steering wheel buttons (left, right, volume up) and changed the DAB station at the same time as Radio Dash, which most likely restarted the head unit. The option now switches off the service too. Both come back as soon as the option is turned off, Radio Dash is removed or switched off, or Maintenance mode starts, and MG4Dash Rescue puts them back if MG4Dash is removed.
- **Recovery in the README**: a new section explains how to get a head unit stuck on the MG logo back, with Android's safe mode and the Volume down key of a USB keyboard.
- **Fixes contributed by tuckj3569** (#225 to #228): no more crash in the charge history when a filter leaves no session (and the chosen filter is now highlighted), nor in the simple home when editing the cards or replaying the tutorial; the lyrics overlay shortcut works; after the set point limits test, the climate is no longer switched back on; resetting the 4G data counter early in a month keeps the previous month's last days; a trip no longer restarts every second when the odometer cannot be read; STOP while a window closes before opening to a saved position now really stops it; the lyrics overlay size shows the right percentage; one-pedal detection now also runs on older firmwares.

## 1.9.2-beta15 (2026-12-16)

## What's new

- **Start-up screen and other launchers** (#222, discussion 221): MG4Dash's start-up animation, which Android opens before the session is unlocked, now stays off as long as another launcher has a start-up screen of the same kind. With MG4Launcher installed, the two start-up screens most likely kept two head units stuck on the MG logo. When another launcher has one, Settings › System › Home screen says so in red and names it, and the compatibility report shows it. Without another launcher, nothing changes. If you use MG4Launcher, read the warning at the top of the README first.
- **A launcher picked in Android stays**: after Replace SAIC home, MG4Dash made itself the home again at each start whenever it was no longer the home, even when another launcher had been picked. It now does so only when Android has lost the choice (its "choose home" window, or no home at all), as can happen during an update.
- **Safer web installs**: when installing the web engine or MG4Dash Web, MG4Dash now only acts on the answer to its own install, and only opens Android's installer window.

## 1.9.2-beta14 (2026-12-16)

## What's new

- **Home cards without an outline**: Settings › Look › Home panel outline has a third choice, None. The home cards then have no outline at all, only the space between them separates them. Cards with their own background (climate, map, media), and all cards over a home picture, keep it.
- **SAIC side bar on older firmwares** (#215): on SWI68, SWI133 and SWI165, after a climate command from a home card, MG4Dash now waits for the home screen to come back before hiding the SAIC side bar again, which the SAIC climate page brings back. In the two minutes after start-up, it hides that bar if it shows up. The log then notes what is on screen, to find out what may still stay.

## 1.9.2-beta13 (2026-12-15)

## What's new

- **Overspeed beep in profiles** (#217): a profile can now switch the overspeed beep on or off, in Driving aids, right after Sign recognition. As in MG4Control, it is only offered on SWI132 and SWI133, the firmwares whose cluster has this warning. It is only sent when the signs are on, after the car has switched its warnings back on with the signs.
- **Wi-Fi and Bluetooth tiles** (#217): two new tiles for the Shortcuts menu (add them with a long press on the menu). A tap switches Wi-Fi or Bluetooth on or off, a long press opens its settings. A confirmation shows first when a connected phone, Android Auto or CarPlay would be cut, also when the menu is open over another app.
- **Translations**: the texts still left in English or French are now translated in every language (One pedal shortcut, AUTO and A/C, hours and minutes in Guidance, Keep climate on and settings, V2L time left).

## 1.9.2-beta12 (2026-12-14)

## What's new

- **Station logos on the media card**: a downloaded station logo (FM or DAB+) now sits on its own colour only when it is a plate: a solid square or rectangle with straight edges and one colour all around. Any other logo sits on the theme's background, with no white or black tile ("On the right" layout) and no black or white card ("As a watermark" layout). It only gets a white or almost black background when at least half of its edge would be lost on the theme's background, whichever of the two stands out more.
- **DAB+ pictures**: a slideshow picture is no longer kept more than 5 minutes after it arrived, since an older cover no longer matches what is on air. After that, the card shows the station's logo, or no picture.

## 1.9.2-beta11 (2026-12-14)

## What's new

- **Guidance widget in the tall slots (#216)**: in the tall slot of the home screen, and in the tall slot of Large display, the guidance now takes all the height that the route's stops leave free. With the destination alone or one charging stop, the arrow and the distance are large and centred; with three charging stops, a little smaller; with more, the usual size. When not all the stops fit, the list ends with "⋯ N more stops" and then the destination, which is no longer cut off. The other slots are unchanged.
- **Take the radio back from the stock radio (trial)**: on the older firmwares, with Radio Dash installed, a new switch just under "Switch off the stock radio (trial)" in Settings lets Radio Dash take the sound back when the stock radio takes it (SAIC's home widget or card, the source key, voice), at most once every 10 seconds, and bring its own screen back in front of the stock one. Off by default, and off in maintenance mode. Works with Radio Dash 1.6.5-beta.10 or later.
- **DAB pictures**: a DAB station keeps its picture while the radio text changes, until the new song's slideshow arrives, instead of showing no picture for a few seconds in between.
- **Engine sound with MG4Zorst**: MG4Dash no longer crashes when the volume slider is let go, in the shortcuts menu's window or on the Sound page. A setting changed there (volume, engine, forced induction and its style, lift-off, profiles) shows at once and stays for up to a second while MG4Zorst confirms it, instead of jumping back to the old value for an instant.

## 1.9.2-beta10 (2026-12-14)

## What's new

- **Guidance widget in the tall slots (#216)**: in the tall slot of the home screen, and in the tall slot of Large display, the guidance now takes all the height that the route's stops leave free. With the destination alone or one charging stop, the arrow and the distance are large and centred; with three charging stops, a little smaller; with more, the usual size. When not all the stops fit, the list ends with "⋯ N more stops" and then the destination, which is no longer cut off. The other slots are unchanged.
- **DAB pictures**: a DAB station keeps its picture while the radio text changes, until the new song's slideshow arrives, instead of showing no picture for a few seconds in between.
- **Engine sound with MG4Zorst**: MG4Dash no longer crashes when the volume slider is let go, in the shortcuts menu's window or on the Sound page. A setting changed there (volume, engine, forced induction and its style, lift-off, profiles) shows at once and stays for up to a second while MG4Zorst confirms it, instead of jumping back to the old value for an instant.

## 1.9.2-beta9 (2026-12-14)

## What's new

- **Engine sound with MG4Zorst (MG4Zorst #1)**: with MG4Zorst 0.2.10 or later, MG4Dash can switch its engine sound on and off and set it. A new "Engine sound" tile in the shortcuts menu (not shown by default: add it with a long press on the menu) switches it on or off with a tap, and a long press opens its controls: engine, volume, forced induction and its style, lift-off. A steering-wheel star can switch it on or off too, and the Sound page has an "Engine sound" panel. MG4Zorst must allow it first: in MG4Zorst, Startup > Allow external app control. During a call it can be switched off, not on. Nothing is shown without MG4Zorst 0.2.10, or in maintenance mode.
- **Towing mode on the older firmwares (#214)**: on SWI68, SWI133 and SWI165, the tile now sets the car's own towing mode switch, as Settings > MG Pilot does, and the car then switches off the parking sensors and limits the driving aids itself. Before, it only switched off the parking sensors there. The tile reads its state from that switch, and the compatibility report shows it. Other firmwares unchanged.
- **Speed cameras: the official French list**: Settings > Speed cameras has one switch per source: OpenStreetMap (on) and the official list of fixed speed cameras in France (off by default; Ministère de l'Intérieur, data.gouv.fr, Licence Ouverte). The official list is downloaded with the same network rule as the zones (Wi-Fi only respected), checked once a month and used offline. A camera in both lists is announced once, with the official speed limit when OpenStreetMap has none; an official camera alone is announced in both directions.
- **Fog light button and climate popup at start**: they could be missing for a whole trip after a pre-heat or a quick start. When the car's system interface starts too close to MG4Dash's overlays, MG4Dash now reloads it at once (once per start, never in maintenance mode), and a failed read at start no longer switches the climate popup off. The climate popup's set point is drawn again after a pre-heat or a cold start.
- **Android Auto music**: the Android Auto source stays on the media card while Android Auto plays music, even when Android Auto's status says no phone is connected (seen after its service was restarted).
- **Older firmwares (#215)**: on SWI68 R46, SAIC's left dock and top bar no longer stay over the home screen at start and after MG4Dash closes SAIC's climate page (full screen).

## 1.9.2-beta8 (2026-12-13)

## What's new

- **Towing mode (#214)**: a new tile in the shortcuts menu (swipe down from the top of the screen). It is not shown by default: add it with a long press on the menu, and it is then in every profile. Like the car's own settings, it switches off the parking sensors, and the rear drive assist where fitted; the car's own service then limits the driving aids as it does for its towing mode. The tile shows the state read back from the car, so it is still on after a restart if the car kept the mode. It is offered on the same cars as the stock switch, and greyed while the car handles an attached trailer itself. The compatibility report has a new "Towing" line.
- **Profiles in towing mode**: while towing mode is on, a profile applies all its driving aids except the lane keeping mode and the collision warning, which towing mode manages, and their settings (sensitivity, sound, vibration). When the tile switches towing mode off, the current profile's lane keeping and collision warning are sent again. At start, a profile waits until the car says whether towing mode is on (2 minutes at most).
- **Fixes**: three texts name the right settings tab again (end of the gesture tour, layouts, Home Assistant token after a restore); the compatibility QR code holds the whole report again.

## 1.9.2-beta7 (2026-12-13)

## What's new

- **Maps stops on the guidance card**: when MG4Link sends the stops Google Maps plans, the guidance card shows them under the guidance, with the battery on arrival and at departure, the charging time and the arrival times. Tall place: every stop. Medium place: the next charger, a line for the stops left out, and the destination. Small place: the next stop. A touch on the small or medium card opens the whole route. Needs the MG4Link version with route stops.
- **Updates while driving**: updates of MG4Dash, MG4Link and Radio Dash are no longer blocked while driving; only maintenance mode blocks them.
- **Media card**: an app chosen on the card (web app, Spotify…) no longer switches back to the car's source after 6 s.
- **Lane warning in profiles (#209)**: once the car confirms the profile's value, MG4Dash no longer writes it again, so a change you make during the drive stays.
- **Climate**: the set temperature no longer stays on a test value (15.5 or 31.5 °C) when a climate key interrupts the temperature range check.
- **Rain radar**: no new download each time you come back to the home screen (at most every 10 minutes), and a growing wait after network errors.
- **Trips (#205)**: a restart of MG4Dash while driving no longer splits the trip in two when the odometer is read late.
- **Other fixes**: the detection of the start-up race with the system bar works again; maintenance mode writes nothing more; the FM country is checked less often; overlays install one at a time; update offers also for unusual installed version names.

## 1.9.2-beta6 (2026-12-12)

- One-pedal driving is hidden on cars whose configuration says they don't have it: driving card, Vehicle page, long press on the home regeneration gauge, the One pedal shortcut (greyed) and profiles (a profile with one-pedal applies Strong regeneration instead). A manual choice in the driving card's options (long press): Auto / Yes / No. The value is in the compatibility report (#213).

## 1.9.2-beta5 (2026-12-12)

## What's new

- **Calls on SWI68 and similar firmwares (#213)**: a call started from MG4Dash (Phone page or a contact shortcut) now opens the car's own call screen. While a call is in progress, a red banner at the top of the home screen and MG4Dash's pages shows the caller's name (or number) with a hang-up button; touch the banner to go back to the call screen, also for an incoming call after going home.
- **Automatic theme (#212)**: the car's own day/night display setting no longer keeps MG4Dash dark all day. It is only used at start-up, until the lights are read; then the lights and the sun (if the option is on) decide. The compatibility report shows why the theme is dark or light.
- **Lane warning sound in profiles (#209)**: when the car has not reported the lane departure warning sound and vibration yet, MG4Dash now writes the profile's setting, checks the car keeps it and only warns if it does not hold. The profile editor offers only the lane keeping modes your car has.
- **Station logos on the media card (#210)**: in the media card's options (long press), FM station logos can be shown on the right or as a watermark like in MG4Radio, their download can be switched off, and the logos kept can be cleared. Solid and see-through logos are both shown cleanly, and DAB+ station logos sent by MG4Radio use the same layouts.
- **"Trip" card renamed "Energy use"**, so it is no longer mistaken for Recent trips. On a new install it is no longer on the default home screen (existing home screens are unchanged).
- **Data counter**: MG4Radio's own traffic (station logos) has its own line.

## 1.9.2-beta4 (2026-12-11)

## What's new

- **FM station logos (#210)**: when MG4Radio sends the logo of the FM station playing, the media card shows it like a DAB picture or a cover, whole, with the play button in its colour; a see-through logo keeps the card's outline. Needs the MG4Radio version with FM logos.
- **FM radio country (#210)**: in the media card's options (long press), when MG4Radio is installed: Automatic (found from the position) or any country, for the station logos.
- **Energy flow card (#197)**: when driving, the flow takes the Energy card's power bar colours for your version's range (blue, then orange, red near the maximum; XPower scale), green when regenerating or charging; the battery's frame lights up like the wheels and motors; the car shows more on the dark theme.

## 1.9.2-beta3 (2026-12-11)

## What's new

- **Lane departure warning in profiles (#209)**: a profile's lane warning sound and vibration are applied even when the car reports its lane settings late at start; a setting the car never reports is sent again at the next READY.
- **Energy flow card (#197)**: easier to see, in the light theme too (fainter car, bolder wheels, shafts, arrows and charge sweep); only the rear wheels light up when regenerating, XPower included; no front axle drawn on a rear-wheel-drive car; upright, the battery fills from the bottom; "Rear-wheel drive" and "All-wheel drive" labels.
- **Steering wheel stars (#207)**: the Android Auto action is now a toggle: it opens Android Auto, or goes back to MG4Dash's home when Android Auto is already in front.

## 1.9.2-beta2 (2026-12-10)

## What's new

- **Battery detected by itself**: until you choose one, MG4Dash tells the 51, 64 or 77 kWh battery from the pack voltage at rest, once, and shares it with MG4Link. A choice made by hand in either app switches the other.
- **Heated seats and steering wheel (#206)**: on SWI69, SWI131 and SWI132 they follow what the car declares, like the stock climate screen. An SWI133 is taken for a 64 kWh until a battery is known, so they show on a fresh install.
- **Screen turning on with the car locked (#203)**: MG4Dash only turns the screen back on at start if it had turned it off itself.
- **Trip split in two (#205)**: a restart of MG4Dash during a drive no longer splits the trip.
- **Steering wheel stars (#207)**: a star can open Android Auto (the same as the bar's button).
- **Window calibration (#198)**: no longer needs the lever read in P.
- **Energy flow card (#197)**: a new home card showing where the energy goes.
- **OpenStreetMap map**: the guidance panel can be turned off.
- **Climate pop-up**: the calibrated set point is shown at the first opening after a start too.
- **Car views**: rear wheels turn in the three-quarter view (#202), XPower wheels and brakes fixed, Luxury 18-inch wheel lighting fixed, cable animated when plugged in.
- **Compatibility report**: the car's equipment and configuration bytes and the battery detection, to recognise more cars.
- **Smaller app**: 21.3 MB to 16.1 MB, nothing removed.
- **Reliability**: installs, downloads, climate commands, window closing and the SAIC overlays at start made sturdier.

## 1.9.2-beta1 (2026-12-09)

## What's new

- **Rain radar on the map (#200)**: long press the map card › *Rain radar* (off by default). Rain from RainViewer over the OpenStreetMap map, refreshed every 10 minutes while the map shows. Turning it on sets the map zoom to 11, where showers are visible; the map's default zoom is now set with − / +, from 9 to 18. Turning it off brings your zoom back. Nothing is downloaded while the option is off.
- **Update checks (#201)**: when GitHub limits checks from your connection (shared mobile networks), the Updates line now says so with the time to try again, instead of a generic error, and official releases are still found without GitHub's API. A wrong car date or time is named when the secure connection is refused. Fewer requests per check.
- **SWI165 (#195)**: heated seats and steering wheel buttons shown without setting anything.

## 1.9.1 (2026-12-09)

**MG4Dash 1.9.1: recommended update for everyone.** If MG4Dash ever freezes, you can now always get the original SAIC home screen back. Install over 1.9.0 or any beta.

**If MG4Dash freezes**
- **Automatic**: MG4Dash Rescue detects a frozen or crashing home screen and puts the SAIC home back within one or two minutes.
- **Steering wheel**: hold **both star buttons together for 10 seconds**. The SAIC home comes back.
- **USB stick**: plug in a USB stick with an empty file named `mg4dash_rescue.txt` at its root. The SAIC home comes back.
- **After "Replace SAIC home"**: tap "Keep MG4Dash as home?" within 30 seconds, otherwise the SAIC home comes back on its own.

**New**
- **Car card**: indicators, stop lights and turning wheels on the drawn car, also on the Vehicle page.
- **Tyre temperatures** under each pressure.
- **Risk of ice**: a snowflake next to the outside temperature at 3 °C or below.
- **Media card**: back on Android Auto, Bluetooth or USB when it reconnects, if that is your startup source.

**Fixes**
- Enhanced climate pop-up on SWI131.
- Fog light button no longer switched off by mistake.

## 1.9.1-beta3 (2026-12-08)

## What's new

- **Media card back on your source (#199)**: when Android Auto, Bluetooth or USB reconnects (after the car starts, a phone that drops, a cable plugged back), the Media card goes back to it after 5 seconds, unless you chose another source in the meantime.

## 1.9.1-beta2 (2026-12-08)

## What's new

- **Steering wheel way out (#196)**: hold **both star buttons together for 10 seconds** and MG4Dash Rescue puts the original SAIC home back. Rescue listens to the wheel itself from the start of the car, so it works even if MG4Dash is frozen.
- **Confirmation after "Replace SAIC home" (#196)**: MG4Dash asks "Keep MG4Dash as home?". Without a tap within 30 s (frozen screen, touch screen not answering, car switched off), Rescue puts the SAIC home back on its own.
- **Checked return to the SAIC home**: after every return to the SAIC home, Rescue checks that the Home button really opens it, and tries again if not.
- **Car colours closer to the real ones**: Fizzy Orange and Brighton Blue are solid (no longer metallic), Hunter Green is matte.
- **Indicators and stop lights** look like light coming out of the lamps: soft glow instead of a sharp line, rear indicators moved to the right place of the lamp.
- **XPower wheels**: brake disc and caliper no longer turn with the rim, thin rim edge added. The centre logo turns on itself in 3/4 view.
- **Safer rescue**: after a return to the SAIC home, MG4Dash wakes up again at once (its three-finger gesture and the explanation are there right away). Crashes and freezes are now counted over 10 minutes only, so a rare crash on a long trip no longer hands the car back to SAIC. If MG4Dash Rescue cannot be installed, the reason is shown and you can still go back to MG4Dash after a warning.
- **Car data more robust**: a car value that fails to read once is no longer dropped until the next start (tyres, indicators, brake).

## 1.9.1-beta1 (2026-12-08)

## What's new

- **Car card comes alive (#182)**: the indicators blink on the drawn car, the stop lights come on when you press the brake pedal, and the wheels turn with the car's speed (backwards in R). Option "Animations" in the card's long-press menu, on by default, per profile. Switched off, nothing is read.
- **Tyre temperatures** under each pressure on the Car card (long-press option, on by default).
- **Vehicle page**: the same animations. The car, its lights, its title and the tyre pressures now appear together, when the page opens and when you switch between 3/4 and side view.
- **Risk of ice**: a snowflake next to the outside temperature on the Weather widget and the Vehicle page, at 3 °C or below. It blinks for 3 minutes after the start.
- **Frozen or crashed home screen (#193)**: MG4Dash Rescue 16 now spots a home screen that freezes or keeps crashing, even right after the car starts. It repairs MG4Dash, or puts the original SAIC home back, in about a minute or two, without leaving you on the "choose a home app" screen. Reading the car can no longer freeze the home screen. If needed, a file named `mg4dash_rescue.txt` at the root of a USB stick also brings the SAIC home back (an empty file is enough).
- **"Replace SAIC home"** now waits until MG4Dash Rescue is installed and ready.
- **Fog light button**: no longer switched off by mistake when the system's layout cannot be read.
- **Climate pop-up on SWI131 (#192)**: indicator lamps and set temperature are back.
- **Keep climate on** tells MG4Link that the driver is away (MG4Link #98).
- **Front wheel in 3/4 view**: no more still piece at the top of the rim while it turns.
- **Log**: no line lost when the log is saved, in particular just before a crash.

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
