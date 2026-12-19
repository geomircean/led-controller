# Protocol notes

Sources: community reverse-engineering, plus the two official apps, copied from
our phone and decompiled with jadx on 2026-12-06 (Lotus Lamp X 5.22.07 and
LED LAMP 4.3.7). An item is **verified** only after we've sent it to our own
lights. Bytes are hex.

---

## ELK-BLEDOM family (Lotus Lamp X, duoCo Strip, Lotus Lantern)

- **Advertised names:** `ELK-BLE…`, `ELK-BLEDOB`, `ELK-BLEDDM`, `ELK-BTC`,
  `ELK-BULB`, `ELK-LAMPL`, `MELK…`, `LEDBLE…`, `XSL-`, `LED LIGHT STRIP`
- **Service:** `0000fff0-0000-1000-8000-00805f9b34fb`
- **Write:** `0000fff3-…` (some variants: `0000ffe1-…`)
- **Notify:** `0000fff4-…` or `0000ffe2-…` (absent on MELK / LEDBLE)
- **Frame:** 9 bytes, `7E <var> <cmd> … EF`
- **Our Lotus light (`MELK-OA0000C`):** service `FFF0`, write `FFF3` (write
  without response), notify `FFF4`. **Verified** in nRF Connect on 2026-12-06.
  Power on/off worked when sent by hand from nRF Connect, **with no handshake**.
  With notifications on, `FFF4` showed no reply to those commands.

### MELK-OA protocol (read from the Lotus Lamp X 5.22.07 app code)

The main file is `com/szelk/ledlamppro/ble/device/connect/BlePackagingDevice.java`
(BPD below). I checked the key lines myself.

**How the app treats our light.** A `MELK-O…` name without W/WCT in it is a
**"symphony" device, meaning an addressable strip**. Its features: built-in
effects, microphone mode, and one ON plus one OFF timer. It has no white /
color-temperature mode, no password, no encryption, and no "other effects" tab.

**Framing.**
- `7E LL CC p3 p4 p5 p6 p7 EF`, written to `FFF3`, write without response.
- Unused parameters default to `FF`, and `p7` defaults to `00`.
- `LL` is a length field: `04` for brightness, `06` for clock, `07` for
  everything else. The light accepted our hand-made `00` here, so the firmware
  probably ignores it.
- Values are plain binary, not BCD.
- The app spaces writes 100 ms apart for brightness, speed, effect and color,
  and keeps only the latest pending value (coalescing).

**Connect.** No handshake. About 40 ms after connecting, the app sends a clock
sync. It never enables `FFF4` notify for this device. When it does read state,
it writes a query and then reads `FFF3`.

| Action | Bytes (as the app sends them) | Notes |
|---|---|---|
| Power on | `7E 07 04 FF 00 01 02 01 EF` | BPD:4296. Our `7E 00 04 F0 00 01 FF 00 EF` is **verified** too |
| Power off | `7E 07 04 00 00 00 02 01 EF` | BPD:4296. Our `7E 00 04 00 00 00 FF 00 EF` is **verified** too |
| Color | `7E 07 05 03 RR GG BB 10 EF` | BPD:3044. `03` = RGB palette; each 0–255. **Verified** from our app on MELK-OA0000C, 2026-12-06 |
| Brightness | `7E 04 01 BB 00 FF 02 01 EF` | BPD:4208. BB = 0–100. Byte p4 is `01` on the color screen. **Verified** from our app on MELK-OA0000C, 2026-12-06 |
| Speed | `7E 07 02 SS FF FF FF 00 EF` | BPD:3343. SS = 0–100. **Verified** from our app on MELK-OA0000C, 2026-12-06. Still unconfirmed whether 0 is fast or slow |
| Effect | `7E 07 03 MM 06 FF FF 00 EF` | BPD:3280. MM = `00`–`D4`. `06` = symphony. **Verified** from our app on MELK-OA0000C, 2026-12-06 |
| Mic on / off | `7E 07 07 01/00 FF FF FF 00 EF` | BPD:2705 |
| Mic sensitivity | `7E 07 06 SS FF FF FF 00 EF` | BPD:4150 |
| Mic rhythm style | `7E 07 03 MM 04 FF FF 00 EF` | BPD:4057. MM = `80`–`87` |
| Clock sync | `7E 06 83 HH MM SS DW 00 EF` | BPD:4534. **DW: Sun=0 … Sat=6** |
| Timer | `7E 07 82 HH MM 00 TT WK EF` | BPD:4484. TT `00` = ON slot, `01` = OFF slot. **Verified** 2026-12-06: an every-day ON timer written by our app fired on MELK-OA0000C with the phone's Bluetooth off. Single-day masks not yet tested |
| Pause / run effect | `7E 07 80 01/00 FF FF FF 00 EF` | `01` pauses, `00` runs on. **Verified** from our app on MELK-OA10 and MELK-OA0000C, 2026-12-19. The app's command list has `STOP_PLAY` = `0x80` but nothing sends it, so we guessed the rest from the mic on/off frame. |
| Read timers | `7E 07 82 FF FF FF 00/01 00 EF`, then read `FFF3` | BPD:1627. Reply: [3] hour, [4] minute, [6] slot, [7] mask |
| Wire (color) order | `7E 07 81 a b c FF 00 EF` | BPD `lineOrder`, command SEQ. Each of a b c is R=1, G=2, B=3 (`ExtKt.lineSequence`), so RBG = `01 03 02`. The light stores it and each frame sets it outright. **Verified** on MELK-OA10, 2026-12-17: the colors changed as predicted. See below |

**Timers.** One ON slot and one OFF slot, stored on the light. The app writes
both, 600 ms apart.
- `WK`: bit 0 = **Monday** … bit 6 = Sunday, and bit 7 = enabled.
  So every day, enabled = `FF`, and Mon–Fri enabled = `9F`.
- No day bits set = one-shot. To disable, resend with bit 7 cleared.
- Watch out: the clock sync counts Sunday as 0 (`Calendar.DAY_OF_WEEK - 1`),
  but the timer mask starts at Monday (the timer screen's day list,
  `timing_week_array`, runs Monday … Sunday). Both are confirmed in the code;
  a timer firing on the right day on the real light is the final check.
- Our app writes the clock sync, then the ON slot, then the OFF slot, 600 ms
  apart. An unused slot is written as `7E 07 82 00 00 00 TT 00 EF` (disabled).

**Built-in effects** (`sy_mode_cmd_*` / `sy_mode_name_*` in `arrays.xml`).
In paired ranges the first ID is forward and the next is "back" (or close, then open).

| IDs | Effects |
|---|---|
| `00` / `01` / `02` | Auto play / Magic forward / Magic back |
| `03`–`08` | Transition: 7-color, R-G-B, Y-C-P |
| `09`–`16` | 6-color to R, G, B, C, Y, P, W |
| `17`–`26` | Tail: 7-color, R, G, B, Y, C, P, W |
| `27`–`38` | Water: 7-color and 8 color sets |
| `39`–`4C` | Curtain close / open: 7-color, R-G-B, Y-C-P, R, G, B, Y, C, P, W |
| `4D`–`52` | Race: 7-color, R-G-B, Y-C-P |
| `53`–`58` | Wave: 7-color, R-G-B, Y-C-P |
| `59`–`8E` | Running (single colors, sets, "dot in color", "7-color in color") |
| `8F`–`A6` | Flow: W-R-W, W-G-W, … R-W-R, G-W-G, … |
| `A7`–`B4` | Running ("dot in color", more pairs) |
| `B5`–`C0` | Flush, and flush close/open |
| `C1`–`C3` | Jump: 7-color, R-G-B, Y-C-P |
| `C4`–`C6` | Strobe: 7-color, R-G-B, Y-C-P |
| `C7`–`CC` | Gradual: 7-color, R-Y, R-P, G-C, G-Y, B-P |
| `CD`–`D3` | Marquee: R, G, B, Y, C, P, W |
| `D4` | 7-color energy |

Name fixes in our app (`MelkNames.fixes` in `EffectCatalog.kt`): `B2` is listed
as "Yellow-Dot in Purple Run Back" and `B4` as "White-Dot in Yellow Run Back",
which leaves `B1` and `B3` without a back variant. We treat them as "White-Dot in
Yellow Run Back" and "Yellow-Dot in White Run Back". `A9`/`AA` and `AD`/`AE`
repeat `73`/`74` and `79`/`7A` by name. The picker shows them as "… #2" until
someone checks whether they look different. None of this is verified on the light.

**Wire order on MELK-OA10 (2026-12-17), verified.** This light came set to a
wrong order: sent red showed red, but sent green showed blue. Our app's test
sends red, green, blue after each order. This is what each order showed:

| Order sent | Light showed for red, green, blue |
|---|---|
| RGB `01 02 03` | blue, green, red |
| RBG `01 03 02` | blue, red, green |
| GRB `02 01 03` | green, blue, red |
| GBR `02 03 01` | red, blue, green (how it came) |
| BRG `03 01 02` | green, red, blue |
| BGR `03 02 01` | **red, green, blue**, correct |

All six fit one simple model. The strip's wires carry blue, green, red, and
the k-th byte names the color that wire k gets. Each frame sets the order
outright; it doesn't build on the previous one. When the order changes, the
light re-colors what it's already showing straight away, so our test goes dark
first. Otherwise that re-colored old color looks like an extra test color.

### Scene DIY (custom colors). Not offered for MELK-OA, untested on ours

The app picks features from the advertised name (`LPHelper`), not from the
light itself. Scene DIY is only offered to `MELK-OD`, `-OE`, `-OF`, `-OG`,
`-OH` and a few others (`LPHelper.isSupportedScenesDIY`). Our `MELK-OA` is not
on the list, so the app never shows it the DIY screen. Whether the OA firmware
understands the commands is unknown until we try.

Upload = one start frame, one color frame per 2 nodes, one end frame. The app
sends them 75 ms apart and waits for no reply (BPD:2486 `setSceneDIY`,
BPD `sendSceneDIYData`, `LPBleHelper.delayExecuteDIYTimer`).

| Frame | Bytes | Notes |
|---|---|---|
| Start | `7E 32 NL NH CH CL FF FF EF` | `NL NH` = nodes × 3, little-endian. `CH CL` = checksum, big-endian: sum of every byte of every frame (with `CH CL` = 0), & FFFF |
| Colors | `7E 33 R1 G1 B1 R2 G2 B2 II` | Two nodes per frame. `II` = frame number from `01`. Last byte is `II`, not `EF` |
| End | `7E 34 MM GG SS FF FF FF EF` | `MM` mode: 0 static, 1 breathe, 2 strobe, 3 flow forward, 4 flow reverse, 5 closing, 6 opening. `GG` gradient: 0 none, 1 dark-light-dark, 2 dark-light. `SS` speed |

Test frames, 2 nodes (red, blue), speed `32`:
- Static: `7E 32 06 00 0B 23 FF FF EF`, `7E 33 FF 00 00 00 00 FF 01`, `7E 34 00 00 32 FF FF FF EF`
- Flow forward: `7E 32 06 00 0B 26 FF FF EF`, `7E 33 FF 00 00 00 00 FF 01`, `7E 34 03 00 32 FF FF FF EF`

**Tested on MELK-OA0000C, 2026-12-06: no effect.** Both test sets above were
sent from our app's debug console, frames about 110 ms apart, with no write
errors. The light kept its previous effect. So the OA firmware ignores scene
DIY. Custom colors on this light can only come from the phone sending plain
colors over time.

Other DIY code in the app that doesn't fit our light: `setColorfulDIY`
(`7E 07 DE …`, 16 colors in one 57-byte frame) is for plain RGB strips
(`ColorfulDIYActivity`, device types 6–8). The curtain-lamp, TV-light and
Dxpoe DIY editors are for other product lines.

### Community notes (older, partly superseded by the app code above)

| Action | Bytes | Status |
|---|---|---|
| Color | `7E 00 05 03 RR GG BB 00 EF` | superseded: the app sends `10` in the last slot |
| Brightness | `7E 00 01 BB 00 00 00 00 EF` | superseded |
| Effect | `7E 00 03 EE 03 FF FF 00 EF` | `03` is for plain RGB types; symphony uses `06` |
| Query state | `7E 00 01 FA 00 00 00 00 EF` | not used by the app for this device |

**Variants:**
- `ELK-BLEDOB`: second byte `07`, needs about 100 ms between writes.
- `ELK-BLEDDM`: second byte `04`, about 300 ms between writes.
- `LEDBLE-`: second byte `FF`, write-only on `ffe1`.
- `XROCKER`: frame `7B … BF`.
- Classic `MELK`: send a handshake (`7E 07 83 …`, `7E 04 04 …`) after connecting.
  The Lotus app sends no handshake for our `MELK-OA` light, and power worked
  without one.
- Names containing `ELK-*`: the app encrypts power, effect and brightness
  (frame `AA … 55`, then encrypted). Not our light.

**Notify parsing:** frames are `7E … EF`. Power byte `23`/`F0`/`01` = on,
`24`/`00` = off.

Sources: [dave-code-ruiz/elkbledom](https://github.com/dave-code-ruiz/elkbledom)
(README, `elkbledom.py`, `models.json`),
[vhsw/elkbledom](https://github.com/vhsw/elkbledom),
[Rxflex/LotusLantern](https://pkg.go.dev/github.com/Rxflex/LotusLantern).

---

## LED LAMP app (`com.ledlamp`, Shenzhen Zhongji Technology)

**Our light (`LEDDMX-010166`).** Seen in nRF Connect on 2026-12-06:
- Service `FFE0`:
  - `FFE1`: NOTIFY, READ, WRITE NO RESPONSE (has CCCD `2902`). Probably the command channel.
  - `FFE2`: READ, WRITE, WRITE NO RESPONSE. Read returned 20 zero bytes. Purpose unknown.
- Device Information `180A`, PnP ID: vendor `0x3412` (USB-IF source), product 256, version 265.
- Also Generic Access and Generic Attribute.
- The name looks like model `LEDDMX-01` plus the last two MAC bytes (`01:66`).
- **Tried:** the ELK power-on `7E 00 04 F0 00 01 FF 00 EF` on `FFE1` with the light
  off (2026-12-06). **Nothing happened.** So it doesn't use the ELK commands as-is.

### LEDDMX-01 protocol (read from the LED LAMP 4.3.7 app code)

Source: the LED LAMP 4.3.7 APK, copied from our phone and decompiled with jadx on
2026-12-06. The main file is `com/home/net/NetConnectBle.java` (NCB below). All of
this is **read from code, not yet tested on the light** unless marked verified.

**How the app treats our light.**
- It scans with no filter except `name.startsWith("LED")`.
- Any `LEDDMX` name that doesn't match `-00-`, `-02-`, `-03-`, `-04-`, `-05-` or
  `-06-` is treated as **LEDDMX-01**. So the missing dash in `LEDDMX-010166` is
  not why the app can't find it. We still don't know why.

**Framing.**
- Every command is 9 bytes, `7B … BF`, written to `FFE1`.
- Write without response. No checksum, no encryption, no ACK. `FFE2` is never used.
- The app spaces writes about **100 ms** apart, and 300 ms between timer frames.

**Connect handshake.** 300 ms after connecting, the app sends:
`2A 02 A1 23 45 67 WH MM AF`
- `A1 23 45 67` is the default password.
- `WH = (weekday << 5) | hour` and `MM` = minute, local time. Weekday: Mon=1 … Sun=7.
- If the light notifies `2A 05 03`, the app replies `2A 05 FF FF FF FF FF FF AF`.
  `2A 05 01` / `2A 05 02` are password errors. No other notification is parsed,
  so the light never reports its on/off or color state.
- **Not required, at least for power:** power-on worked from nRF Connect without it
  (2026-12-06). Our app should still send it, since it also sets the light's
  clock, which the timers need.

| Action | Bytes | Notes |
|---|---|---|
| Power on | `7B FF 04 01 FF FF FF FF BF` | NCB:272. **Verified** on LEDDMX-010166, 2026-12-06, with no handshake sent |
| Power off | `7B FF 04 00 FF FF FF FF BF` | NCB:323. **Verified** on LEDDMX-010166, 2026-12-06 |
| "All on / all off" | `7B 04 04 01/00 FF FF FF FF BF` | NCB:211. Used for groups |
| Color | `7B FF 07 RR GG BB 00 FF BF` | NCB:752. Always R,G,B. Wiring order is set by chip settings |
| Brightness | `7B FF 01 LL BB 00 FF FF BF` | NCB:1144. BB = 1–100, LL = BB×32/100 |
| Speed | `7B FF 02 SS FF 00 FF FF BF` | NCB:984. SS = 0–100. Byte 6 is `01` for music mode |
| Effect | `7B FF 03 NN FF FF FF FF BF` | NCB:1465. NN = `01`–`D2`, or `FF` = auto-cycle. **Verified** with `39` (curtain) on LEDDMX-010166, 2026-12-06 |
| Pause / run effect | `7B FF 06 01/00 FF FF FF FF BF` | NCB:1515. `01` pauses, `00` runs. **Verified** on LEDDMX-03-BFA8, 2026-12-19, although LED LAMP shows its button only for -00, -01 and -04. Untested on -01 |
| Per-channel level | `7B FF 08 CH LL VV FF FF BF` | NCB:2081. CH 1=R, 2=G, 3=B. VV = 0–100 |
| Chip settings | `7B FF 05 04 PH PL SO FF BF` | NCB:1489. Pixel count `PH PL` big-endian, 1–1024 (app default 200). Color order `SO`: 01 RGB, 02 RBG, 03 GRB (default), 04 GBR, 05 BRG, 06 BGR, 07–0C the same with W |
| DIY segment color | `7B FF 07 RR GG BB 01 II BF` | NCB:807. II = segment `01`–`19` (25 segments) |
| DIY clear segment | `7B FF 07 00 00 00 02 II BF` | NCB:805 |
| DIY style | `7B FF 13 SS FF FF FF FF BF` | NCB:1910. SS 0–7, labels from the app's Chinese strings: 0 GD gradient (渐变), 1 FD trailing (拖尾), 2 FW flowing (流水), 3 FS chasing (追光), 4 AC stacking (堆积), 5 PU curtain (拉幕), 6 breathe, 7 HO marquee (跑马). All move; there's no static style |
| DIY direction | `7B FF 0D 00/01 FF FF FF FF BF` | NCB:889. 00 forward, 01 reverse |
| Timer slot | `8B PX MD WK TH TM CH CM BF` | NCB:449. See below |
| Timer commit + clock | `7B 04 10 DW NN FF HH MM BF` | NCB:476. DW = today (Mon=1 … Sun=7), NN = number of enabled slots, HH:MM = now |
| All timers off | `8B FF FF FF FF FF FF FF BF` | NCB:510 |
| White / color temperature | none | No LEDDMX-01 command exists |

**Timers.** Up to 16 slots, stored on the light. Send one `8B` frame per enabled
slot, then the commit frame.
- `PX = (today << 4) | slot index`.
- `MD`: `00` off, `FE` on, `FF` auto-cycle, `01`–`D2` = start that effect.
- `WK` weekday mask: Sun `01`, Mon `02`, Tue `04`, Wed `08`, Thu `10`, Fri `20`,
  Sat `40`. Every day = `7F`.
- `TH:TM` = the timer's time. `CH:CM` = the current time.
- LED LAMP sends the frames 300 ms apart, starting 300 ms after you tap save.
  Its slot index is the timer's position in its list, and `NN` counts the
  enabled ones. Our app numbers the enabled timers 0, 1, 2 … so the two agree.
- `MD` comes from the app's `dmx` table: index 0 = off (`00`), 1 = on (`FE`),
  2 = auto-cycle (`FF`), then effects `01`–`D2`.

**Built-in effects** (`dmx_model` in the app's `arrays.xml`). Odd IDs are the
forward/open variant, even IDs backward/close. `FF` = auto-cycle.

| IDs | Family |
|---|---|
| `01`–`08` | Forward/backward: Dreaming, 7 colors, R/G/B, Y/C/V |
| `09`–`16` | Forward/backward 6 colors: R, G, B, C, Y, V, W |
| `17`–`26` | Forward/backward trailing: 7 colors, R, G, B, Y, C, V, W |
| `27`–`38` | Forward/backward streaming (10 color sets) |
| `39`–`3E` | Open/close curtain: 7 colors, R/G/B, Y/C/V |
| `3F`–`44` | Forward/backward follow spot |
| `45`–`4A` | Forward/backward flutter |
| `4B`–`4D` | Hop (jump) |
| `4E`–`50` | Strobe |
| `51`–`56` | Gradual (fade) |
| `57`–`5D` / `5E`–`64` | Close / open curtain: R, G, B, Y, C, V, W |
| `65`–`6B` | Horse race: R, G, B, Y, C, V, W |
| `6C`–`92` | Forward/backward run (single colors, color sets, "X on Y") |
| `93`–`A0` | Run 7 colors on R, G, B, Y, C, V, W |
| `A1`–`B8` | Flow (color × white patterns) |
| `B9`–`C6` | Run "X on Y" (more pairs) |
| `C7`–`CC` | Swab |
| `CD`–`D2` | Open/close curtain swab |

Name fixes in our app (`LedDmxNames.fixes`): `4D` is listed as "Hop RD/GN/BU",
the same as `4C`. Every other three-set motion ends with YE/CN/VT, so we use that.
`52` "Gradual RD/E" is read as RD/YE (Lotus has R-Y in the same place). `80`–`82`
don't pair up (BU/YE/VT forward and backward, GN/BU/YE forward only). `83`/`84`
"RD/ON/WH" means red on white. `BB`/`BC` and `BF`/`C0` repeat `85`/`86` and
`8B`/`8C` by name, shown as "… #2". The same duplicates appear in the Lotus list.

**LEDDMX-03 (2026-12-17).** `LEDDMX-03-…` lights get their own driver,
`LedDmx03Driver` (id `leddmx-03`). It is the -01 driver with three changes:
- **Power** is `7B 04 04 01/00 FF FF FF FF BF`, the frame LED LAMP sends to
  every LEDDMX model. Our -01 frame `7B FF 04 01 …` made `LEDDMX-03-BFA8` blink
  red instead of turning on; off still worked. LED LAMP's frame turned it on
  (verified 2026-12-17). -01 keeps `7B FF 04 …`, which worked on `LEDDMX-010166`.
- **Effects** come from LED LAMP's `dmx03_model` list (`LedDmx03Effects.kt`,
  made by `tools/gen_effects.py`). It names IDs from `49` on differently from
  -01's list, e.g. `49` is "Forward Flutter BU/YE/CN" instead of "…YE/CN/VT".
  Sending effects is verified; the names aren't checked on the light.
- Nothing else changes. Color `7B FF 07 R G B 00 FF BF` (`setDmxRgb`), effect
  `7B FF 03 id FF…` (`setSPIModel`), speed, brightness and the `2A 02 …` connect
  handshake are byte for byte what LED LAMP sends -03.

LED LAMP has its own -03 screens: a "chip set" panel and a timer screen
(`DMX03TimerFragment`). The timer screen sends the same `8B PX MD WK HH MM CH CM
BF` frame per timer as -01, but never the `7B 04 10 …` commit. We send -01's
timer frames, commit included. On `LEDDMX-03-BFA8` an every-day ON timer
written this way fired on 2026-12-17 at 14:10. The light blinks red a few times
when it receives timer frames; that's normal.

**No DIY on LEDDMX-03 (tested 2026-12-17).** LED LAMP shows no DIY tab for -03
and -05 (`MainActivity_BLE` adds `CutomFragmentDmx00Dmx01` only for -00/-01).
We sent -01's DIY frames anyway: segments 1–3 red, green, blue
(`7B FF 07 RR GG BB 01 II BF`), then style 0 and style 6 (`7B FF 13 SS …`).
The light was on and showed no change at all, not even blue, so it ignores
them. Custom per-LED patterns on this light would need a different controller.

This light once froze: it kept its link and Android accepted every write, but it
ignored power, color and effects until it was unplugged and plugged back in. The
freeze followed a Lotus frame (`7E 00 04 F0 …`) that the debug console sent to
it by mistake: the text box kept the previous light's bytes when the selected
light changed. The link dropped seconds later. The console now clears the text
box when you switch lights. We didn't try to reproduce the freeze.

Most of these are direction or position patterns, so the strip is almost
certainly addressable. Only hop, strobe and gradual would also make sense on a
plain RGB strip.

---

## Capture log

| Date | Light | Name | Capture file | Notes |
|---|---|---|---|---|
| 2026-12-06 | Lotus Lamp X | `MELK-OA0000C` | — | nRF Connect shows service `FFF0`: `FFF3` (READ, WRITE NO RESPONSE) and `FFF4` (NOTIFY, has CCCD `2902`). Only other service is Generic Access. Power on/off sent from nRF Connect worked with no handshake. No capture yet |
| 2026-12-06 | LED LAMP | `LEDDMX-010166` | — | Service `FFE0` with `FFE1` (notify + write without response) and `FFE2` (read/write). ELK power-on did nothing. LED LAMP can't find the light, so no capture is possible; protocol taken from the decompiled app instead |
