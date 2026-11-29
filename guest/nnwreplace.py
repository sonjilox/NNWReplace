#!/usr/bin/env python3
"""Runtime for QEMU under a regular Termux account."""
import argparse
from contextlib import contextmanager
import fcntl
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import tempfile
import time

ROOT = Path.home() / ".nnwreplace"
CONTROL = ROOT / "qmp"
SLOTS = range(13, 18)
VNC_PORT = 15991
TTL = "30m"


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


def import_image(args):
    source = args.source.resolve()
    if not source.is_file():
        raise ValueError("Choose a regular ISO or QCOW2 file.")
    kind = image_format(source)
    if kind == "qcow2":
        validate_disk(source)
    if shutil.disk_usage(ROOT).free < source.stat().st_size + 512 * 1024**2:
        raise ValueError("Free up room for the image and at least 512 MiB of working space.")
    target = ROOT / f"android-{args.version}.{kind}"
    if target.exists() or installed(args.version):
        raise ValueError("This Android slot already has an image. Remove it first.")
    digest = hashlib.sha256()
    with tempfile.NamedTemporaryFile(dir=ROOT, prefix=".import-", delete=False) as output:
        temporary = Path(output.name)
        try:
            with source.open("rb") as input_file:
                for block in iter(lambda: input_file.read(1024 * 1024), b""):
                    output.write(block)
                    digest.update(block)
            output.flush()
            if args.sha256 and args.sha256.lower() != digest.hexdigest():
                raise ValueError("SHA-256 does not match the publisher's checksum.")
            temporary.chmod(0o400)
            temporary.rename(target)
        finally:
            temporary.unlink(missing_ok=True)
    print(f"Android {args.version}: {kind}, SHA-256 {digest.hexdigest()}")


def start(args):
    if not re.fullmatch(r"[a-f0-9]{8}", args.password):
        raise ValueError("Invalid local console password.")
    try:
        with Qmp():
            raise ValueError("Stop the current VM before launching another.")
    except (FileNotFoundError, ConnectionRefusedError):
        CONTROL.unlink(missing_ok=True)
    image = installed(args.version)
    if not image:
        raise ValueError(f"No image in slot {args.version}. Import an image in Termux.")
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
               "-monitor", "none", "-serial", "none", "-parallel", "none", "-no-reboot",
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
                print(f"VM started (Android {args.version}).")
                return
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
    remove = commands.add_parser("remove")
    remove.add_argument("version", type=int, choices=SLOTS)
    boot = commands.add_parser("start")
    boot.add_argument("version", type=int, choices=SLOTS)
    boot.add_argument("ram", type=int)
    boot.add_argument("cpus", type=int, choices=range(1, 7))
    boot.add_argument("password")
    commands.add_parser("stop")
    commands.add_parser("slots")
    args = parser.parse_args()
    try:
        with lock():
            if args.action == "start":
                if not 1536 <= args.ram <= 8192:
                    raise ValueError("Guest RAM must be between 1536 and 8192 MiB.")
                start(args)
            elif args.action == "stop":
                stop()
            elif args.action == "import":
                import_image(args)
            elif args.action == "remove":
                try:
                    with Qmp():
                        raise ValueError("Stop the VM before removing an image.")
                except (FileNotFoundError, ConnectionRefusedError):
                    pass
                image = installed(args.version)
                if image:
                    image.unlink()
            else:
                print("Installed Android slots: " + (", ".join(
                    str(version) for version in SLOTS if installed(version)) or "none"))
    except (OSError, ValueError, EOFError, RuntimeError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
