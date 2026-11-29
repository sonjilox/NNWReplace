#!/usr/bin/env python3
"""Construct a BIOS live-boot variant from a pinned Bliss OS 16 FOSS ISO."""
import argparse
import hashlib
from pathlib import Path
import shutil

SOURCE_SHA256 = "735cb962ec6bd92b62eb82a812831a38d79a0dfdf12b7973d2d0f7ab001ba68e"
CONFIG_OFFSET = 34871 * 2048
CONFIG_SIZE = 4001
PROFILE = Path(__file__).with_name("bliss-live.cfg")


def build(source, destination):
    profile = PROFILE.read_bytes()
    if len(profile) > CONFIG_SIZE:
        raise ValueError("ISOLINUX config exceeds its allocated space.")
    with source.open("rb") as original:
        if hashlib.file_digest(original, "sha256").hexdigest() != SOURCE_SHA256:
            raise ValueError("Input SHA-256 does not match Bliss OS 16.9.7 FOSS 2024-10-11.")
        original.seek(0)
        with destination.open("xb") as output:
            try:
                shutil.copyfileobj(original, output, length=1024 * 1024)
                output.seek(CONFIG_OFFSET)
                output.write(profile.ljust(CONFIG_SIZE, b"\n"))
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
