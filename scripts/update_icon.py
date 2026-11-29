"""
Usage:
    python scripts/update_icon.py path/to/your_icon.png
Automatically resizes any square PNG/JPG into all Android mipmap launcher icons.
"""
import os
import sys
from PIL import Image, ImageDraw

if len(sys.argv) < 2:
    print("Usage: python scripts/update_icon.py <image_path>")
    sys.exit(1)

src = Image.open(sys.argv[1]).convert("RGBA")
w, h = src.size
side = min(w, h)
left = (w - side) // 2
top = (h - side) // 2
src = src.crop((left, top, left + side, top + side))

sizes = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}

base_res = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res")

for folder, px in sizes.items():
    out_dir = os.path.join(base_res, folder)
    os.makedirs(out_dir, exist_ok=True)
    square = src.resize((px, px), Image.Resampling.LANCZOS)
    square.save(os.path.join(out_dir, "ic_launcher.png"))

    mask = Image.new("L", (px, px), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, px - 1, px - 1], fill=255)
    rounded = square.copy()
    rounded.putalpha(mask)
    rounded.save(os.path.join(out_dir, "ic_launcher_round.png"))

print("Updated all MyScreenChina launcher icons successfully!")
