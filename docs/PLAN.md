# LED Controller — Plan & Design

One Android app that controls every Bluetooth LED light in the house, replacing
**LED LAMP** and **Lotus Lamp X**.

Status: draft v0.1 (2026-12-06). Protocol facts are in [protocols.md](protocols.md).

---

## 1. Is it possible?

Yes. Both lights use cheap Chinese BLE controller modules with simple,
unauthenticated, mostly write-only protocols. People have already reverse-engineered
these modules for Home Assistant and other tools:

| Official app | Likely module family | BLE service / write char | Frame format | Confidence |
|---|---|---|---|---|
| Lotus Lamp X | **ELK-BLEDOM** (names `ELK-BLE…`, `MELK…`, `ELK-LAMPL…`) | `FFF0` / `FFF3` | 9 bytes, `7E … EF` | **Confirmed:** our light is `MELK-OA0000C` with `FFF0`/`FFF3`/`FFF4`. Power on/off tested; the full command set is read from the decompiled Lotus app |
| LED LAMP (Shenzhen Zhongji, `com.ledlamp`) | **LEDDMX** (names `LEDDMX-0x-…`), probably addressable pixel strips | `FFE0` / `FFE1` (+ `FFE2`) | 9 bytes, `7B … BF` | **Name and services confirmed:** our light is `LEDDMX-010166`. Full command set read from the decompiled LED LAMP app; not yet tested on the light |

"Similar modules" may be literally true. Some LED LAMP devices are ELK-BLEDOM
variants too. **Step 0 settles this in one evening** (see milestone M0).

### Constraints to accept up front

1. **Bluetooth range.** The phone has to be within about 10 m of a light to control
   it. Schedules avoid this limit only when the light stores them itself (§5).
2. **Effects depend on the hardware.** "Curtain", "race" and "running" effects
   need an *addressable* strip, where each LED can show its own color. A plain RGB
   strip (most ELK-BLEDOM devices) shows one color at a time. It can still do
   fades, flashes, jumps and app-driven gradients over time, but not a gradient
   along the strip. We find out which kind each light is during M0.
   **Update 2026-12-06: both our lights are addressable.** The Lotus app classifies
   `MELK-OA` as a "symphony" device, and almost all LEDDMX-01 effects move along
   the strip. Both have curtain, race, running, flow, strobe and gradual effects
   built in.
3. **Built-in effects are a fixed list per device.** We pick from what the firmware
   offers. Effects of our own design are possible on plain RGB lights (the phone
   streams colors) and only possible on addressable lights if their protocol has a
   "DIY" or per-pixel command.

---

## 2. Scope

### v1 (your list)
1. **Schedules:** turn on and off at a time, every day or on chosen weekdays.
2. **Color and effects:** color picker, presets, the device's built-in effects
   (curtain, race, gradient… defined as we go).
3. **Speed and brightness.**
4. **Android only.**

### Also in v1 (needed to make the above work well)
- Add a light by scanning and name it.
- **Groups**, including a built-in "All lights" group, so one tap controls everything.
- A **debug console** (send raw hex to a light). It speeds up protocol work a lot.

### Later
- Scenes (saved color + effect + brightness, usable by schedules).
- Custom effects streamed from the phone.
- Home-screen widget and Quick Settings tile.
- Optional always-on hub (ESP32 or Raspberry Pi) so schedules and remote control
  work without the phone nearby.

### Not planned
- iOS, cloud accounts, voice assistants.

---

## 3. Tech choices

| Area | Choice | Why |
|---|---|---|
| Language / UI | Kotlin + Jetpack Compose + Material 3 | Native Android, best BLE access, modern UI |
| BLE | Our own small coroutine wrapper over Android's `BluetoothGatt` (`app/.../ble/LightConnection.kt`) | Both lights only need write-without-response plus one notify, so a library adds little. It gives full control over pacing, the handshake order and reconnects |
| Persistence | SharedPreferences + JSON for now (`data/LightStore.kt`). Room when groups, schedules and scenes arrive | Two lights and their last state don't need a database yet |
| DI | None yet: one `LightsController` owned by the `Application`. Hilt only if the app grows enough to need it | Less setup while the app is small |
| Background work | AlarmManager exact alarms + short foreground service | Only for schedules a light can't store itself |
| Min SDK | 31 (Android 12) | Modern BLE permissions (`BLUETOOTH_SCAN` with `neverForLocation`, `BLUETOOTH_CONNECT`), so no location permission. Lower it if your phone is older |
| Distribution | Sideload (debug/release APK) | No Play Store review, so `USE_EXACT_ALARM` is fine |

---

## 4. Architecture

```
┌──────────────────────────── UI (Compose) ────────────────────────────┐
│  Home   ·   Light / Group control   ·   Schedules   ·   Add light    │
│                       ·   Debug console                              │
└───────────────────────────────┬──────────────────────────────────────┘
                                │ ViewModels (StateFlow)
┌───────────────────────────────▼──────────────────────────────────────┐
│ Domain                                                               │
│   LightController  — "set group X to red @ 60%"  → fan-out per light │
│   ScheduleCompiler — Schedule → on-device timers | phone alarms      │
│   EffectCatalog    — app-level effects ↔ per-driver effect IDs       │
└──────────┬───────────────────────────────┬───────────────────────────┘
           │                               │
┌──────────▼──────────┐        ┌───────────▼───────────────────────────┐
│ Data (prefs → Room) │        │ Protocol drivers (pure Kotlin)        │
│ Light, Group,       │        │  LightDriver interface                │
│ Schedule, Scene     │        │   ├─ MelkSymphonyDriver (Lotus)       │
└─────────────────────┘        │   └─ LedDmxDriver  (LED LAMP)         │
                               │  bytes in / bytes out, unit-tested    │
                               └───────────┬───────────────────────────┘
                                           │ ByteArray commands
┌──────────────────────────────────────────▼───────────────────────────┐
│ BLE layer                                                            │
│   Scanner — finds devices, matches name/service → driver             │
│   DeviceConnection (one per light):                                  │
│     auto-reconnect with backoff · serial write queue · pacing        │
│     · coalescing (sliders send only the latest value)                │
└──────────────────────────────────────────────────────────────────────┘
```

### 4.1 The driver interface

Each protocol family is one class. It turns intents into bytes and knows nothing
about Bluetooth connections. That keeps it testable against captured bytes.

```kotlin
interface LightDriver {
    val id: String                       // "elk-bledom", "ledlamp-dmx"
    val capabilities: Capabilities       // addressable?, effects, timer slots, ranges
    val serviceUuid: UUID
    val writeCharUuid: UUID
    val notifyCharUuid: UUID?

    fun power(on: Boolean): ByteArray
    fun color(rgb: Rgb): ByteArray        // driver handles RGB/GRB/BRG order
    fun brightness(percent: Int): ByteArray
    fun effect(effect: DeviceEffect): ByteArray
    fun speed(percent: Int): ByteArray
    fun syncClock(now: LocalDateTime): ByteArray?          // null = not supported
    fun timer(slot: TimerSlot, at: LocalTime, days: Set<DayOfWeek>, enabled: Boolean): ByteArray?
    fun parseNotification(bytes: ByteArray): LightState?   // when the device reports state
}

data class Capabilities(
    val addressable: Boolean,
    val effects: List<DeviceEffect>,      // id + display name + preview hint
    val onDeviceTimers: TimerSupport?,    // e.g. 1 ON slot + 1 OFF slot, weekday mask
    val minWriteGapMs: Long,              // e.g. 100 ms for ELK-BLEDOB
)
```

Driver selection happens at scan time, by advertised name prefix and service UUID.
The user can override it on the light's settings screen.

### 4.2 Reliability (the main complaint about LED LAMP)

- **One long-lived connection per light** while the app is open. Reconnect
  automatically with exponential backoff, and retry the common Android `GATT 133`
  error with a cache refresh.
- **Serial write queue per light**, with the minimum gap the device needs. Cheap
  modules silently drop writes that arrive too fast.
- **Coalescing.** Dragging a slider or the color wheel produces about 60 events a
  second. We send only the most recent value, at most every 50–80 ms.
- **Optimistic UI** with a small "not confirmed" marker. Where a light reports
  state over notify, we reconcile with it.
- **Groups fan out in parallel** across connections. Android handles about 7
  simultaneous BLE connections, which is plenty for a house.
- **Re-sync on connect:** clock, then on-device timers, so a light that lost power
  gets its schedule back.

### 4.3 Data model

```kotlin
Light(id, name, mac, driverId, variant, groupIds, colorOrder, lastKnownState)
Group(id, name, lightIds)                 // "All lights" is virtual
Scene(id, name, power, color?, effectId?, brightness, speed)          // later
Schedule(
  id, name, enabled,
  targets: List<Target>,                  // lights and/or groups
  action: On | Off | ApplyScene(sceneId),
  time: LocalTime,
  days: Set<DayOfWeek>,                   // all 7 = "Every day"
)
```

---

## 5. Schedules: how they run

One schedule model in the UI, and two ways to run it. The `ScheduleCompiler`
chooses per light:

| | **A. Stored on the light** (preferred) | **B. Phone alarm** (fallback) |
|---|---|---|
| How | Write timer slots + sync the clock over BLE | `AlarmManager.setExactAndAllowWhileIdle` → short foreground service connects and sends |
| Phone needed at trigger time? | No | Yes, within BLE range and powered on |
| Can set color/effect? | Usually on/off only | Yes, any scene |
| Limits | Few slots (often 1 on + 1 off); clock lost on power cut until the app reconnects | OEM battery killers (need battery-optimization exemption); Doze |
| Status | Both lights support it (from the app code, not yet tested). Lotus `MELK-OA`: 1 ON + 1 OFF slot with a weekday mask. LEDDMX-01: up to 16 slots, each with its own days, and each can turn on, turn off or start an effect | Always available |

The schedule list shows a badge on each schedule: **"on lamp"** or
**"needs phone nearby"**. That makes it clear why a schedule might not fire.

Example: "On at 07:00 Mon–Fri, Off at 23:30 every day" for an ELK light becomes
one ON timer (weekday mask Mon–Fri) and one OFF timer (all days). If you ask for
more schedules than the light has slots, the extra ones become phone alarms.

---

## 6. Screens

1. **Home.** An "All lights" master card (power + brightness), then one card per
   group and light: power toggle, current color swatch, brightness, connection dot.
2. **Light / Group control.**
   - *Color* tab: HSV wheel, brightness slider, preset swatches, recent colors.
   - *Effects* tab: grid of effects with animated previews, speed slider,
     brightness slider. Only effects the selected lights support are shown. For a
     mixed group, effects that only some lights support are marked.
3. **Schedules.** List of schedules (time, M T W T F S S chips, action, targets,
   badge, toggle). The editor has a time picker, day chips with "Every day /
   Weekdays / Weekends" shortcuts, action, and targets.
4. **Add light.** Scan, list found devices with their detected type, flash the
   light to identify it, name it, put it in a group.
5. **Debug console** (hidden under settings). Pick a light, type hex, send, see
   notifications. This is how new effects and protocols get decoded.

Visual direction: dark theme by default (it gets used in dim rooms), large touch
targets, and the light's current color used as the accent on its card.

---

## 7. Milestones

| # | Milestone | Done when |
|---|---|---|
| **M0** | **Recon:** identify both modules and capture their protocols | Device names, UUIDs and a command table for on/off, color, brightness, effects, speed and timers are in `protocols.md`. Commands confirmed by sending raw bytes from nRF Connect |
| M1 | App skeleton + BLE core + ELK driver + debug console | Turn the Lotus light on/off and set a color from our app |
| M2 | Control UI: color, brightness, effects, speed. Second driver | Both lights fully controllable from the Light screen |
| M3 | Groups + "All lights" | One tap turns everything off |
| M4 | Schedules: on-device timers + phone-alarm fallback | A weekday 07:00 ON fires with the phone switched off (on-lamp case) |
| M5 | Polish: scenes, widget / Quick Settings tile, custom effects | — |

### M0 recipe (about one evening, needs the phone and the lights)
1. Install **nRF Connect** (Nordic) and scan. For each light, write down the
   advertised name, MAC, and the services and characteristics (look for
   `FFF0/FFF3`, `FFE0/FFE1`).
2. Developer options → **Enable Bluetooth HCI snoop log**, then switch Bluetooth
   off and on.
3. In each official app, do a scripted sequence, slowly, and write down the time
   of each step: on, off, red, green, blue, white, brightness 10%/50%/100%, three
   or four effects (include curtain and race), speed min and max, and a schedule
   "ON 07:00 Mon only" then "ON 07:00 every day".
4. `adb bugreport bug.zip`, then pull `FS/data/misc/bluetooth/logs/btsnoop_hci.log`
   from the zip.
5. Put the log in `captures/` in this repo. Claude can decode it with
   `tshark`/Python into a command table (ATT write opcodes `0x12` and `0x52`).
6. Check the decoded commands by sending them from nRF Connect.

---

## 8. Testing

- **Driver unit tests:** golden bytes taken from the captures ("brightness 50% →
  `7E 00 01 32 …`"). This is the most valuable test layer.
- **Fake transport** for ViewModel and queue tests: coalescing, pacing, reconnect.
- **Schedule compiler tests:** slot allocation, weekday masks, fallback to phone
  alarms.
- **Manual checklist on real lights** for each milestone.

---

## 9. Open questions

1. Advertised names of both lights (from M0). This decides the drivers.
2. Are the strips addressable? Quick check: does any built-in effect show
   *different colors on different LEDs at the same moment*?
3. Your phone's brand and Android version (min SDK, and how aggressively it kills
   background work).
4. Is the phone usually at home at schedule times? This decides how much the
   phone-alarm fallback matters.
5. Which effects matter most to you? We'll build that catalog as we go.
