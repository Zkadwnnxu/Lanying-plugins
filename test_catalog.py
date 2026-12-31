import json
import shutil
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile

from cryptography.exceptions import InvalidSignature
from catalog import ABIS, build, stage


class CatalogTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name)
        self.root = self.folder / "market"
        self.root.mkdir()
        data = json.loads(Path("market/catalog.json").read_text(encoding="utf-8"))
        for entry in data["entries"]:
            entry["versions"] = []
        (self.root / "catalog.json").write_text(json.dumps(data), encoding="utf-8")
        for abi in ABIS:
            name = f"music-{abi}.koreplugin"
            shutil.copy(Path("market/packages/music/1.0.0") / abi / name, self.folder)

    def test_packages(self):
        entries = {e["id"]: e for e in stage(self.root, "music", self.folder)["entries"]}
        self.assertNotIn("demo", entries)
        self.assertEqual(2, len(entries["music"]["versions"]))
        self.assertEqual(set(ABIS), {v["abi"] for v in entries["music"]["versions"]})
        with self.assertRaisesRegex(ValueError, "increase"):
            stage(self.root, "music", self.folder)
        package = next(self.root.rglob("*.koreplugin"))
        shutil.copy(package, package.with_name("duplicate.koreplugin"))
        with self.assertRaises(ValueError):
            build(self.root)

    def test_versions_advance_per_abi(self):
        def use(abi, version):
            name = f"music-{abi}.koreplugin"
            shutil.copy(Path("market/packages/music") / version / abi / name, self.folder)

        use(ABIS[0], "1.4.9")
        use(ABIS[1], "1.4.1")
        stage(self.root, "music", self.folder)
        use(ABIS[1], "1.4.8")
        data = stage(self.root, "music", self.folder)
        versions = next(e["versions"] for e in data["entries"] if e["id"] == "music")
        self.assertEqual({(ABIS[0], "1.4.9"), (ABIS[1], "1.4.1"), (ABIS[1], "1.4.8")},
                         {(v["abi"], v["version"]) for v in versions})
        with self.assertRaisesRegex(ValueError, "increase"):
            stage(self.root, "music", self.folder)
        use(ABIS[0], "1.4.8")
        with self.assertRaisesRegex(ValueError, "decrease"):
            stage(self.root, "music", self.folder)

    def test_tampering_and_partial_batches(self):
        path = self.folder / "music-armeabi-v7a.koreplugin"
        with ZipFile(path) as archive:
            files = {key: archive.read(key) for key in archive.namelist()}
        for field, error in [("payload.kpg", ValueError), ("plugin.sig", InvalidSignature),
                             ("plugin.json", InvalidSignature)]:
            with ZipFile(path, "w") as archive:
                for key, data in files.items():
                    archive.writestr(key, data + b" " if key == field else data)
            with self.assertRaises(error):
                stage(self.root, "music", self.folder)
            self.assertFalse(list(self.root.rglob("*.koreplugin")))
        path.unlink()
        with self.assertRaises(FileNotFoundError):
            stage(self.root, "music", self.folder)
        self.assertFalse(list(self.root.rglob("*.koreplugin")))
