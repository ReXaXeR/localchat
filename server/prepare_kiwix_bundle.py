"""Package the pinned upstream ARM64 Kiwix Server for offline Termux installation."""

from __future__ import annotations

import argparse
import hashlib
import tarfile
import tempfile
from pathlib import Path

UPSTREAM_NAME = "kiwix-tools_linux-aarch64-3.8.2.tar.gz"
UPSTREAM_SHA256 = "a9898fc5363437327350db669bbc03dcc7ecfd498dae727d7184bebe77019514"
MEMBER_NAME = "kiwix-tools_linux-aarch64-3.8.2/kiwix-serve"


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def assemble(source: Path, destination: Path) -> Path:
    upstream = source / UPSTREAM_NAME
    if not upstream.is_file() or digest(upstream) != UPSTREAM_SHA256:
        raise ValueError(f"Missing or modified upstream Kiwix archive: {upstream}")
    if destination.exists():
        raise FileExistsError(destination)
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="kiwix-", dir=destination.parent) as temporary:
        stage = Path(temporary) / "kiwix-offline"
        payload = stage / "payload"
        payload.mkdir(parents=True)
        with tarfile.open(upstream, "r:gz") as archive:
            member = archive.getmember(MEMBER_NAME)
            stream = archive.extractfile(member)
            if stream is None:
                raise ValueError("Upstream archive has no kiwix-serve")
            binary = stream.read()
        if binary[:4] != b"\x7fELF" or int.from_bytes(binary[18:20], "little") != 183:
            raise ValueError("kiwix-serve is not an ARM64 ELF binary")
        (payload / "kiwix-serve").write_bytes(binary)
        for name in ("install.sh", "kiwix.sh"):
            source_script = Path(__file__).parent / "kiwix" / name
            (stage / name).write_bytes(source_script.read_bytes().replace(b"\r\n", b"\n"))
        checksums = [
            f"{digest(path)}  {path.relative_to(stage).as_posix()}"
            for path in sorted(stage.rglob("*")) if path.is_file()
        ]
        (stage / "SHA256SUMS").write_text("\n".join(checksums) + "\n", encoding="ascii", newline="\n")
        with tarfile.open(destination, "w:gz") as archive:
            archive.add(stage, arcname="kiwix-offline")
    return destination


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    print(assemble(args.source, args.destination))
