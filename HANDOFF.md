# DSU / ADB Handoff for PC Mistral

## Purpose

This document lets another Mistral instance on a PC continue the Android Wi-Fi DSU investigation without relying on conversation history.

Current priority:

1. Make Wi-Fi DSU work between **stock WiiMoteDSU** and the modified Android Dolphin fork.
2. Diagnose the remaining stale/random button-state problem, especially a Cross press that remains stuck.
3. Only after Wi-Fi is stable, resume the postponed Bluetooth DSU work.

## Repositories and branches

| Repository | Branch / reference | Purpose |
|---|---|---|
| [ftb2519/dolphin](https://github.com/ftb2519/dolphin) | `vibe/android-actions-d5680f` | Modified Android Dolphin, DSU settings, scheduler fixes, and this handoff |
| [ftb2519/WiiMoteDSU-for-dolphin-bt](https://github.com/ftb2519/WiiMoteDSU-for-dolphin-bt) | `vibe/bluetooth-dsu-d5680f` | Experimental WiiMoteDSU changes and future Bluetooth server |
| [WiiMoteDSU PR #1](https://github.com/ftb2519/WiiMoteDSU-for-dolphin-bt/pull/1) | Draft PR | WiiMoteDSU fork changes; CI is currently blocked by Actions permissions |
| [marcowindt/WiiMoteDSU](https://github.com/marcowindt/WiiMoteDSU) | Upstream | Stock WiiMoteDSU source and official releases |

Clone commands:

```bash
git clone https://github.com/ftb2519/dolphin.git
git -C dolphin checkout vibe/android-actions-d5680f

git clone https://github.com/ftb2519/WiiMoteDSU-for-dolphin-bt.git
git -C WiiMoteDSU-for-dolphin-bt checkout vibe/bluetooth-dsu-d5680f
```

## Current Dolphin state

Latest known Dolphin commit:

```text
02424f5 Start Android controller scheduler at initialization 🤖
```

Relevant recent commits:

```text
02424f5 Start Android controller scheduler at initialization 🤖
e4b767b Update Android controller input continuously 🤖
73d6225 Revert unnecessary DSU registration change 🤖
f664866 Fix DSU registration for stock controllers 🤖
59881fd Log Bluetooth DSU write failures 🤖
b3bb96d Fix Bluetooth reconnect sleep type 🤖
5ffc3f1 Add Bluetooth DSU client 🤖
8e1c35d Request local network permission for DSU 🤖
```

Important details:

- `f664866` experimentally changed DSU registration to all-pads. That change was reverted by `73d6225`; the current code uses the original pad-ID registration.
- `e4b767b` changed Android `HotkeyScheduler` so controller input is updated every 5 ms even when hotkey polling is inactive.
- `02424f5` starts `HotkeyScheduler` from `NativeLibrary_Initialize`, rather than only after a game boots, and keeps it running between games and in Settings.
- Bluetooth DSU code exists on the branch but is postponed. Wi-Fi testing must use **Alternate Input Sources**, not the Bluetooth DSU menu.
- Dolphin `AGENTS.md` says AI-authored pull requests are not accepted. Deliver through branches and CI artifacts; do not open an AI PR for this repository.

## Current WiiMoteDSU fork state

Latest known fork commit:

```text
0419a91 Fix Bluetooth controller data streaming 🤖
```

The fork contains experimental changes, including:

- Bluetooth SPP server and settings UI.
- Unconditional DSU client registration in `lib/server/dsu_server.dart`.
- DSU report interval changed from 1 ms to 10 ms.
- Bluetooth write-failure logging.

**These fork changes are not in the stock WiiMoteDSU app.** The current Wi-Fi test must use the stock app unless a modified APK is built and installed.

## Latest successful Dolphin APK build

Successful CI run:

[Dolphin Android CI run 53166170464](https://github.com/ftb2519/dolphin/actions/runs/53166170464)

- Status: success.
- Head SHA: `02424f5dbda1c35d8140083809a4f77bbc888c90`.
- Artifact: `dolphin-android-debug`.
- The artifact contains the debug APK.

Download and install it from a PC with adb:

```bash
gh run download 53166170464 --repo ftb2519/dolphin --dir /tmp/dolphin-dsu-artifact
unzip -o /tmp/dolphin-dsu-artifact/*.zip -d /tmp/dolphin-dsu-artifact/unzipped
find /tmp/dolphin-dsu-artifact/unzipped -name '*.apk' -exec adb install -r {} \;
```

Do not use older APK artifacts when testing the scheduler lifecycle fix.

## Stock WiiMoteDSU

For the current Wi-Fi test, use the stock app:

- [Official releases](https://github.com/marcowindt/WiiMoteDSU/releases)
- [Play Store listing](https://play.google.com/store/apps/details?id=nl.dijkitech.wiimote_dsu)

The modified fork does not currently have a downloadable CI APK because GitHub Actions access for that fork returns HTTP 403.

## Wi-Fi DSU setup

1. Connect the Dolphin phone and WiiMoteDSU device to the same home Wi-Fi network.
2. Install the latest Dolphin debug APK from run `53166170464`.
3. Install stock WiiMoteDSU on the other device.
4. Open WiiMoteDSU Settings and note its Wi-Fi IP address. The DSU port is `26760`.
5. In Dolphin, open **Settings → Alternate Input Sources**.
6. Enable DSU and add one server entry with:
   - Description: any unique label.
   - Address: WiiMoteDSU device IP.
   - Port: `26760`.
7. Allow Dolphin’s **Local Network** permission if Android prompts for it.
8. Open **Wii Remote 1 → Configure** and select the resulting `DSUClient/0/...` device.
9. Set **Extension: None** for initial button/motion testing.
10. Use these mappings if manual mapping is needed:

| Wii Remote input | DSU input |
|---|---|
| A | Cross |
| B | Square |
| 1 | Triangle |
| 2 | Circle |
| - | Share |
| + | Options |
| Home | PS |
| D-pad Up | Pad N |
| D-pad Down | Pad S |
| D-pad Left | Pad W |
| D-pad Right | Pad E |

The included profile is also available here:

[WiiMoteDSU.ini](https://github.com/ftb2519/WiiMoteDSU-for-dolphin-bt/blob/vibe/bluetooth-dsu-d5680f/WiiMoteDSU.ini)

The PS4/wired controller name is only DSU model labeling. It is not the current data problem.

## ADB prerequisites

On the PC:

- Install Android platform-tools so `adb` is available.
- Enable **Developer options → USB debugging** on both Android devices.
- Connect both devices by USB, one at a time if necessary.
- Authorize the PC’s adb RSA fingerprint on each device.

Verify devices:

```bash
adb devices -l
```

If multiple devices are connected, use `-s <serial>` in every adb command.

## Immediate next test: press/release logging

The remaining observed problem is stale or random button data. Cross can remain pressed long after release. The next step is to determine whether the release event is sent by WiiMoteDSU or lost in Dolphin.

### Step 1: clear logs and reproduce once

On the Dolphin phone:

```bash
adb logcat -c
```

On the WiiMoteDSU phone:

```bash
adb logcat -c
```

Then, in Dolphin’s DSU Configure Input screen:

1. Press Cross.
2. Release Cross.
3. Wait two seconds.
4. Press and release Cross once more.

Do not change other settings during this capture.

### Step 2: capture Dolphin logs

```bash
adb logcat -d | grep -E 'DualShockUDPClient|CONTROLLERINTERFACE|DolphinEmuNative' > /tmp/dolphin-dsu.log
cat /tmp/dolphin-dsu.log
```

### Step 3: capture WiiMoteDSU logs

```bash
adb logcat -d | grep -E 'pressed|DualShockUDPClient|udp|DSU' > /tmp/wiimote-dsu.log
cat /tmp/wiimote-dsu.log
```

If using device serials:

```bash
adb -s <dolphin-serial> logcat -d | grep -E 'DualShockUDPClient|CONTROLLERINTERFACE|DolphinEmuNative'
adb -s <wiimote-serial> logcat -d | grep -E 'pressed|DualShockUDPClient|udp|DSU'
```

Upload or paste both outputs for analysis.

## Log interpretation

### WiiMoteDSU button events

Look for lines similar to:

```text
pressed Cross, value: 255
pressed Cross, value: 0
```

- `value: 255` means pressed.
- `value: 0` means released.

Decision:

- If the release line `pressed Cross, value: 0` is missing, investigate stock WiiMoteDSU button event handling. Likely areas are pointer-up/cancel handling, backgrounding, or event delivery to the server isolate.
- If the release line is present but Dolphin remains stuck, investigate Dolphin’s DSU receive path, socket routing, packet ordering, or configuration.

### Dolphin logs

Relevant strings include:

- `DualShockUDPClient`
- `CONTROLLERINTERFACE`
- `UpdateInput send failed`
- `bad CRC`
- `HotplugThreadFunc`

Decision:

- `UpdateInput send failed` indicates a send/network problem.
- `bad CRC` indicates a protocol/CRC validation problem.
- No useful PadData diagnostics yet means targeted per-packet logging may need to be added to `Device::UpdateInput` in `DualShockUDPClient.cpp`.

## Known non-connection issues

- The stock WiiMoteDSU Remote layout can leave analog stick values at `0` instead of centered `128`, producing extreme Left X/Y values in Dolphin. Set **Extension: None** to avoid using those axes during button/motion tests.
- The DSU device may appear as a PS4/wired controller. This is cosmetic DSU identification, not a connectivity failure.
- The Configure Input screen shows raw DSU inputs. It is separate from the Wii Remote button mapping screen.

## Current observed behavior

- DSU discovery works; Dolphin can list `DSUClient/0/...` devices.
- The scheduler lifecycle fix allowed nonzero/live values to appear in Configure Input.
- The remaining problem is stale/random button state, including Cross appearing stuck pressed.
- The immediate need is press/release log evidence, not another blind build.

## Next actions after log collection

1. If WiiMoteDSU does not log the release event, fix its pointer/button event handling in the fork, including pointer cancellation and centered analog values, then build a modified APK when Actions access is available.
2. If WiiMoteDSU logs the release event, add targeted Dolphin DSU packet diagnostics and determine whether responses are received, rejected, or routed to the wrong socket.
3. Remove duplicate DSU server entries during testing so only one entry points to the WiiMoteDSU IP and port `26760`.
4. Resume Bluetooth DSU only after Wi-Fi button press/release behavior is reliable.

## Constraints

- Do not expose adb, DSU, or bridge services through public tunnels or public ingress. Use local USB/adb and loopback-only services.
- Do not change emulated-console behavior. Work is limited to host-side controller configuration, transport, and scheduling.
- Do not retry GitHub Actions permission failures automatically. The WiiMoteDSU fork and CI cancellation operations have returned HTTP 403 `Resource not accessible by integration`.
- Bluetooth SPP work is local between paired devices and is not part of the immediate Wi-Fi test.
