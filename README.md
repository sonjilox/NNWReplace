# NNWReplace

NNWReplace runs an Android guest on the phone through QEMU in Termux. It imports bootable x86-64 images, lets you choose a resource profile, and opens an interactive guest display. It runs with a locked bootloader and leaves the phone's system partitions untouched.

[Download the APK from GitHub Releases](https://github.com/sonjilox/NNWReplace/releases/latest)

## Quick start

1. Install the APK and open **NNWReplace**. If Termux is missing, tap **Get Termux** to open the official F-Droid listing and install it.
2. Tap **Copy command and open Termux**. Wait for Termux to finish its first launch, then paste the command at the prompt and press Enter. It enables Termux's documented external command setting. Return to NNWReplace.
3. Tap **Connect and install** and allow the requested Termux command permission. NNWReplace installs and checks the emulator packages automatically. If Android does not show a permission prompt, tap **Open app permissions** and enable the Termux command permission there. Allow that permission only for apps you trust. [Termux documentation](https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent)
4. Select an Android slot and tap **Import image**. Pick an ISO or QCOW2 using the Android file picker. Keep NNWReplace open until the import finishes. If you need an image, the empty Android 13 slot has a **Get Android 13 sample** button. The upstream ISO is about 2.34 GB. The phone needs room for both the download and its imported copy.
5. Pick a performance profile and tap **Start Android**. The guest display opens when QEMU starts. Booting a guest can take several minutes under software emulation. Use **Stop VM** to end the session.

## Compatibility

- Host target: Xiaomi 13, 14, 15 and 17 with Android 13 or later and 64-bit Termux. These devices have yet to be tested in person.
- Guest images: bootable BIOS x86-64 ISO files and standalone BIOS QCOW2 disks. Slots 13–17 are labels for your files. Only Android 13 has a linked sample.
- Xiaomi OTA packages, fastboot bundles, and Xiaomi-specific drivers require their target hardware. This app emulates a PC. A locked phone's own boot process is governed by Verified Boot. [Android Open Source Project](https://source.android.com/docs/security/features/verifiedboot/device-state)

## Android 13 Live on Bliss OS

The sample link opens the official [Bliss OS 16.9.7 FOSS x86-64 ISO from 2024-10-11](https://sourceforge.net/projects/blissos-x86/files/Official/BlissOS16/FOSS/Generic/Bliss-v16.9.7-x86_64-OFFICIAL-foss-20241011.iso/download). With that ISO, select **VM and other options → Vbox/VMWare - No HW Acceleration** in the guest boot menu. [Bliss OS graphics documentation](https://docs.blissos.org/knowledgebase/troubleshooting/graphics-troubleshooting/)

To build the optional NNWReplace live ISO on a computer with Python 3.11 or later, run:

```sh
python3 guest/build_bliss_live.py Bliss-v16.9.7-x86_64-OFFICIAL-foss-20241011.iso NNWReplace-Android13.iso
```

The script verifies the source SHA-256 and creates a new ISO. Its BIOS menu defaults to live boot with software graphics and includes a diagnostic entry. The kernel and Android userspace come from the FOSS Bliss OS release. The full guest boot still needs end-to-end verification.

## Resources and recovery

- **Balanced (50%)** is the default. The app also offers **Light (35%)**, **High (70%)**, and **Maximum (80%)**. The selected profile is an upper bound on guest memory. Available memory and the host reserve can lower the allocation. The guest can use at most 8 GiB. There is a 1.5 GiB minimum to start.
- The profile also controls how many virtual CPUs are exposed, up to six. Android and QEMU determine actual host CPU usage. On ARM phones, TCG translates guest x86 instructions in software.
- The guest has no network adapter. The VNC display listens on loopback and requires a per-session password. The ISO is read-only. QCOW2 writes go to a temporary overlay and are discarded when the session ends.
- QEMU exits on guest reset or after 30 minutes. If the console drops, return to the lab to check the session. If HyperOS stopped Termux, reopen Termux and check the emulator setup.

## Build

On Linux, install JDK 17+, Python 3, Android SDK Platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME` and run:

```sh
./scripts/build-apk.sh
```

The script outputs `build/NNWReplace-debug.apk`. Keep the generated `build/debug.keystore` to install subsequent local builds over the same installation. Set `NNW_DEBUG_KEYSTORE` to use an existing debug key.
