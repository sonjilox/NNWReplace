#!/usr/bin/env python3
"""Runtime for QEMU under a regular Termux account."""
import argparse
from contextlib import contextmanager
import fcntl
import hmac
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import socket
import struct
import subprocess
import tempfile
import time
from urllib.parse import urlparse
from urllib.request import HTTPRedirectHandler, Request, build_opener

ROOT = Path.home() / ".nnwreplace"
CONTROL = ROOT / "qmp"
SLOTS = range(13, 18)
VNC_PORT = 15991
TTL = "2h"
SAMPLE_IMAGE = "bliss-16.9.7.iso"
LEGACY_PROFILE_SHA256 = "00f1de7eb8b5595c1a8a274c201857e2d978e31a05a195f2c7791d15691e6615"


@contextmanager
def lock():
    ROOT.mkdir(mode=0o700, exist_ok=True)
    with (ROOT / "lock").open("a") as file:
        fcntl.flock(file, fcntl.LOCK_EX)
        yield


class Qmp:
    def __enter__(self):
        self.socket = socket.socket(socket.AF_UNIX)
        self.socket.settimeout(2)
        try:
            self.socket.connect(str(CONTROL))
            self.stream = self.socket.makefile("rwb")
            if "QMP" not in self.read():
                raise RuntimeError("Invalid QEMU monitor response")
            self.command("qmp_capabilities")
        except BaseException:
            self.__exit__()
            raise
        return self

    def __exit__(self, *_):
        try:
            if hasattr(self, "stream"):
                self.stream.close()
        finally:
            self.socket.close()

    def read(self):
        line = self.stream.readline(65536)
        if not line:
            raise EOFError("QEMU monitor closed")
        return json.loads(line)

    def command(self, name, **args):
        self.stream.write(json.dumps({"execute": name, "arguments": args}).encode() + b"\n")
        self.stream.flush()
        while True:
            message = self.read()
            if "error" in message:
                raise RuntimeError(message["error"]["desc"])
            if "return" in message:
                return message["return"]


def installed(version):
    return next((file for file in (ROOT / f"android-{version}.iso",
                                   ROOT / f"android-{version}.qcow2") if file.is_file()), None)


def stop():
    try:
        with Qmp() as qmp:
            qmp.command("quit")
    except (FileNotFoundError, ConnectionRefusedError, EOFError):
        pass
    print("VM stopped.")


def image_format(file):
    with file.open("rb") as input_file:
        if input_file.read(4) == b"QFI\xfb":
            return "qcow2"
        for sector in range(16, 32):
            input_file.seek(sector * 2048 + 1)
            if input_file.read(5) == b"CD001":
                return "iso"
    raise ValueError("Expected a bootable x86-64 ISO or a standalone QCOW2 disk.")


def validate_disk(file):
    # Reject backing files and external data files. Use an explicit input format.
    with file.open("rb") as image:
        header = image.read(104)
    if len(header) < 72 or int.from_bytes(header[8:20], "big"):
        raise ValueError("QCOW2 contains a backing file or has an invalid header.")
    version = int.from_bytes(header[4:8], "big")
    if version not in (2, 3) or (version == 3 and (
            len(header) < 104 or int.from_bytes(header[72:80], "big") & (1 << 2))):
        raise ValueError("QCOW2 uses an unsupported header or external data file.")


def save_image(version, blocks, expected_hash=None, expected_size=None, boot_profile=None,
               destination=None):
    if destination is None and installed(version):
        raise ValueError("This slot already has an image. Remove it first.")
    for abandoned in ROOT.glob(".import-*"):
        if abandoned.is_file():
            abandoned.unlink()
    capacity = shutil.disk_usage(ROOT).free - 512 * 1024**2
    if capacity <= 0 or (expected_size is not None and expected_size > capacity):
        raise ValueError("Free up space for the image and 512 MiB of working storage.")
    digest = hashlib.sha256()
    total = 0
    with tempfile.NamedTemporaryFile(dir=ROOT, prefix=".import-", delete=False) as output:
        temporary = Path(output.name)
        try:
            for block in blocks:
                total += len(block)
                if expected_size is not None and total > expected_size:
                    raise ValueError("The image is larger than expected.")
                if total > capacity:
                    raise ValueError("There is not enough free space for this image.")
                output.write(block)
                digest.update(block)
            output.flush()
            if expected_size is not None and total != expected_size:
                raise ValueError("The image size changed during import.")
            if expected_hash and not hmac.compare_digest(expected_hash.lower(), digest.hexdigest()):
                raise ValueError("SHA-256 does not match the publisher's checksum.")
            kind = image_format(temporary)
            if kind == "qcow2":
                validate_disk(temporary)
            if boot_profile:
                offset, space, profile = boot_profile
                if kind != "iso" or offset < 0 or offset + space > total or not 0 < len(profile) <= space:
                    raise ValueError("The Android 13 boot profile does not fit the downloaded ISO.")
                output.seek(offset)
                output.write(profile.ljust(space, b"\n"))
                output.flush()
            temporary.chmod(0o400)
            temporary.rename(destination or ROOT / f"android-{version}.{kind}")
        finally:
            temporary.unlink(missing_ok=True)
    if boot_profile:
        print("Android 13 sample verified and installed. It is ready to boot.")
    else:
        print(f"Imported Android {version} ({kind.upper()}).")


def import_image(args):
    source = args.source.resolve()
    if not source.is_file():
        raise ValueError("Choose a regular ISO or QCOW2 file.")
    with source.open("rb") as input_file:
        save_image(args.version, iter(lambda: input_file.read(1024 * 1024), b""),
                   args.sha256, source.stat().st_size)


def receive_image(args):
    if not 1024 <= args.port <= 65535 or not re.fullmatch(r"[a-f0-9]{48}", args.token):
        raise ValueError("Invalid local import session.")

    def blocks(stream):
        while True:
            header = stream.read(4)
            if len(header) != 4:
                raise EOFError("The image transfer was interrupted.")
            size, = struct.unpack(">I", header)
            if size == 0:
                break
            if size > 256 * 1024:
                raise ValueError("Invalid image transfer frame.")
            block = stream.read(size)
            if len(block) != size:
                raise EOFError("The image transfer was interrupted.")
            yield block

    size = args.size if args.size >= 0 else None
    digest = None
    boot_profile = None
    if args.action == "import-sample":
        manifest = json.loads(args.manifest)
        if args.version != 13 or size != manifest["size"] or not re.fullmatch(
                r"[a-f0-9]{64}", manifest["sha256"]):
            raise ValueError("The Android 13 sample configuration is invalid.")
        digest = manifest["sha256"]
        boot_profile = (manifest["configOffset"], manifest["configSize"], args.profile.encode())
    with socket.create_connection(("127.0.0.1", args.port), timeout=60) as connection:
        connection.sendall(args.token.encode("ascii"))
        with connection.makefile("rb") as stream:
            save_image(args.version, blocks(stream), digest, size, boot_profile)


def check_sample_url(url):
    location = urlparse(url)
    host = location.hostname or ""
    if location.scheme != "https" or location.username is not None or not (
            host == "downloads.sourceforge.net" or host.endswith(".dl.sourceforge.net")):
        raise ValueError("The sample download must use a SourceForge HTTPS mirror.")


class SampleRedirectHandler(HTTPRedirectHandler):
    def redirect_request(self, request, response, code, message, headers, new_url):
        check_sample_url(new_url)
        return super().redirect_request(request, response, code, message, headers, new_url)


def cached_sample(manifest, profile):
    sample = ROOT / SAMPLE_IMAGE
    if sample.is_file():
        return sample
    # Reuse the verified, patched sample installed by earlier APKs.
    legacy = ROOT / "android-13.iso"
    if not legacy.is_file() or legacy.stat().st_size != manifest["size"]:
        return None
    with legacy.open("rb") as image:
        image.seek(manifest["configOffset"])
        installed_profile = image.read(manifest["configSize"])
        if (installed_profile == profile.ljust(manifest["configSize"], b"\n")
                or hashlib.sha256(installed_profile).hexdigest() == LEGACY_PROFILE_SHA256):
            return legacy
    return None


def sample_config():
    path = Path(__file__).parent
    return (json.loads((path / "bliss-live.json").read_text()),
            (path / "bliss-live.cfg").read_bytes())


def fetch_sample():
    manifest, profile = sample_config()
    if cached_sample(manifest, profile):
        print("Using the installed Bliss OS sample.")
        return
    if vm_running():
        raise ValueError("Stop the running VM before downloading a sample.")
    expected_size = manifest["size"]
    check_sample_url(manifest["url"])
    if shutil.disk_usage(ROOT).free < expected_size + 512 * 1024**2:
        raise ValueError("Free up at least 2.88 GB for the Android 13 sample.")

    def download():
        print("Downloading the Android 13 sample (2.34 GB)…", flush=True)
        request = Request(manifest["url"], headers={"Accept-Encoding": "identity"})
        with build_opener(SampleRedirectHandler()).open(request, timeout=30) as response:
            length = response.headers.get("Content-Length")
            if length is not None and int(length) != expected_size:
                raise ValueError("The sample mirror returned an unexpected file size.")
            downloaded = reported = 0
            while block := response.read(256 * 1024):
                downloaded += len(block)
                if downloaded - reported >= 32 * 1024**2:
                    print(f"Downloaded {downloaded / 1e9:.2f} of {expected_size / 1e9:.2f} GB",
                          flush=True)
                    reported = downloaded
                yield block
        print("Verifying SHA-256…", flush=True)

    save_image(13, download(), manifest["sha256"], expected_size,
               (manifest["configOffset"], manifest["configSize"], profile), ROOT / SAMPLE_IMAGE)


def vm_running():
    try:
        with Qmp():
            return True
    except (FileNotFoundError, ConnectionRefusedError, EOFError):
        return False


def report_state():
    print(json.dumps({"slots": {str(version): image.suffix[1:]
                               for version in SLOTS if (image := installed(version))},
                      "running": vm_running()}))


def log_tail(path, limit):
    try:
        with path.open("rb") as log:
            log.seek(max(0, log.seek(0, os.SEEK_END) - limit))
            return log.read().decode(errors="replace").strip()
    except OSError:
        return ""


def report_diagnostics(probe=False):
    try:
        with Qmp() as qmp:
            vm = qmp.command("query-status").get("status", "unknown")
            display = qmp.command("query-vnc")
            vnc = ("listening" if display.get("enabled") else "disabled")
    except (OSError, EOFError, RuntimeError):
        vm, vnc = "unavailable", "unavailable"

    host_log = ROOT / "qemu.log"
    report = {"vm": vm, "display": vnc, "log": log_tail(host_log, 3072),
              "guest_serial": log_tail(ROOT / "guest-serial.log", 6144)}
    if probe:
        try:
            with socket.create_connection(("127.0.0.1", VNC_PORT), timeout=3) as connection:
                with connection.makefile("rb") as stream:
                    greeting = stream.read(12)
            report["greeting"] = ("RFB 003.008" if greeting == b"RFB 003.008\n"
                                  else "unexpected or empty response")
        except OSError as error:
            report["greeting"] = str(error)
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print(json.dumps(report))


def start(args):
    if not re.fullmatch(r"[a-f0-9]{8}", args.password):
        raise ValueError("Invalid local console password.")
    try:
        with Qmp():
            raise ValueError("Stop the current VM before launching another.")
    except (FileNotFoundError, ConnectionRefusedError):
        CONTROL.unlink(missing_ok=True)
    image = cached_sample(*sample_config()) if args.sample else installed(args.version)
    if not image:
        if args.sample:
            raise ValueError("The Bliss OS sample is missing. Run the sample command first.")
        raise ValueError(f"No image in slot {args.version}. Import an image first.")
    if image.suffix == ".qcow2":
        validate_disk(image)
    emulator = shutil.which("qemu-system-x86_64")
    deadline = shutil.which("timeout")
    if not emulator or not deadline:
        raise ValueError("Install qemu-system-x86-64-headless and coreutils in Termux.")
    media = (["-cdrom", str(image), "-boot", "order=d"] if image.suffix == ".iso" else [
        "-drive", f"file={image},if=ide,format=qcow2,snapshot=on", "-boot", "order=c"])
    command = [deadline, "-k", "5s", TTL, emulator,
               "-machine", "pc,accel=tcg", "-cpu", "max", "-smp", str(args.cpus),
               "-m", str(args.ram), "-vga", "std", "-display", "none",
               "-device", "qemu-xhci", "-device", "usb-tablet", "-nic", "none",
               "-monitor", "none", "-serial", f"file:{ROOT / 'guest-serial.log'}",
               "-parallel", "none", "-no-reboot",
               "-qmp", f"unix:{CONTROL},server=on,wait=off",
               "-S", "-vnc", f"127.0.0.1:{VNC_PORT - 5900},password=on", *media]
    log = ROOT / "qemu.log"
    with log.open("wb") as output:
        process = subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=output, stderr=output,
                                   start_new_session=True, cwd=ROOT,
                                   env={**os.environ, "TMPDIR": str(ROOT)})
    try:
        for _ in range(80):
            if process.poll() is not None:
                with log.open("rb") as error_log:
                    raise RuntimeError(error_log.read(1024).decode(errors="replace").strip()
                                       or "QEMU exited during startup.")
            try:
                with Qmp() as qmp:
                    qmp.command("set_password", protocol="vnc", password=args.password)
                    qmp.command("cont")
                label = "Bliss OS · Android 13" if args.sample else f"Android slot {args.version}"
                print(f"VM started ({label}).", flush=True)
                return process
            except (FileNotFoundError, ConnectionRefusedError):
                time.sleep(0.1)
        raise TimeoutError("QEMU startup timed out.")
    except BaseException:
        process.terminate()
        raise


def main():
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest="action", required=True)
    install = commands.add_parser("import")
    install.add_argument("version", type=int, choices=SLOTS)
    install.add_argument("source", type=Path)
    install.add_argument("--sha256")
    for action in ("import-stream", "import-sample"):
        receiver = commands.add_parser(action)
        receiver.add_argument("version", type=int, choices=SLOTS)
        receiver.add_argument("port", type=int)
        receiver.add_argument("token")
        receiver.add_argument("size", type=int)
        if action == "import-sample":
            receiver.add_argument("manifest")
            receiver.add_argument("profile")
    remove = commands.add_parser("remove")
    remove.add_argument("version", type=int, choices=SLOTS)
    boot = commands.add_parser("start")
    boot.add_argument("version", type=int, choices=SLOTS)
    boot.add_argument("ram", type=int)
    boot.add_argument("cpus", type=int, choices=range(1, 7))
    boot.add_argument("password")
    boot.add_argument("--watch", action="store_true")
    boot.add_argument("--sample", action="store_true")
    commands.add_parser("stop")
    commands.add_parser("slots")
    commands.add_parser("inspect")
    diagnostic = commands.add_parser("diagnostics")
    diagnostic.add_argument("--probe", action="store_true")
    commands.add_parser("sample")
    args = parser.parse_args()
    process = None
    try:
        with lock():
            if args.action == "start":
                if not 1536 <= args.ram <= 8192:
                    raise ValueError("Guest RAM must be between 1536 and 8192 MiB.")
                if args.sample and args.version != 13:
                    raise ValueError("The Bliss OS sample requires Android 13.")
                process = start(args)
            elif args.action == "stop":
                stop()
            elif args.action == "import":
                import_image(args)
            elif args.action in ("import-stream", "import-sample"):
                receive_image(args)
            elif args.action == "inspect":
                report_state()
            elif args.action == "diagnostics":
                report_diagnostics(args.probe)
            elif args.action == "sample":
                fetch_sample()
            elif args.action == "remove":
                try:
                    with Qmp():
                        raise ValueError("Stop the VM before removing an image.")
                except (FileNotFoundError, ConnectionRefusedError):
                    pass
                image = installed(args.version)
                if image:
                    image.unlink()
                print(f"Removed the image from Android {args.version}.")
            else:
                print("Installed Android slots: " + (", ".join(
                    str(version) for version in SLOTS if installed(version)) or "none"))
        if process is not None and args.watch:
            print("Leave this Termux session open. Return to NNWReplace to open the guest display.",
                  flush=True)
            try:
                result = process.wait()
                if result == 124:
                    print("QEMU stopped after the 2-hour session limit.")
                else:
                    print(f"QEMU exited (status {result}).")
            except KeyboardInterrupt:
                with lock():
                    stop()
    except (OSError, ValueError, EOFError, RuntimeError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
