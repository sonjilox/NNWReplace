#!/usr/bin/env bash
set -eu
if ! command -v python >/dev/null ||
   ! command -v qemu-system-x86_64 >/dev/null ||
   ! command -v timeout >/dev/null; then
    export DEBIAN_FRONTEND=noninteractive
    log="$(mktemp)"
    trap 'unlink "$log"' EXIT
    if ! { pkg update -y && pkg install -y python qemu-system-x86-64-headless coreutils; } >"$log" 2>&1; then
        printf '%s\n' 'Termux could not install the QEMU packages.' >&2
        tail -n 8 "$log" >&2
        exit 1
    fi
fi
python --version >/dev/null
qemu-system-x86_64 --version >/dev/null
printf '%s\n' 'QEMU is ready.'
