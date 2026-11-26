import hashlib
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "worker"))
from process import process, renditions


class Processing(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.source = self.root / "original.png"
        image = Image.new("RGB", (160, 128), (218, 218, 218))
        draw = ImageDraw.Draw(image)
        draw.rectangle((36, 24, 120, 101), fill=(38, 90, 115))
        draw.rectangle((56, 46, 62, 50), fill=(230, 30, 20))
        draw.rectangle((91, 64, 104, 72), fill=(231, 230, 218))
        draw.line((44, 82, 63, 84), fill=(14, 18, 19))
        image.save(self.source)

    def test_selected_tag_background_and_original(self):
        before = hashlib.sha256(self.source.read_bytes()).digest()
        white, alpha = renditions(self.source, [54, 44, 12, 10])
        self.assertEqual(white.getpixel((0, 0)), (255, 255, 255))
        self.assertEqual(alpha.getpixel((0, 0))[3], 0)
        self.assertNotEqual(white.getpixel((58, 48)), (230, 30, 20))
        self.assertEqual(white.getpixel((96, 68)), (231, 230, 218))
        self.assertEqual(white.getpixel((44, 82)), (14, 18, 19))
        self.assertEqual(hashlib.sha256(self.source.read_bytes()).digest(), before)
        with self.assertRaises(ValueError):
            renditions(self.source, [160, 0, 1, 1])

    def test_spin_sequences_and_zip(self):
        for count in (24, 36):
            with self.subTest(count=count):
                photos = [{"slot": slot, "path": str(self.source)} for slot in reversed(range(count))]
                output = self.root / f"spin{count}"
                process({"mode": f"spin{count}", "photos": photos}, output)
                with ZipFile(output / "product.zip") as archive:
                    self.assertIsNone(archive.testzip())
                    self.assertEqual(len(archive.namelist()), count * 3 + 3)
                    self.assertIn("viewer.html", archive.namelist())
                    self.assertNotIn("model.glb", archive.namelist())
                frames = subprocess.check_output(["ffprobe", "-v", "error", "-select_streams", "v:0",
                    "-count_frames", "-show_entries", "stream=nb_read_frames", "-of", "csv=p=0", output / "rotation.mp4"])
                self.assertEqual(int(frames), count)
                with Image.open(output / "rotation.gif") as result:
                    self.assertEqual(result.format, "GIF")
                with self.assertRaises(ValueError):
                    process({"mode": f"spin{count}", "photos": photos[1:]}, self.root / f"missing{count}")


if __name__ == "__main__":
    unittest.main()
