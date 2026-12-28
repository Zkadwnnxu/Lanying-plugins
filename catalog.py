"""Build the catalog from reviewed, signed Lanying packages."""
import hashlib
import json
import re
from datetime import datetime, timezone
from pathlib import Path
from zipfile import ZipFile


def build(root):
    target = root / "catalog.json"
    data = json.loads(target.read_text(encoding="utf-8"))
    entries = {entry["id"]: entry for entry in data["entries"]}
    if len(entries) != len(data["entries"]) or "demo" in entries:
        raise ValueError("Duplicate ID or calculator in catalog")
    releases = {key: [] for key in entries}
    seen = set()
    for path in sorted((root / "packages").rglob("*.koreplugin")):
        with ZipFile(path) as archive:
            manifest = json.loads(archive.read("plugin.json"))
            if manifest.get("applicationId") != "io.lanying.player" or not archive.read("plugin.sig"):
                raise ValueError(f"Unexpected host or missing signature: {path}")
            with archive.open("payload.kpg") as payload:
                if hashlib.file_digest(payload, "sha256").hexdigest() != manifest["payload"]["sha256"]:
                    raise ValueError(f"Incorrect payload digest: {path}")
            if not re.fullmatch("[0-9a-f]{64}", manifest["guardSha256"]):
                raise ValueError(f"Invalid guard digest: {path}")
            compatibility = manifest["compatibility"]
        key, version = manifest["pluginId"], manifest["pluginVersion"]
        abi, = manifest["abis"]
        if key not in entries or abi not in ("arm64-v8a", "armeabi-v7a"):
            raise ValueError(path)
        if not re.fullmatch(r"[0-9]+(?:\.[0-9]+){0,3}", version):
            raise ValueError(version)
        identity = key, version, abi
        if identity in seen or path.parent != root.joinpath("packages", *identity):
            raise ValueError(path)
        seen.add(identity)
        with path.open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        releases[key].append(dict(version=version, abi=abi, size=path.stat().st_size,
                                  sha256=digest, url="./" + path.relative_to(root).as_posix(),
                                  minSdk=26, guardSha256=manifest["guardSha256"],
                                  minHostApi=compatibility["hostApiMin"], maxHostApi=compatibility["hostApiMax"]))
    if any(entries[key]["versions"] != versions for key, versions in releases.items()):
        for key, versions in releases.items():
            entries[key]["versions"] = versions
        data["updatedAt"] = datetime.now(timezone.utc).isoformat(timespec="seconds")
        target.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return data


if __name__ == "__main__":
    print(sum(len(e["versions"]) for e in build(Path(__file__).parent / "market")["entries"]), "packages")
