import json
import shutil
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile
from catalog import build


class CatalogTest(unittest.TestCase):
    def test_packages(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            shutil.copy("market/catalog.json", root)
            for abi in ("arm64-v8a", "armeabi-v7a"):
                folder = root / "packages" / "music" / "1.0" / abi
                folder.mkdir(parents=True)
                with ZipFile(folder / "music.koreplugin", "w") as archive:
                    archive.writestr("plugin.json", json.dumps(dict(pluginId="music", pluginVersion="1.0", abis=[abi])))
            entries = {e["id"]: e for e in build(root)["entries"]}
            self.assertNotIn("demo", entries)
            self.assertEqual(2, len(entries["music"]["versions"]))
            shutil.copy(folder / "music.koreplugin", folder / "duplicate.koreplugin")
            with self.assertRaises(ValueError):
                build(root)
