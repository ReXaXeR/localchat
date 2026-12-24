"""Create a portable Linux x86-64/ARM64 LocalChat archive."""

from __future__ import annotations

import argparse
import hashlib
import shutil
import tarfile
import tempfile
from pathlib import Path

REQUIRED = ("tuwunel", "tuwunel-amd64", "localchat-web-arm64", "localchat-web-amd64")


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def assemble(source: Path, destination: Path) -> Path:
    missing = [name for name in REQUIRED if not (source / name).is_file()]
    if missing:
        raise ValueError(f"Missing files: {', '.join(missing)}")
    if destination.exists():
        raise FileExistsError(destination)
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="localchat-linux-", dir=destination.parent) as temp:
        stage = Path(temp) / "localchat-linux"
        payload = stage / "payload"
        payload.mkdir(parents=True)
        for old, new in (("tuwunel", "tuwunel-arm64"), ("tuwunel-amd64", "tuwunel-amd64"),
                         ("localchat-web-arm64", "localchat-web-arm64"), ("localchat-web-amd64", "localchat-web-amd64")):
            shutil.copy2(source / old, payload / new)
        for name in ("install.sh", "localchat.sh"):
            (stage / name).write_bytes((Path(__file__).parent / "linux" / name).read_bytes().replace(b"\r\n", b"\n"))
        shutil.copy2(Path(__file__).parent.parent / "README.md", stage / "README.md")
        checksums = [f"{digest(path)}  {path.relative_to(stage).as_posix()}" for path in sorted(stage.rglob("*")) if path.is_file()]
        (stage / "SHA256SUMS").write_bytes(("\n".join(checksums) + "\n").encode("ascii"))
        with tarfile.open(destination, "w:gz") as archive:
            archive.add(stage, arcname="localchat-linux")
    return destination


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    print(assemble(args.source, args.destination))
