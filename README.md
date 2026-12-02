# NNWReplace

NNWReplace runs BIOS x86-64 guest images in QEMU on Android through Termux. It opens an interactive display on the phone and works with a locked bootloader. All guest storage changes are confined to the Termux session.

[Download the APK from GitHub Releases](https://github.com/sonjilox/NNWReplace/releases/latest)

## Start a guest

1. Install and open [Termux from F-Droid](https://f-droid.org/packages/com.termux/) once.
2. In NNWReplace, open **Catalog** and choose **Bliss OS 16.9.7** or a slot under **Local images**. Choose **Copy and open Termux**, paste the command at the prompt, and press Enter. The command installs QEMU and its dependencies in Termux.
3. When Termux prints **VM started**, return to NNWReplace through Android's recent apps screen. Select **Session → Open guest display** and keep the Termux session running. **Display connected** means that the first VNC frame arrived. The Android home screen indicates when the guest has finished booting.
4. Use **Stop VM** for the terminal instructions or press Ctrl+C in the Termux session running the guest.

NNWReplace uses only commands you paste into Termux. The launcher requires no Termux command permission.

## Catalog

- **Bliss OS 16.9.7 FOSS** is an Android 13 live ISO for the virtual machine. The initial download is 2.34 GB and needs 2.88 GB of free space including working space. Termux verifies the upstream SHA-256 before applying the software graphics boot profile. The runtime reuses compatible samples installed with previous versions.
- **Local images** offers Android slots 13–17 for bootable BIOS x86-64 ISOs and standalone QCOW2 disks. Place your file in Downloads, run `termux-setup-storage` once in Termux, and use **Import from Downloads**. The slot number is a label for your image. The catalog ships with the Bliss OS Android 13 sample.
- **Xiaomi phones** lists Xiaomi 17, 15, 14 and 13, their launch software, and links to [Xiaomi's official ROM catalog](https://new.c.mi.com/global/miuidownload/index). Xiaomi OTA, Recovery and Fastboot packages require their matching physical hardware. The virtual machine presents a PC to the guest.

## Performance and diagnostics

The 35%, 50%, 70% and 80% profiles determine the maximum guest resource allocation. The app reserves memory for Android and limits guest memory to 8 GiB. The Bliss OS sample uses up to 3 GiB and two vCPUs. The guest has no network adapter and the password-protected VNC server listens on loopback. ISOs are read-only, and QCOW2 writes go to a temporary overlay.

The display requests 16-bit RGB565 frames to reduce traffic between QEMU and the app. On ARM phones, QEMU translates the x86-64 guest in software, so animation speed and boot time still depend on the device. Physical Xiaomi devices need individual testing.

Use **Boot diagnostics** to copy a command into a new Termux session while the guest is running. It prints QEMU status, the VNC greeting, and the recent host and guest serial output. Fresh Bliss OS samples send kernel messages to the serial port. An older cached sample may leave the serial output empty. VGA messages remain available in the guest display. A VNC response indicates that the display server is reachable. QEMU stops on a guest reboot or after two hours. After an unexpected app exit, **Previous app exit report** shows Android's recorded exit reason when available.

## Build

On Linux, install JDK 17+, Python 3, Android SDK Platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME` and run:

```sh
./scripts/build-apk.sh
```

The script outputs `build/NNWReplace-debug.apk`. Keep `build/debug.keystore` to upgrade the same installation, or provide your own key via `NNW_DEBUG_KEYSTORE`. The APK fetches its Termux runtime from the matching GitHub release tag.

The optional live ISO builder accepts the official [Bliss OS 16.9.7 FOSS ISO](https://sourceforge.net/projects/blissos-x86/files/Official/BlissOS16/FOSS/Generic/Bliss-v16.9.7-x86_64-OFFICIAL-foss-20241011.iso/download):

```sh
python3 guest/build_bliss_live.py Bliss-v16.9.7-x86_64-OFFICIAL-foss-20241011.iso NNWReplace-Android13.iso
```
