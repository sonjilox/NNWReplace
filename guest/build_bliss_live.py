#!/usr/bin/env python3
"""Construct a BIOS live-boot variant from a pinned Bliss OS 16 FOSS ISO."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil

PROFILE = Path(__file__).with_name("bliss-live.cfg")
MANIFEST = json.loads(PROFILE.with_suffix(".json").read_text())


def build(source, destination):
    profile = PROFILE.read_bytes()
    config_size = MANIFEST["configSize"]
    if len(profile) > config_size:
        raise ValueError("ISOLINUX config exceeds its allocated space.")
    with source.open("rb") as original:
        if hashlib.file_digest(original, "sha256").hexdigest() != MANIFEST["sha256"]:
            raise ValueError("Input SHA-256 does not match Bliss OS 16.9.7 FOSS 2024-10-11.")
        original.seek(0)
        with destination.open("xb") as output:
            try:
                shutil.copyfileobj(original, output, length=1024 * 1024)
                output.seek(MANIFEST["configOffset"])
                output.write(profile.ljust(config_size, b"\n"))
            except BaseException:
                destination.unlink(missing_ok=True)
                raise
    with destination.open("rb") as output:
        print(f"{hashlib.file_digest(output, 'sha256').hexdigest()}  {destination}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("upstream", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    try:
        build(args.upstream, args.output)
    except (OSError, ValueError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
