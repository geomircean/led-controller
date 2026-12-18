# M0 capture checklist

Goal: record exactly which bytes each official app sends for each action, for
both lights. You need the phone, both lights, a USB cable and this Mac. Plan on
about an hour.

> **Privacy:** an Android bug report contains a lot of personal data (accounts,
> Wi-Fi names, app logs). Only the `btsnoop_hci.log` file goes in this folder.
> Delete the full bug report zip once the log is extracted.

---

## Part A: one-time setup

1. **Developer options:** Settings → About phone → tap **Build number** 7 times.
   - Samsung: About phone → Software information → Build number.
   - Xiaomi: About phone → MIUI/HyperOS version.
2. Settings → System → **Developer options**:
   - **USB debugging**: on.
   - **Enable Bluetooth HCI snoop log**: set to **Enabled**. Don't use
     "Enabled Filtered", which can cut packets short.
3. **Turn Bluetooth off and on again.** Logging only starts after this.
4. On the Mac, install `adb`:
   ```bash
   brew install --cask android-platform-tools
   ```
5. Plug the phone in, run `adb devices`, and accept the "Allow USB debugging"
   prompt on the phone. Your phone should be listed as `device`.

---

## Part B: identify each light (nRF Connect)

Do this for **each** light. Force-stop both official apps first: a light usually
accepts only one connection at a time.

1. Open **nRF Connect** → Scanner → Scan. Find the light: its signal gets
   stronger when you hold the phone close.
2. Write down the **name** and **MAC address** in the table below.
3. Tap **Connect**. In the services list, screenshot each service with its
   characteristics expanded. The interesting ones are `FFF0`/`FFF3`/`FFF4` or
   `FFE0`/`FFE1`/`FFE2`. Note which ones are WRITE / WRITE NO RESPONSE / NOTIFY.
4. **Disconnect** in nRF Connect. Otherwise the official app can't connect.

| Light | Official app | Advertised name | MAC | Services seen |
|---|---|---|---|---|
| | Lotus Lamp X | | | |
| | LED LAMP | | | |

---

## Part C: record the official apps

Do the steps **in order, one action per step**, and **wait about 5 seconds**
between steps. The decoder splits the log at every pause, so each pause becomes
a numbered step and you don't need to write down times. If you make a mistake,
just note the step number.

Use one app at a time: close the other one fully (force-stop).

| # | Action | Notes (effect names, anything odd) |
|---|---|---|
| 1 | Open the app and let it connect (wait 10 s) | |
| 2 | Turn **off** | |
| 3 | Turn **on** | |
| 4 | Color **red** (preset if there is one) | |
| 5 | Color **green** | |
| 6 | Color **blue** | |
| 7 | Color **white** | |
| 8 | Brightness: **tap the far left** of the slider | |
| 9 | Brightness: **tap the far right** | |
| 10 | Brightness: **one slow drag** from left to right | |
| 11 | Effect: **curtain** (or the first effect in the list) | |
| 12 | Effect: **race / running** | |
| 13 | Effect: **gradient / fade** | |
| 14 | Effect: one **jump / flash** effect | |
| 15 | Speed: **tap the far left** | |
| 16 | Speed: **tap the far right** | |
| 17 | Timer: **ON at 07:00, Monday only** → save | |
| 18 | Timer: change it to **every day** → save | |
| 19 | Timer: **OFF at 23:30, every day** → save | |
| 20 | Timer: **disable** both | |
| 21 | Close the app | |

While an effect runs, check whether the strip shows **different colors on
different LEDs at the same moment**. If it does, the strip is addressable.

Also take a **screenshot of the app's full effect list**, so we have the
names in order.

---

## Part D: pull the log off the phone

Run these from the project folder (`led-controler`), after recording both apps
or after each one:

```bash
adb bugreport ~/Desktop/bugreport.zip
```

This takes 1–3 minutes. Then copy only the snoop log(s) into this folder and
delete the bug report:

```bash
unzip -j ~/Desktop/bugreport.zip '*btsnoop_hci.log*' -d captures/
```

```bash
rm ~/Desktop/bugreport.zip
```

You should now have `captures/btsnoop_hci.log`, and maybe `btsnoop_hci.log.last`.
If `unzip` finds nothing, run `unzip -l ~/Desktop/bugreport.zip | grep -i snoop`
to see where your phone keeps it.

---

## Part E: decode

```bash
python3 tools/decode_btsnoop.py captures/btsnoop_hci.log*
```

To see one light only, add `--device ELK` (any part of the name or MAC). To
write the output to a file, add `> captures/lotus.txt`.

Then tell Claude. It will match the numbered steps to the table above and fill
in [docs/protocols.md](../docs/protocols.md).
