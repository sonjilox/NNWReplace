#!/usr/bin/env python3
"""Assemble the pinned Android arm64 QEMU payload for a local APK build."""
import concurrent.futures
import hashlib
import json
import pathlib
import shutil
import subprocess
import tempfile
import urllib.parse
import urllib.request

SCRIPT_DIR = pathlib.Path(__file__).resolve().parent
ROOT = SCRIPT_DIR.parent
PACKAGE_BASE = "https://packages.termux.dev/apt/termux-main/"
PREFIX = pathlib.Path("data/data/com.termux/files/usr")
LOCK = SCRIPT_DIR / "engine-lock.json"


def unpack(entry, cache, target):
    archive = cache / pathlib.Path(entry["path"]).name
    if not archive.is_file():
        url = PACKAGE_BASE + urllib.parse.quote(entry["path"], safe="/:+")
        with urllib.request.urlopen(url, timeout=90) as response:
            payload = response.read()
        if hashlib.sha256(payload).hexdigest() != entry["sha256"]:
            raise ValueError(f"Unexpected checksum for {archive.name}")
        archive.write_bytes(payload)
    if hashlib.sha256(archive.read_bytes()).hexdigest() != entry["sha256"]:
        raise ValueError(f"Cached package checksum mismatch: {archive}")
    target.mkdir()
    entries = subprocess.check_output(["ar", "t", archive], text=True).splitlines()
    data = next(name for name in entries if name.startswith("data.tar"))
    subprocess.run(["bsdtar", "-xf", "-", "-C", target],
                   input=subprocess.check_output(["ar", "p", archive, data]), check=True)


def build():
    lock_text = LOCK.read_bytes()
    manifest = json.loads(lock_text)
    build_dir = ROOT / "build"
    engine = build_dir / "engine"
    cache = build_dir / "engine-packages"
    cache.mkdir(parents=True, exist_ok=True)
    stamp = hashlib.sha256(lock_text).hexdigest()
    if (engine / "stamp").is_file() and (engine / "stamp").read_text() == stamp:
        return
    with tempfile.TemporaryDirectory(prefix="engine-", dir=build_dir) as work:
        work = pathlib.Path(work)
        packages = work / "packages"
        packages.mkdir()
        with concurrent.futures.ThreadPoolExecutor(max_workers=12) as pool:
            downloads = [pool.submit(unpack, entry, cache, packages / package)
                         for package, entry in manifest["packages"].items()]
            for download in downloads:
                download.result()
        output = work / "output"
        libs = output / "lib/arm64-v8a"
        assets = output / "assets/engine"
        libs.mkdir(parents=True)
        assets.mkdir(parents=True)
        libraries = {}
        for name, (package, source, target) in manifest["libraries"].items():
            shutil.copyfile(packages / package / source, libs / target)
            libraries[name] = target
        (assets / "libraries.json").write_text(json.dumps(libraries))
        qemu_data = packages / "qemu-common" / PREFIX / "share/qemu"
        for filename in manifest["bios"]:
            destination = assets / "bios" / filename
            destination.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(qemu_data / filename, destination)
        notices = assets / "notices"
        for package in manifest["packages"]:
            docs = packages / package / PREFIX / "share/doc"
            for index, source in enumerate(sorted(docs.rglob("copyright"))):
                if source.is_symlink() and not source.is_file():
                    link = source.readlink()
                    if not link.is_absolute():
                        relative = (source.parent / link).resolve().relative_to(packages / package)
                        source = packages / "termux-licenses" / relative
                if not source.is_file():
                    continue
                dest = notices / package / f"copyright-{index + 1}.txt"
                dest.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(source, dest)
        (output / "stamp").write_text(stamp)
        if engine.exists():
            shutil.rmtree(engine)
        output.rename(engine)


if __name__ == "__main__":
    build()
