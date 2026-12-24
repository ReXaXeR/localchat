"""Assemble already downloaded ARM64 artifacts into a transferable archive."""

from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import tarfile
import tempfile
import zipfile
from pathlib import Path


REQUIRED = ("termux.apk", "tuwunel", "localchat-mdns", "localchat-web-arm64")
ROOTFS_NAMES = ("debian-rootfs.tar.gz", "debian-rootfs.tar.xz")


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def assemble(source: Path, destination: Path) -> Path:
    missing = [name for name in REQUIRED if not (source / name).is_file()]
    rootfs = next((name for name in ROOTFS_NAMES if (source / name).is_file()), None)
    if rootfs is None:
        missing.append("debian-rootfs.tar.gz or debian-rootfs.tar.xz")
    packages = sorted((source / "termux-packages").glob("*.deb"))
    if missing or not packages:
        raise ValueError(f"Missing files: {', '.join(missing) or 'Termux .deb packages'}")
    lock_path = source / "termux-packages" / "termux-packages.lock.json"
    if not lock_path.is_file():
        raise ValueError("Missing termux-packages.lock.json; run fetch_termux_packages.py")
    lock = json.loads(lock_path.read_text(encoding="utf-8"))
    listed = {package["file"]: package["sha256"] for package in lock["packages"]}
    if {path.name for path in packages} != set(listed):
        raise ValueError("Termux .deb files differ from the lock file")
    for package in packages:
        if digest(package) != listed[package.name]:
            raise ValueError(f"SHA-256 mismatch: {package}")
    if not zipfile.is_zipfile(source / "termux.apk"):
        raise ValueError("Termux APK is not a valid ZIP/APK")
    for name in ("tuwunel", "localchat-mdns", "localchat-web-arm64"):
        with (source / name).open("rb") as binary:
            header = binary.read(20)
        if header[:4] != b"\x7fELF" or int.from_bytes(header[18:20], "little") != 183:
            raise ValueError(f"{name} is not an ARM64 ELF binary")
    if destination.exists():
        raise FileExistsError(destination)
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="localchat-", dir=destination.parent) as temp:
        stage = Path(temp) / "localchat-offline"
        payload = stage / "payload"
        payload.mkdir(parents=True)
        for name in (*REQUIRED[1:], rootfs):
            shutil.copy2(source / name, payload / name)
        shutil.copytree(source / "termux-packages", payload / "termux-packages")
        shutil.copy2(source / "termux.apk", stage / "termux.apk")
        for name in ("install.sh", "localchat.sh"):
            # Shell scripts must retain LF line endings when assembled on Windows.
            (stage / name).write_bytes((Path(__file__).parent / name).read_bytes().replace(b"\r\n", b"\n"))
        shutil.copy2(Path(__file__).parent.parent / "README.md", stage / "README.md")
        checksums = [f"{digest(path)}  {path.relative_to(stage).as_posix()}" for path in sorted(stage.rglob("*")) if path.is_file()]
        (stage / "SHA256SUMS").write_bytes(("\n".join(checksums) + "\n").encode("ascii"))
        with tarfile.open(destination, "w:gz") as archive:
            archive.add(stage, arcname="localchat-offline")
    return destination


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    print(assemble(args.source, args.destination))
