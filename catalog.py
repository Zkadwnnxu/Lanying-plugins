"""Build the catalog from reviewed, signed Lanying packages."""
import argparse
import base64
import hashlib
import json
import re
import shutil
from datetime import datetime, timezone
from pathlib import Path
from zipfile import ZipFile

from cryptography import x509
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import padding


SIGNER = "821741e5e9ea180722881630287966eb6adf760664333aaa80db19aa723ceca9"
ABIS = ("arm64-v8a", "armeabi-v7a")


def verified_manifest(archive):
    if sorted(archive.namelist()) != ["payload.kpg", "plugin.json", "plugin.sig"]:
        raise ValueError("Unexpected package contents")
    raw = archive.read("plugin.json")
    manifest = json.loads(raw)
    encoded = base64.b64decode(manifest["signingCertificate"], validate=True)
    if hashlib.sha256(encoded).hexdigest() != SIGNER or manifest["signerSha256"] != SIGNER:
        raise ValueError("Unexpected signing certificate")
    cert = x509.load_der_x509_certificate(encoded)
    cert.public_key().verify(archive.read("plugin.sig"), raw, padding.PKCS1v15(), hashes.SHA256())
    if manifest["applicationId"] != "io.lanying.player" or manifest["variant"] != "universal" or manifest["schema"] != 2:
        raise ValueError("Unexpected host or schema")
    with archive.open("payload.kpg") as payload:
        if (archive.getinfo("payload.kpg").file_size != manifest["payload"]["size"]
                or hashlib.file_digest(payload, "sha256").hexdigest() != manifest["payload"]["sha256"]):
            raise ValueError("Incorrect payload digest")
    return manifest


def stage(root, plugin, folder):
    entries = json.loads((root / "catalog.json").read_text(encoding="utf-8"))["entries"]
    entry = next((e for e in entries if e["id"] == plugin and e["kind"] == "plugin"), None)
    if not entry or not re.fullmatch("[a-z][a-z0-9_-]{0,39}", plugin):
        raise ValueError("Unknown plugin")
    pending = []
    for abi in ABIS:
        src = folder / f"{plugin}-{abi}.koreplugin"
        with ZipFile(src) as archive:
            m = verified_manifest(archive)
        if m["pluginId"] != plugin or m["abis"] != [abi]:
            raise ValueError("Wrong plugin or ABI")
        version = m["pluginVersion"]
        if not re.fullmatch(r"[0-9]+(?:[.][0-9]+){2}", version):
            raise ValueError("Invalid version")
        # The TV and phone releases can advance independently.
        prior = [tuple(map(int, v["version"].split("."))) for v in entry["versions"] if v["abi"] == abi]
        current = tuple(map(int, version.split(".")))
        if prior and current < max(prior):
            raise ValueError("Version must not decrease")
        if prior and current == max(prior):
            continue
        dest = root / "packages" / plugin / version / abi / src.name
        if dest.exists():
            raise FileExistsError(dest)
        pending.append((src, dest))
    if not pending:
        raise ValueError("Version must increase")
    created = []
    try:
        for src, dest in pending:
            dest.parent.mkdir(parents=True, exist_ok=True)
            with dest.open("xb") as out, src.open("rb") as data:
                created.append(dest)
                shutil.copyfileobj(data, out)
        return build(root)
    except Exception:
        for dest in created:
            dest.unlink()
        raise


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
            manifest = verified_manifest(archive)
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
        if identity in seen or path != root.joinpath("packages", *identity, f"{key}-{abi}.koreplugin"):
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
        temp = target.with_suffix(".tmp")
        temp.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        temp.replace(target)
    return data


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--stage", nargs=2, metavar=("PLUGIN", "DIRECTORY"))
    args = parser.parse_args()
    root = Path(__file__).parent / "market"
    data = stage(root, args.stage[0], Path(args.stage[1])) if args.stage else build(root)
    print(sum(len(e["versions"]) for e in data["entries"]), "packages")
