"""Download the ARM64 Termux dependency closure needed by proot-distro.

Run on the internet-connected preparation computer, never on the server phone.
"""

from __future__ import annotations

import gzip
import hashlib
import json
import re
import sys
import urllib.request
from pathlib import Path


REPOSITORY = "https://packages.termux.dev/apt/termux-main"
INDEX = f"{REPOSITORY}/dists/stable/main/binary-aarch64/Packages.gz"
# Termux's bootstrap includes bzip2 with an exact libbz2 dependency. Include
# both from the same repository snapshot so offline apt can upgrade them together.
ROOT_PACKAGES = ("proot-distro", "proot", "python", "tar", "xz-utils", "bzip2")


def get(url: str) -> bytes:
    with urllib.request.urlopen(url, timeout=60) as response:
        return response.read()


def packages(index: bytes) -> dict[str, dict[str, str]]:
    result = {}
    for block in gzip.decompress(index).decode("utf-8").split("\n\n"):
        fields = {}
        previous = None
        for line in block.splitlines():
            if line.startswith(" ") and previous:
                fields[previous] += " " + line.strip()
            elif ": " in line:
                previous, value = line.split(": ", 1)
                fields[previous] = value
        if "Package" in fields:
            result[fields["Package"]] = fields
    return result


def closure(index: dict[str, dict[str, str]]) -> list[dict[str, str]]:
    resolved = {}

    def visit(name: str) -> None:
        if name in resolved:
            return
        entry = index.get(name)
        if entry is None:
            raise ValueError(f"Termux dependency missing from repository: {name}")
        resolved[name] = entry
        for field in ("Pre-Depends", "Depends"):
            for group in entry.get(field, "").split(","):
                if not group.strip():
                    continue
                choices = [re.split(r"[ (:]", choice.strip(), 1)[0] for choice in group.split("|")]
                selected = next((choice for choice in choices if choice in index), None)
                if selected is None:
                    raise ValueError(f"Unresolved dependency of {name}: {group}")
                visit(selected)

    for name in ROOT_PACKAGES:
        visit(name)
    return [resolved[name] for name in sorted(resolved)]


def download(destination: Path) -> None:
    destination.mkdir(parents=True, exist_ok=True)
    index_bytes = get(INDEX)
    selection = closure(packages(index_bytes))
    lock = {"repository": REPOSITORY, "index_sha256": hashlib.sha256(index_bytes).hexdigest(), "packages": []}
    for entry in selection:
        url = f"{REPOSITORY}/{entry['Filename']}"
        path = destination / Path(entry["Filename"]).name.replace(":", "_")
        if not path.exists() or hashlib.sha256(path.read_bytes()).hexdigest() != entry["SHA256"]:
            payload = get(url)
            if hashlib.sha256(payload).hexdigest() != entry["SHA256"]:
                raise ValueError(f"SHA-256 mismatch: {url}")
            path.write_bytes(payload)
        lock["packages"].append({"name": entry["Package"], "version": entry["Version"], "file": path.name, "sha256": entry["SHA256"]})
        print(entry["Package"], entry["Version"], flush=True)
    (destination / "termux-packages.lock.json").write_text(json.dumps(lock, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("Usage: python fetch_termux_packages.py <termux-packages-directory>")
    download(Path(sys.argv[1]))
