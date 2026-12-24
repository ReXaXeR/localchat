"""Bundle the ARM64 local service portal for offline Termux installation."""

from __future__ import annotations

import argparse
import hashlib
import tarfile
import tempfile
from pathlib import Path


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def assemble(source: Path, destination: Path) -> Path:
    binary = source / "localchat-portal-arm64"
    header = binary.open("rb").read(20) if binary.is_file() else b""
    if header[:4] != b"\x7fELF" or int.from_bytes(header[18:20], "little") != 183:
        raise ValueError(f"Missing ARM64 portal binary: {binary}")
    if destination.exists():
        raise FileExistsError(destination)
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="portal-", dir=destination.parent) as temporary:
        stage = Path(temporary) / "localchat-portal"
        payload = stage / "payload"
        payload.mkdir(parents=True)
        (payload / "localchat-portal").write_bytes(binary.read_bytes())
        for name in ("install.sh", "portal.sh"):
            script = Path(__file__).parent / "portal" / name
            (stage / name).write_bytes(script.read_bytes().replace(b"\r\n", b"\n"))
        checksums = [
            f"{digest(path)}  {path.relative_to(stage).as_posix()}"
            for path in sorted(stage.rglob("*")) if path.is_file()
        ]
        (stage / "SHA256SUMS").write_text("\n".join(checksums) + "\n", encoding="ascii", newline="\n")
        with tarfile.open(destination, "w:gz") as archive:
            archive.add(stage, arcname="localchat-portal")
    return destination


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    print(assemble(args.source, args.destination))
