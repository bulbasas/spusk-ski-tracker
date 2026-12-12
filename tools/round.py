"""Cuts the pictures of a round watch to a circle, as the screen shows them.

    python tools/round.py <folder>

`adb exec-out screencap` gives the square frame buffer. The cut pictures go to <folder>/round.
"""
import pathlib
import sys

from PIL import Image, ImageDraw

folder = pathlib.Path(sys.argv[1])
out = folder / "round"
out.mkdir(exist_ok=True)
for path in sorted(folder.glob("*.png")):
    picture = Image.open(path).convert("RGBA")
    scale = 4  # a smooth edge
    mask = Image.new("L", (picture.width * scale, picture.height * scale), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, mask.width - 1, mask.height - 1), fill=255)
    picture.putalpha(mask.resize(picture.size, Image.LANCZOS))
    picture.save(out / path.name)
    print(path.name)
