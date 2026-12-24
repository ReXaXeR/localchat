"""Package the local ARM64 HTTP server for pinned SkyMap v1.3.1 assets."""

from __future__ import annotations

import argparse
import hashlib
import tarfile
import tempfile
from pathlib import Path

SKYMAP_ZIP = "skymap-v1.3.1-dist.zip"
SKYMAP_SHA256 = "cd83d2e891d94869e99b4165f9322ccabac77f52959c7e4267349fe2120a3a8f"


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def assemble(source: Path, destination: Path) -> Path:
    upstream = source / SKYMAP_ZIP
    if not upstream.is_file() or digest(upstream) != SKYMAP_SHA256:
        raise ValueError(f"Missing or modified SkyMap release: {upstream}")
    binary = source / "stellarium-web-server-arm64"
    header = binary.open("rb").read(20) if binary.is_file() else b""
    if header[:4] != b"\x7fELF" or int.from_bytes(header[18:20], "little") != 183:
        raise ValueError(f"Missing ARM64 web server: {binary}")
    if destination.exists():
        raise FileExistsError(destination)
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="stellarium-kit-", dir=destination.parent) as temporary:
        stage = Path(temporary) / "stellarium-kit"
        payload = stage / "payload"
        payload.mkdir(parents=True)
        (payload / "stellarium-web-server").write_bytes(binary.read_bytes())
        for name in ("install.sh", "stellarium.sh"):
            script = Path(__file__).parent / "stellarium_web" / name
            (stage / name).write_bytes(script.read_bytes().replace(b"\r\n", b"\n"))
        for name in ("LICENSE-AGPL-3.0.txt", "SOURCES.txt"):
            (stage / name).write_bytes((Path(__file__).parent / "stellarium_web" / name).read_bytes())
        files = sorted(path for path in stage.rglob("*") if path.is_file())
        (stage / "SHA256SUMS").write_text(
            "\n".join(f"{digest(path)}  {path.relative_to(stage).as_posix()}" for path in files) + "\n",
            encoding="ascii", newline="\n",
        )
        with tarfile.open(destination, "w:gz") as archive:
            archive.add(stage, arcname="stellarium-kit")
    return destination


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    print(assemble(args.source, args.destination))
