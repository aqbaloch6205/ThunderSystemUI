# Thunder SystemUI

`com.thunder.systemui`: settings page and SystemUI hooks for the Thunder OS status bar (Android 17 AOSP).
First target: **signal and Wi-Fi icons**. More status bar items follow the same pattern.

**System app, no app-drawer icon.** The "Status bar" card in Thunder Styles opens it
(`com.thunder.systemui.action.OPEN`, Styles has `<queries>` for this package) and lands on the **System UI list**
(`SystemUiActivity`: Status bar, then Notifications, Quick settings (shade lock), ... marked "Soon" until they have a page).
Manual: `adb shell am start -a com.thunder.systemui.action.OPEN`; straight to the Status bar page:
`adb shell am start -a com.thunder.systemui.action.STATUS_BAR`.

## Page
A fixed preview at the top (status bar mock with a moving signal, Dark / Light switch), one list of tiles below it,
chosen with the floating **Signal / Wi-Fi** switch (each has its own list, see below), **Show empty levels** switch. Same glass controls as Styles / Lock Styles
(`Controls.kt`, `GlassControls.kt`, `Liquid.kt` are copies, keep in sync).

| Key (Settings.System) | Meaning |
|---|---|
| `thunder_sb_signal_style` | 0 Stock (the ROM's round bars), 1 iOS, 2 One UI, 3 HyperOS, 4 Dots, 5 Nothing, 6 Outline, 7 Stairs, 8 Bubbles, 9 Slant, 10 Pixel, 11 Thunder, 12 Stack, 13 Diamonds, 14 Radar, 15 Equalizer, 16 Ring, 17 Hive, 18 Spikes, 19 Bolt Bars, 20 Storm, 21 Pulse, 22 Pyramid, 23 Candles, 24 Stars. Default (key not set): 11 |
| `thunder_sb_wifi_style` | 0 Stock (exact stock vector), 1 iOS, 2 Pixel, 3 One UI, 4 HyperOS, 5 Nothing, 6 Outline, 7 Flat, 8 Ripple, 9 Blocks, 10 Thunder, 11 Chevron, 12 Stack, 13 Halo, 14 Radio, 15 Heart, 16 Target, 17 Spokes, 18 Surge, 19 Cut, 20 Rainbow, 21 Wavy. Default (key not set): 10 |
| `thunder_sb_bridge_ver` | written by SystemUI (SysUiBridge.init): the code version SystemUI really runs |
| `thunder_sb_dual_stack` | 1 = with two SIMs, one stacked icon (`hook/DualSim.kt`), default 0 |
| `thunder_qs_motion` | 1 (default) = QS open motion in the Thunder shade (`hook/OpenMotion.kt`), 0 = plain slide |
| `thunder_sb_data_style` | network type badge (5G / 4G / LTE / H+ ...): 0 Stock (the ROM's vector), 1 iOS, 2 One UI, 3 HyperOS, 4 Pill, 5 Outline, 6 Thunder, 7 Underline, 8 Brackets, 9 Tag. Default (key not set): 6. Changes apply live, also back to Stock |
| `thunder_sb_dim_empty` | 1 = unused levels faded (default), 0 = not drawn |

Stock (0) means SystemUI is untouched. Needs `WRITE_SETTINGS`: platform key, or on a test install the page opens
"Modify system settings" once.

## Wi-Fi / Bluetooth / Hotspot card (`hook/NetPanel.kt`, `hook/Hotspot.kt`, v181)
Single tap on Bluetooth, long-press on Wi-Fi or Hotspot, in the Thunder shade. Switch on top, refresh button, scrolling list. Tapping a row opens a
sheet inside the card: password (the phone keyboard; the card takes FLAG_ALT_FOCUSABLE_IM off the shade window while typing), progress, details (disconnect / forget).
Enterprise and WEP networks still go to Settings. Runs inside SystemUI and uses its permissions.

## SystemUI side
`smali/` has the patch for the A17 SystemUI smali (4 one-line call changes + one new `ThunderHooks.smali`), see
`smali/README.md`. The drawing code is Kotlin in this app (`SignalArt.kt`, `hook/SysUiBridge.kt`,
`hook/ThunderIconDrawable.kt`); SystemUI loads it from here, so a bug can only fall back to the stock icon.

## Build
GitHub Actions (`.github/workflows/build.yml`) builds the debug-signed APK, and a platform-signed one when the
`PLATFORM_PK8_B64` / `PLATFORM_X509_B64` secrets exist. ROM: `/system_ext/priv-app/ThunderSystemUI/`.

## After an update: SystemUI must restart
SystemUI loads `SysUiBridge` once and keeps that copy until SystemUI restarts, so after installing a new version it
still draws with the old code (wrong icons, new styles missing). The page compares `thunder_sb_bridge_ver` with its own
`StatusKeys.VERSION` and shows a **Restart SystemUI** card when they differ (`am force-stop` + `am crash`, through `su` if refused;
force-stop alone does not restart a persistent process). Style ids are append-only for the same reason. Bump `StatusKeys.VERSION` + `versionCode` per release.
The smali does not change.

## Icon box
SystemUI gives the icon a slot of **17.6 x 12.3 dp** (the stock Wi-Fi vector size) and fits whatever drawable it gets into
it. A square drawable (17 x 17) is shrunk to 12 x 12, which is why the first styles looked small next to the stock ones.
Every style is drawn for `SignalArt.BOX_W x BOX_H`, the bridge returns drawables of exactly that size. Stock Wi-Fi in the
page is the stock vector itself (`STOCK_WIFI_DATA`), so the preview matches the real bar.


## Battery styles (thunder_sb_battery_style)
0 Stock, 1 Thunder (default), 2 iOS, 3 One UI, 4 Ring, 5 Vertical, 6 HyperOS, 7 Text, 8 Dots, 9 Blocks, 10 Classic, 11 Glow Pill, 12 Squircle, 13 Hexagon, 14 Underline, 15 Segments, 16 Slant, 17 Gauge, 18 Stairs, 19 Tag, 20 Liquid, 21 Orb, 22 Dot Ring, 23 Strike, 24 Bracket, 25 Glass, 26 Knob, 27 Ticks, 28 Drop, 29 Heart, 30 Star, 31 Eye, 32 Pac-Man. Size slider 70-140 %.

## Status bar size and position (page tab "Layout")
`thunder_sb_bar_layout` = 12 comma separated numbers: for home start, home end, lock start, lock end the size in % (50-200),
the move left / right in dp (-60..60) and the move up / down in dp (-30..30). Default `100,0,0,...`. SystemUI side:
`hook/BarTuner.kt`, called from the smali `ThunderHooks.statusBar(view)` at the end of `onFinishInflate` of PhoneStatusBarView
and KeyguardStatusBarView (see `smali/README.md`). Start half = clock side, end half = icon side.


## Data badge (v40, page tab "Data")
`DataArt.kt` draws the badges, `hook/DataIconDrawable.kt` is the drawable SystemUI shows (it reads `thunder_sb_data_style` live, and with Stock it draws the ROM's own vector). Bridge op `"data", drawableRes, context`; the resource entry name (`ic_5g_plus_mobiledata`) gives the text, anything else stays stock. Badge slot height `DataArt.BOX_H` = 12 dp, the width follows the text. Smali: see `smali/README.md` (one patched file + two new methods in ThunderHooks).

## Data names + activity arrows (v36, page tab "Data")
`thunder_sb_data_label`: 0 As ROM (default), 1 Numbers (E / G / 1X -> 2G, H -> 3G, H+ -> 3G+, LTE -> 4G, LTE+ -> 4G+), 2 Letters (2G -> E, 3G -> H, 3G+ -> H+, 4G -> LTE, 4G+ -> LTE+). 5G never changes. `DataArt.relabel`, read live in `DataIconDrawable` (a renamed badge with Stock style is drawn as plain text, the ROM vector cannot say "2G").

**v59: the "Small icon on signal" switch is gone, the OEM look is always on** (`thunder_sb_small_type` is no longer read, `Oem.enabled()` is always true). The network type sits small at the top left of the signal bars and the up / down data arrows right under it (lit = data moving, otherwise faded). The Data tab badge styles (Stock = plain bold text, iOS, One UI, HyperOS, Pill, Outline, Thunder, Underline, Brackets, Tag) are drawn on this small type (`OemArt.badge` -> `DataArt.draw`, style read live from `thunder_sb_data_style`; boxed styles are a bit smaller). Mobile data off (`Settings.Global.mobile_data` = 0, not airplane mode): the ROM drops the type, SystemUI keeps the last one (`OemState.dataOff`, set in `SysUiBridge.type`) and the arrows are not drawn at all (not even faded); when data comes back they return. **v63:** the type is live like on OEM ROMs: `Oem.refresh` checks telephony (`Oem.radio`: `ServiceState.state == IN_SERVICE`, data / voice RAT) every second. Emergency calls only / no service / radio off = no type at all (also when the ROM still gives one); 2G / 3G from the radio replaces a stale 4G / 5G name (2G only mode; 4G vs 5G is left to the ROM, NSA shows LTE in `dataNetworkType`); the fallback type (`offType`) uses the live radio technology and keeps the ROM's exact name only for the same generation, unknown RAT = no type. No smali change. **v62:** what an icon draws is worked out in one place, `Oem.refresh` (`OemState.shown` / `noArrows` / `isData`), when the ROM reports the type AND once a second in `Oem.poll`, so it also works after a SystemUI restart or reboot with data off (telephony may answer late). Type = the ROM's, else (data off on the data SIM, or any SIM that does not carry data while not stacked: every SIM shows its own type) `Oem.offType`: telephony's network type (data, else voice RAT; no service = none), the ROM's more exact name (4G+) kept when it is the same generation. Arrows only on the data SIM with data on. With no arrows the column is only as wide as the badge (`OemArt.slimCol`, `OemSignalDrawable` width + draw use it), no empty room beside it. Stacked: one badge (the data SIM's). Speed only on the data SIM's icon. **v61:** the type is always a badge, Stock (0) or an unknown id draws the Thunder look (default), never plain text. Data off: `Oem.dataOff` uses `TelephonyManager.isDataEnabled` (the `mobile_data` setting alone is wrong on dual SIM: `mobile_data<subId>`); only the data SIM's icon (`Oem.isDataSim`, stacked or not) keeps the type: the icon's own last one, else the one saved per SIM in `thunder_sb_last_type_<subId>` (survives a SystemUI restart), else telephony's network type (`Oem.offType`); no service = no type. **v60:** the network speed is hidden and takes no room while no network is connected (no Wi-Fi and no mobile data: `Oem.online`, `ConnectivityManager.activeNetwork`, checked once a second in `Oem.poll`; width re-laid out on change). `OemArt.kt` draws the column, `hook/OemSignal.kt` has `OemSignalDrawable` and `Oem`. Bridge ops: `"type", mobileIconView, resId` and `"arrow", imageView, kind, visible` (kind 1 = in / down, 2 = out / up). The Data names option applies to the small type too.


## IMS call icon (v65 / v66, page tab "IMS")
`thunder_sb_ims_style`: 0 Stock (default, the ROM's own vector), 1 VoLTE, 2 HD, 3 4K, **v66:** 4 2K, 5 8K, 6 UHD, 7 FHD, 8 HD+, 9 Pill, 10 HD Line, 11 VoLTE Line, 12 Plain, 13 Call HD, 14 Bolt, 15 Heart, 16 Star, 17 Underline, 18 Bracket, 19 Ticket, 20 Split, 21 Live, 22 HD Bars (ids are append-only). Applies to the VoLTE, VoNR and Wi-Fi calling icons of the status bar and the shade. The ROM (ImsIconSet) already picks one of four icons per technology: single (one SIM phone, no number), SIM 1 only, SIM 2 only, both SIMs (1 and 2 stacked); the styles redraw each of the four (`ImsArt.kt`, kind SINGLE / SIM1 / SIM2 / DUAL). VoLTE and HD are the OEM vectors (exact paths); every other look is a text label (`ImsArt.label`, outline taken at size 100 and scaled, capitals 4.6 to 5.4 units high) in a box / pill / outline / plain, with the SIM digits on the right. VoLTE Pill / VoLTE Line / Plain write VoLTE, VoNR or VoWiFi by technology. `hook/ImsIconDrawable.kt` is the drawable SystemUI shows (style read live, Stock draws the ROM vector); bridge op `"ims", icon, imageView`. Smali: `smali_ims/` (1 new self contained class + 1 added line, ThunderHooks untouched). The page preview cycles single, SIM 1, SIM 2, both.

**v66 fixes**
- 4K was a solid black pill: the text was subtracted with `Path.op`, which fails on shapes this small. Text is now punched out with CLEAR inside a layer (`Glyph.cut`), no path op.
- Two call icons: the ROM draws the old VOLTE icon inside the mobile signal group (one per SIM, left of the signal) AND the IMS pipeline icon (separate status bar icon). `hook/ImsHub.kt` finds the old icon (ImageView whose id name contains volte / vonr / vowifi, in the mobile group found by the existing `"type"` op, else elsewhere in the same bar), puts an `ImsIconDrawable(legacy = true)` into it (SIM number from the group's subId, no number with one SIM; a pre-draw listener puts it back when the ROM sets its own drawable again) and, while that works, the pipeline icon draws nothing (`hidden`, GONE, no room). If the old icon is not found the pipeline icon stays visible with the style, so an icon is never lost. `thunder_sb_ims_one` (default 1, switch "One call icon only"): 0 = both icons get the style. `thunder_sb_ims_diag` is a text SystemUI writes ("groups=1 legacyVolte=mobile_volte mode=one icon pipeline=hidden"), shown at the bottom of the IMS tab. No smali change from v65.

## Network speed (v58, page tab "Data")
`thunder_sb_speed` (0 / 1, default 1) and `thunder_sb_speed_idle` (1 = hidden while nothing moves). One look, the OEM one: a bold number over a small unit (`0.00` / `KB/S`, then MB/S, GB/S), no arrows, download + upload together. It is part of the signal icon: `OemSignalDrawable` draws it on the left of the network type with no extra gap (the type text sits about 5 dp inside its column, like the stock look) and adds its width to the icon , on every icon that shows the network type, i.e. the data SIM's, in the home bar, the lock screen bar and the shade, stacked or not (`Oem.speedOwner` = `label != null`). `Oem.poll` reads `TrafficStats` total bytes once a second (the same loop as the data arrows) and redraws the owner. `NetSpeedArt.kt` draws it (page preview `SpeedPreviewView` too). No smali change.

The ROM (Infinity X) has its own `com.android.systemui.statusbar.NetworkTraffic` (tuner keys `network_traffic_enabled / _mode / ...`). It is never used: `hook/StockSpeed.kt` (called from `BarTuner.apply`, home and lock bar) keeps that view and its `CustomStatusBarItemHolder` GONE, always, found by class name. The view stays in the layout on purpose (ROM code holds a reference; removing it from `status_bar.xml` could crash SystemUI). The ROM's own Network traffic settings page therefore has no effect.

Defaults of the sliders (`OemAdj`): data type 120 %, 4.0 dp right, 1.25 dp up; data arrows 110 %, 1.0 dp left, 0.5 dp down. The default strings of earlier versions are migrated.

## Hooks and the bridge (how SystemUI talks to this app)

Nothing is drawn by the ROM for our features. The ROM SystemUI only gets a few **hooks** (tiny smali calls), and every hook asks the **bridge**
for the real work. The bridge is Kotlin in this app, so changing a look or a behaviour is an app update, not a SystemUI rebuild.

```
SystemUI (stock code)           smali hook                          this app (Kotlin)
---------------------           ----------                          -----------------
ThemeIconController, ...  --->  ThunderHooks.xxx(...)        --->   hook/SysUiBridge.apply(arrayOf(op, ...))
NotificationPanelViewController
  .setExpandedHeightInternal --> ThunderSkin.hook(...)       --->   hook/SysUiBridge.apply(arrayOf("skinUpdate", ...))  -->  hook/ThunderSkin.kt
```

- **Loading.** A hook does `createPackageContext("com.thunder.systemui", CONTEXT_INCLUDE_CODE | CONTEXT_IGNORE_SECURITY)`, takes its class loader,
  loads `com.thunder.systemui.hook.SysUiBridge`, makes one instance and keeps it in a static field (`ThunderHooks` for the status bar hooks,
  `ThunderSkin.sFn` for the shade skin). The bridge is a `java.util.function.Function<Array<Any?>, Any?>`: `apply(arrayOf(op, args...))`.
- **Fail safe.** Every hook is wrapped in try / catch. A bridge that returns null, throws, or is missing means **stock behaviour**
  (the ROM's own icon, the ROM's own shade). Because of that a bug in the app can not brick SystemUI.
- **Settings are the contract.** The page writes `Settings.System` keys (`thunder_*`), the bridge and the smali read them live. No restart for a changed setting.
- **Restart after an update.** SystemUI keeps the loaded bridge until it restarts (see "After an update"). Bump `StatusKeys.VERSION` and `versionCode` together.
- **Bridge ops** (`hook/SysUiBridge.kt`, doc comment on top): `init`, `signal`, `wifi`, `data`, `type`, `arrow`, `ims`, `battery` (+ `bw bh bs bdraw btint`),
  `bar`, `win`, `barh`, `stacked` for the status bar, and `skinUpdate` for the Thunder shade skin. Op names and argument
  order are part of the contract with the smali: **append new ops, never change an old one**, otherwise an old SystemUI smali breaks.
- **Adding a hook.** (1) find the one stock method that decides the thing, (2) at its start add a static call that returns "handled / not handled"
  (or the replacement value), (3) put the op into `SysUiBridge.apply`, (4) keep a stock fallback when the op returns null.

## Thunder shade (v75b): a glass skin on the STOCK shade

The old Thunder shade (its own window, v69 to v74) is gone. The stock shade keeps doing everything (pull gestures and their gates, window, lock screen,
heads-up, scrim, window blur). Thunder only changes what is drawn on the stock `NotificationPanelView`. Code: `hook/ThunderSkin.kt` (look + logic),
smali `shade/ThunderSkin.smali` (hook + loader).

| Key (Settings.System) | Meaning |
|---|---|
| `thunder_skin` | 0 / 1, default 1: the "Thunder shade" switch (page: System UI list, Quick settings). 1 = glass skin, 0 = stock look. Live. |
| `thunder_shade_single` | 0 / 1, default 1: 1 = single shade (header, 8 tiles, brightness pill, notifications card below), 0 = split: a pull from the left half opens notifications only, a pull from the right half quick settings only (an open by command: expandToNotifications = notifications, expandToQs = quick settings). Live, the skin is rebuilt. |

The old `thunder_shade_block` is not read any more (smali helpers are pass-through), a value saved earlier does nothing.

### How it works
- `NotificationPanelViewController.setExpandedHeightInternal` calls `ThunderSkin.hook(controller, height)`. The hook reads the panel view, `mBarState` and
  `getMaxPanelTransitionDistance()` and asks the bridge (`skinUpdate`). **v75b: expansion = height / max panel distance**, the height where the stock shade is fully
  open (it depends on the content), so the skin reaches the bottom when stock does (v75 divided by the view height and stopped short).
- The skin is one child (`SkinView`, tag `thunder_skin`) of the stock panel. It is on when `thunder_skin` != 0, bar state is not KEYGUARD (1) and the shade is more than 2 % open.
  Lock screen and heads-up stay stock.
- Stock content is hidden while the skin is on, three ways: `NotificationPanelView.drawChild` skips every child except the skin; the stock `NotificationStackScrollLayout`
  and `qs_frame` (found anywhere in the window) get `transitionAlpha = 0`; and the panel is invalidated when the skin flips on / off so no stale display list keeps them visible.
  Everything is put back when the skin turns off.
- Look: frosted dark glass in every theme (a smoky tint over the stock window blur, never a white sheet).
- Any failure (bridge missing, exception) = skin off = stock look. Logs: `adb logcat -s ThunderSkin` (`skin added to ... single=..`, `skin on=true/false`).

### v75o (app + 3 smali files, versionCode 89)
- **Stock tiles, our view.** The skin no longer has fixed tiles: it reads the ROM's own `QSTile` objects (`CurrentTilesInteractorImpl`, captured by the smali into `shade.ThunderSkin.sTiles`) by reflection: label, secondary label, icon drawable, state, click, long click. The default panel is the stock list, every tile 1x1.
- **Edit mode** (pencil in the header, "Done" to leave): every platform tile of the stock factory (`QSFactoryImpl.mTileMap`) is offered under "Available tiles"; tap = add, red button = remove, long press + drag = move, the round handle at the corner of the selected tile = resize in cells, 1x1 .. 4x4 on a 4 column grid (first fit, like the OEM control centres). "Reset" = back to the stock list. Layout is saved in `Settings.System thunder_qs_layout` ("spec|w|h;..." / "" = default / "none").
- Tile looks by size: 1x1 icon + name, Nx1 icon + name + state, bigger = large icon, name and state at the bottom.
- **Status row**: split around the camera cutout (clock + carrier left, icons right, overflow left of the cutout, never over the clock). Right to left: battery, Wi-Fi, signal, then the stock status bar icons (alarm, VPN, hotspot, location, ringer ...) read from the stock icon list (`StatusBarIconControllerImpl`, smali `sIcons`).
- Without the smali the skin falls back to the 8 built-in tiles / own marks (v75n behaviour).
- **Smali (3 files):** `shade/ThunderSkin` (two static fields), `qs/pipeline/domain/interactor/CurrentTilesInteractorImpl` and `statusbar/phone/ui/StatusBarIconControllerImpl` (one `sput-object p0` right after `Object.<init>`).
- Not compiled here (no Android SDK in the sandbox): the Kotlin parses, CI does the real build. Log tag `ThunderSkin`, build tag `v75o`.

### v75n (app only, smali unchanged, versionCode 88)
- **Split shade: quick settings fill the whole screen.** A pull from the right half (or an open by command to quick settings) now gives a full height sheet: 2 columns x 4 rows of big tiles (icon, name, On / Off) that share every pixel between the header and the brightness pill (`TilesView.setFull`, row height 56..150 dp).
- **Real tiles** (`ThunderSkin.Live`): Wi-Fi, Bluetooth, Mobile data, Torch, Auto-rotate, Airplane, Do not disturb, Battery saver. Tap = switch, long press = the matching Settings page (and the shade closes). States follow the system live (receivers + observers while the skin is attached, plus a 1 s refresh while it is shown). Hidden / system calls (`setWifiEnabled`, `setDataEnabled`, `setPowerSaveModeEnabled`, `setAirplaneMode`, `collapsePanels`) go through reflection: a missing method is a no-op, never a crash.
- **Brightness pill writes the real brightness** (perceptual gamma curve -> `DisplayManager.setBrightness`, fallback `Settings.System.screen_brightness`), re-read every time the shade opens.
- **Status row** on top of the shade (the stock shade header is hidden with the stock content): clock + carrier, airplane / DND / Bluetooth / torch marks, mobile signal, Wi-Fi (while connected) and battery, drawn with the styles picked on the Thunder page (`thunder_sb_signal_style`, `thunder_sb_wifi_style`, `thunder_sb_battery_*`, `thunder_sb_dim_empty`).
- The gear in the header opens Settings.
- Install: APK versionCode 88, then restart SystemUI. Log tag `ThunderSkin`, build tag `v75n`. Not compiled here (no Android SDK in the sandbox): the Kotlin parses, CI will do the real build.

### Not done yet
Tiles, brightness and notification rows are still a look only (skeleton rows, the pill moves but does not write brightness). Next: real tiles, real notifications, lock screen pull.

### Smali files (SystemUI)
(v75c) the smali now also records where a touch went down (`ThunderSkin.down`, called at the start of `TouchHandler.onInterceptTouchEvent` / `onTouchEvent`) and how a command opened the shade (`ThunderSkin.mode`, in `expandToNotifications` / `expandToQs`); the skin picks the side when it turns on. The stock `scrim_notifications` (the faint rounded panel behind) is hidden too while the skin is on. Log: `open side=..`, `muted <class> id=..`, `skin touch x= y=`.

(v75d, app only, no smali change) the skin has `translationZ = 2000` so it gets touches before any stock child: touches go to children ordered by Z, stock rows / footer buttons have a positive Z and were asked first even when hidden (log: stock opened Notification history from the footer while the skin only saw some DOWNs).

(v75e, app only, no smali change) v75d did not compile (`ViewOutlineProvider.NONE` does not exist), so the touch-order fix never shipped and the v75c log still showed a stock notification (termux) opening under the skin with no `skin touch`. Fixed with `outlineProvider = null`; `SkinView.dispatchTouchEvent` now always consumes while visible; the `skin added` log line shows `z=` and the child index.

(v75g = v75f + a `shoved <class> z= parents:` log line that shows where the stock list sits in the window; build tag in logs is `v75g`)

(v75f, app only) v75e log: stock notification (termux) still launched with no `skin touch` before it. Muted interactive stock views (NSSL, qs_frame) are now also translated 100000 px sideways while the skin is on (hit-testing can't reach them; restored when the skin turns off). Logs: `open v75f ...`, `skin v75f added ... z=`, `skin dispatch DOWN`. If `open` has no `v75f`, SystemUI was not restarted after the install.

(v75i, app only, smali = v75h) the v75h route skipped the window's own onInterceptTouchEvent / onTouchEvent, which is what drives the shade gesture in this ROM (handleExternalInterceptTouch / handleExternalTouch), so the shade could not be closed. route() now replays ViewGroup's logic with the panel as the only child: window intercept first, CANCEL to the panel when it steals, window onTouchEvent after. Log (v75h): the stock list sits in `SharedNotificationContainer` directly in the window, not in the panel.

(v75h, smali) `NotificationShadeWindowView.dispatchTouchEvent`: the final `super.dispatchTouchEvent` is now `ThunderSkin.route(view, event)` first. If the skin is on at DOWN, the whole gesture is dispatched straight to the stock panel view (stock intercept/collapse still runs, skin is first child by Z) so no other window child (the stock notification list) gets it. Returns -1 = stock path. Never throws.

Replace: `shade/NotificationShadeWindowView`, `shade/ThunderSkin`, `shade/NotificationPanelViewController`, `shade/NotificationPanelViewController$TouchHandler`, `statusbar/LockscreenShadeTransitionController`, `shade/ThunderSkin`.
`shade/NotificationPanelView` (drawChild) and `statusbar/phone/StatusBarKeyguardViewManager` are unchanged since v73. **Delete `shade/ThunderShade.smali`.**
`thunderBlocked / thunderFilter / thunderForce / thunderTop` in NPVC and `thunderBlocked` in LockscreenShadeTransitionController are pass-through stubs: stock
`TouchHandler` and the lock screen code still call them, they do nothing.

### Install
Install the APK (versionCode 83), restart SystemUI. If `thunder_skin` was saved as 0 earlier: `settings put system thunder_skin 1`.

Commit: `fix(shade): skin fills to stock max height, hides stock notifications, frosted glass, single + split layout, drop the old shade block (v75b)`

### v75p (app only, versionCode 90)
- Tile grid: the half-screen height cap is gone (it cut the last tile row); a tile never has a blank icon (stock drawable copy, else glyph, else a ring with the first letter).
- Split shade, quick settings side, redesigned like the vivo control centre: big clock + two line date + round edit / settings buttons, no clock in the status row, a glass card with rounded icon plates (active = white plate / blue icon), 3 rows per page with swipe + page dots, a glass card with brightness (trailing "A" = auto brightness) and media volume (trailing bell = ringer / vibrate). The single shade and the edit mode keep the box style.
- No new smali. Build tag `v75p`.


### v75q (app only, versionCode 91)
Tile styles for the quick settings tiles. Settings.System keys (read live in SystemUI, no restart; `QsStyles.kt` is shared by the shade skin and the settings page preview):

| Key | Meaning |
|---|---|
| `thunder_qs_style` | 0 Vivo (default), 1 Thunder (old glass box: icon + name inside, scrolling grid), 2 Round, 3 Square, 4 iOS (per tile colour), 5 Squircle, 6 Outline, 7 Flat. Ids are append-only |
| `thunder_qs_titles` | 0 / 1, default 1: name under every 1x1 tile (off = icons only) |
| `thunder_qs_big_top` | 0 / 1, default 1: Wi-Fi + mobile data as two big 2x1 tiles on top (vivo). The settings page switch also rewrites an already saved `thunder_qs_layout` (`QsStyles.applyBigTop`) |

- **Every style except Thunder = the vivo control centre layout**, in the single shade, the quick settings side of the split shade and the editor: big clock header, big tiles above a glass card (3 rows per page, swipe, dots), brightness + volume card. The grid now draws its own cards (`QsGrid.cardBox`), the big tiles (`head`) sit above the first card. Thunder keeps the old box look.
- **Editor follows the style.** Plate styles: "Customise" header with round reset + check buttons (`HeaderView.custom`), help line, a glass card with the tiles, divider "Hold and drag to add tiles", a card with the available tiles. Thunder: the old editor (pencil / Done, Reset chip). Drag, resize handle and remove button work in every style.
- **Big tile** (2x1): round icon plate, name (+ state), chevron. Tap = switch, chevron or long press = details page (`hitKind` 6 / 7).
- **Wi-Fi tile icon fixed**: the stock drawable came out with a tilted fan and a drop under it when tinted. Wi-Fi / internet and mobile data tiles now use our own icons (`Glyph.WIFI`, `Glyph.DATA`, chosen by `glyphFor(spec)`); `drawIcon` prefers our glyph, then the stock drawable.
- Settings page (Quick settings): Tile style picker (preview chips), Show tile titles, Big Wi-Fi and data tiles.
- Edit mode keeps all pages in one scrolling list (no page dots in the editor).
- No smali change. Build tag `v75q`. Not compiled here (no Android SDK in the sandbox): CI does the real build. After install: restart SystemUI (the page shows the card).

Commit: `feat(qs): tile styles (Vivo, Thunder, Round, Square, iOS, Squircle, Outline, Flat), style-following editor, big Wi-Fi/data tiles, show-title switch, own Wi-Fi tile icon (v75q)`

### v75r (app only, versionCode 92)
Tile resize is 1x1 .. 2x2 now (was 4x4): the split shade has its own notifications page, so bigger tiles are not needed. Saved layouts with bigger sizes are clamped to 2x2 on load. Build tag `v75r`.

Commit: `fix(qs): limit tile resize to 2x2 (v75r)`

## v75s: split quick settings + media widget
The split quick settings side has its own layout (`thunder_qs_layout_split`), a resizable media widget (`thunder_media`: 2x2 default, 2x1, 4x1, 4x2), brightness and volume.

## v75t
Split side = own OriginOS style control centre (`thunder_qs_layout_cc`): connectivity box, media, pills, tall sliders, round tiles, full page.

## v75u
Split control centre follows the tile style, new animated capsule sliders, `thunder_qs_glass` switch (AGSL glass light / plain frosted).

## v75v
Same tile size in edit mode, tall/big cards, resize up to 4 wide, horizontal sliders, frosted media, long press slider = jelly panel, fewer reads and allocations per frame.

## v75w
Light / dark follows the system theme; one card per slider growing out of it; tile press / pop / entrance motion; tile style on every size.

## v75x
Bigger slider cards with drawn icons, user colours for enabled tiles / icons, lighter light theme, `thunder_qs_panel_glass`.

## v75y
Per tile colour in the panel editor, readable light theme, second glass type (HyperOS style).

## v75z (app only, versionCode 100)
Shade is always the night look. No clipping on tile bounce, spring press / pop, smoother slider card open and close, card fits short screens. Not compiled locally.

## v76 (app only, versionCode 101)
Glass type 1 is now curved lens glass (AGSL, single pass, flat centre exits early). Not compiled locally.

## v79 (app only, versionCode 105, based on v76)
Curved glass only, no light theme tint. Edit mode: gliding tiles, fling and rubber band scroll, frame driven edge scroll, stable reorder and resize. Not compiled locally.

## v80 (app only, versionCode 106, based on v79)
Standard Thunder glass restored (default) with a "Curved glass" switch in Quick settings. Curved glass is now clean: the rainbow colour fringe on the corners is gone, white light only. Edit mode motion from v79 kept. Not compiled locally.

## v81 (app only, versionCode 107, based on v80)
Volume card: 4 sliders (media, call, notification, alarm) and a much shorter card. Brightness card shorter too. Slider track is frosted glass, not black. Brightness sun shows an "A" when auto brightness is on (shade slider and tall slider). Not compiled locally.

## v82 (app only, versionCode 108, based on v81)
Volume / brightness cards: chunkier pills, wider and shorter cards, filled OEM-style icons (speaker, call, bell, alarm). Sliders follow the hardware volume buttons and brightness changes live (broadcast + content observers). Auto brightness toggle writes with a per-user fallback and every slider redraws at once; the sun shows an "A" in auto. Not compiled locally.

## v83 (app only, versionCode 109, based on v82)
Volume card: all four pills now the same width (the media pill had an extra inner margin) and a bit thicker. Brightness pill slimmer (same width as a volume pill), card narrower. Not compiled locally.

## v84 (app only, versionCode 110, based on v83)
Slightly thinner slider pills. Tap on the sun of the brightness slider (card and shade) switches auto brightness on / off; a drag still moves the slider. Card tint is the media player glass tint instead of a dark slab. Not compiled locally.

## v85 (app only, versionCode 111, based on v84)
Tile styles: kept iOS, Vivo, Circle, Squircle (shown first in that order). Thunder, Square, Outline and Flat are gone; their saved ids now map to four new looks: Neon (glowing outline, id 1), Leaf (two big and two small corners, id 3), Gem (cut-corner octagon with a lit gradient, id 6), Candy (glossy bubble, id 7). Every style is now a plate with the name under it. Not compiled locally.

### v86 (app only, versionCode 112)
- Connectivity box: Bluetooth removed. Wide Wi-Fi plate on top (icon + name), mobile data and airplane below with a thin hairline between them (`connSpecs`, `connAt`, `drawCc` in ThunderSkin.kt).
- Lit Vivo plates and icon circles are frosted glass white (`QsStyles.GLASS_ON`, 72 % white) instead of solid white.
- `QsStyles.accent` is one palette per tile for every style: torch amber, Wi-Fi / Bluetooth / cast blue, data / hotspot / saver green, airplane orange, rotate / NFC / blur cyan, DND violet, dark theme indigo, record red, wallet coral, sound pink.

## v91: live tile icons

On / off motion for quick tile icons (`hook/IconMotion.kt`). Restart SystemUI after installing.

## v92

Fixed Candy / Gem plate shine depending on the previous draw. Icons for Night light, Inversion, Data Saver, QR, Work, One-handed, Extra dim, Quad DAC, Switch data card, Blur.

## v93

Candy / Gem / Leaf plates on the icons of wide and big tiles (single shade header included).


## v131

Expanded media player (long press on the media tile): tall card, album art on top fading into the same glass as the quick settings cards, title marquee, like / shuffle (the player's own buttons), volume, Media output. Restart SystemUI after installing. Not compiled locally.

## v132

Expanded player: progress, play button and volume colour from the album art; headlight beam (AGSL) behind the progress head; QS sheet tint under the card. Not compiled locally.

## v133

Media tile redesigned (cover colour wash, progress with beam, app icon, empty state), stronger beam, cover colour ignores skin tones, player app opens reliably (tile and card). Not compiled locally.

## v134

Softer beam with a small head glow; media tile has its own layout for 1x1, 2x1, 2x2, 4x1, 4x2; empty state on tile and expanded card. Not compiled locally.

## v135

More visible beam, two pass cover colour, hashtags removed from titles, 10 s back / forward when the player has no like / shuffle, stronger frost under the expanded card. Not compiled locally.

## v136

Expanded player: lighter card tint again (as v133), spring open / damped close with content scaling along, spring press on the buttons. Not compiled locally.

## v137

Progress glides every frame (card) / ~30 fps (tile), no steps back on late player reports, holds the new spot after a seek. Not compiled locally.

## v138

Landscape shade: eight column grid with smaller cells, centred; sheet covers the cutout strip. Not compiled locally.

## v139

Control centre scrolls as one page (header moves with the tiles), soft fade at the edges instead of a hard cut. Not compiled locally.

## v140

Single shade in two stages: opens with one row of five tiles (eight in landscape) above the notifications, a second swipe down grows it into the three paged rows, a swipe up on the tiles folds it. Not compiled locally.

## v141 (app only, versionCode 146)

The notification card shows the real stock notification list (`hook/ShadeNotifs.kt`): swipe, expand and reply stay stock, "Clear all" in the card header. `thunder_skin_notif` = 0 turns it off. No smali change. Restart SystemUI after installing. Not compiled locally.

## v142 (app only, versionCode 147)

ColorOS style notifications: no outer card while there are notifications, one glass plate per row (the stock row background is hidden, not replaced), header with round History and Clear all buttons, stock footer hidden. No smali change. Not compiled locally.

## v143 (app only, versionCode 148)

Card plates take the stock background's real height (the fields, `getActualHeight` does not exist in this ROM, so v142 used the expanded height). Gap between cards, collapsed groups drawn as a stack, white section titles, darker sheet so it stays readable over white apps. No smali change. Not compiled locally.

## v144 (app only, versionCode 149)

Open group: separate glass cards (`thunder_notif_split`, default 1) or one card with hairlines; stock child and header colours hidden. Frosted / glass switch (`thunder_notif_frost`, default 0). Clearer stack. Full page notifications (`thunder_notif_page`, default 1). Switches on the Quick settings page. No smali change. Not compiled with the Android SDK locally.

## v152 (app only, versionCode 152)
Notification rows no longer clipped at the sides, shelf uses the glass card, no stack cards on the lock screen, empty state is text only, bottom edge fade, rows rise on open, content fades on expand. Row shadow / blur fill turned off (square corners, not confirmed on device; `adb logcat -s ThunderNotif`). Not compiled locally.

## v158 (app only, versionCode 158)
Notification list: a spring brings it back under the header after a pull down (it could stay low before), rubber band while the finger is down, fling 0.6 of stock (was 0.35).
Quick settings grid (split side): new fling with spring bounce at both ends, progressive rubber band.
Single shade: stage runs on a velocity spring; pulling down on the rows at the top of the list opens quick settings with the finger, a swipe up folds them, the next swipe up gives the list the page.
Restart SystemUI after installing. Not compiled or tested on a device.

## v159 (app only, versionCode 159)
The shade itself keeps its dark glass look in both themes. Notification cards follow the system theme: soft grey-white with dark text on light, unchanged glass on dark.
Cards are clear glass by default ("Frosted notification cards" = dense, off by default). Restart SystemUI after installing. Not compiled or tested on a device.

## v160 (app only, versionCode 160)
"Frosted notification cards" was a 90 % solid colour. It is now blurred glass with a light milky tint. Restart SystemUI after installing. Not compiled or tested on a device.

## v161 (app only, versionCode 161)
Notification list (single and split): soft fade at both edges that grows with the hidden amount; cards shrink and dim as they leave an edge, react to the swipe, and rise one after another on open. New empty page (bell, two lines, history button). Restart SystemUI after installing. Not compiled or tested on a device.

## v162 (app only, versionCode 162)
Spring rewritten: a pull down at the top of the list is taken away from stock (stock gets CANCEL), the rows follow with a rubber band and spring back only after release; nothing is corrected during a scroll. Edge fade now follows where the cards really are. Action pills no longer cut at the card bottom. Restart SystemUI after installing. Not compiled or tested on a device.

## v184: volume panel (`hook/VolumePanel.kt`)
The tile tap effect (`hook/SliderFx.kt`, `thunder_qs_tap`) plays on the levels; an expand button slides out the other three volume sliders.

## v185: volume panel card

- Expanded panel is one glass card: title, four named sliders, ringer and close buttons.
- Tile tap effects removed from the sliders (`SliderFx.kt` deleted); `thunder_qs_tap` now affects tiles only.

## v187: slider hold, volume panel look
- Shade sliders open their card after a 260 ms hold (was the system long press + 150 ms); 6 dp of finger jitter allowed.
- Volume panel follows the dark / light theme (light: the level takes the stream colour), sits higher, and its
  ringer and expand buttons are blurred glass like the pill.

## v186: slider wave and drag

- Volume panel a bit smaller.
- `hook/SliderWave.kt`: the liquid wave on the shade brightness and volume sliders.
- A touch that starts on a slider stays with it; long press needs a still finger.

## Charging animation (v196, `ChargeActivity`, `hook/ChargeArt.kt`)
`thunder_charge_anim` 0 / 1 (default 1). `thunder_charge_style`: 0 Particles (default), 1 Liquid, 2 Neon ring, 3 Bolt, 4 Bubbles, 5 Warp, 6 Aurora, 7 Cells. Ids are append-only.
`ChargeArt` draws for both the SystemUI overlay (`ChargeAnim`) and the page preview. Restart SystemUI once after updating.

## v207 (app only, versionCode 207)
Glass PIN screen: placeholder rings removed before every frame (dots only for typed digits), glass Emergency pill,
portrait layout with the input box above the keypad and the title above the box. Not compiled locally, not tested on a device.

## v208 (app only, versionCode 208)
Glass PIN screen follows the system theme: smoked glass with white content (dark), frosted white with dark content (light). Not compiled locally, not tested on a device.

## v209 (app only, versionCode 209)
Glass PIN screen: thinner frost in light theme; stock dots and title hidden, own dots (typed digits only) and own title above the box.
Not compiled locally, not tested on a device.

## v210 (versionCode 210)
Glass password screen. Needs one SystemUI smali line: `KeyguardInputView.onFinishInflate` calls `ThunderHooks->pin`.
Not compiled locally, not tested on a device.

## v211 (app only, versionCode 211)
Password screen: dots and letters centred in the glass box. Not compiled locally, not tested on a device.

## v212 (app only, versionCode 212)
Glass pattern screen (no new smali: uses the KeyguardInputView hook). Entrance, key press, typed dot and wrong-entry
animations on PIN, password and pattern (`hook/PinMotion.kt`). Not compiled locally, not tested on a device.

## Thunderland (v213, `hook/Thunderland.kt`, `hook/LandWindow.kt`, `hook/LandNaag.kt`)
Live activities around the waterdrop notch: music, call, timer, navigation, charging. Started from SysUiBridge `init`, no smali change.
Switches on the System UI page: `thunder_land` (default 0), `thunder_land_style` (1 = Thunder Naag), `thunder_land_naag_out` (1 = the Naag roams).
Calls, timers and navigation come from their notifications (a system listener registered by SystemUI); the card buttons are the notification's own actions.
Hidden on the lock screen, with the screen off, in landscape and while the shade is open. Any error turns it off until SystemUI restarts (log tag `Thunderland`).
