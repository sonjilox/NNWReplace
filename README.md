# NNWReplace

NNWReplace runs user-selected PC images in an embedded QEMU engine on Xiaomi-branded ARM64 phones with Android 13 or later. It uses an app-private display socket. The app requests no system or network permissions.

## Run a virtual machine

1. Visit your preferred image source in a browser. **Catalog → VM images → Browse 4PDA** opens the 4PDA forum. Download the image you choose to the phone.
2. In NNWReplace, tap **Import image** and select a bootable x86-64 BIOS ISO or standalone QCOW2. Import checks the image header before making a private copy, so keep room for both the download and the copy.
3. Tap **Start VM**. The guest's first image appears in **Guest display**. **Display connected** confirms the first frame, and the guest's own desktop indicates when it has booted.
4. Use **Stop VM** to end the session. **Boot diagnostics** shows engine output if available.

The ISO is read-only. QCOW2 writes go to a temporary snapshot. The VM has no network adapter and stops at a guest reboot or after two hours. Resource settings cap guest RAM and vCPUs using current host memory and thermal status.

**Catalog → Xiaomi phones** lists Xiaomi flagship families from Mi 11 Ultra through Xiaomi 18 Pro Max and links to their official firmware catalog. A phone-specific Recovery ZIP, OTA, GSI, or Fastboot archive depends on the corresponding physical hardware. NNWReplace presents an x86-64 PC to the guest and has no flashing function. Boot and performance depend on the selected guest and the host device.

## Inspect a Xiaomi firmware ZIP

Download the ZIP to the phone and choose **Inspect firmware ZIP**. The app lists recognizable partition images such as `boot.img`, `recovery.img`, `vendor_boot.img` and `super.img`, and indicates when it finds an OTA `payload.bin`. If the ZIP includes OTA text metadata, it compares its declared device code with the phone's device code. The inspection reads the archive directory and a bounded amount of metadata. It does not extract partition images or verify signatures.

## Build on Linux

Install JDK 17+, Python 3, `ar`, `bsdtar`, Android SDK Platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME` and run:

```sh
./scripts/build-apk.sh
```

The build downloads the ARM64 engine packages pinned in `scripts/engine-lock.json`, checks their SHA-256 digests and packages the binaries and available copyright notices into `build/NNWReplace-debug.apk`. The Android QEMU builds and dependency recipes come from [Termux Packages](https://github.com/termux/termux-packages). QEMU source is available from [the QEMU project](https://download.qemu.org/). The phone runs the engine inside NNWReplace's own app sandbox.

Keep `build/debug.keystore` to upgrade the same installation, or supply an existing key via `NNW_DEBUG_KEYSTORE`. Earlier release tags retain their own runtime and documentation.
