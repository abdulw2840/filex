"""Overviews of the pictures looks.sh took, several pages side by side, so not every picture has to be fetched to look at them.

sheets.py <folder with one folder of pictures per look> <folder for the overviews>
The pictures themselves become WebP on the way, half the size.
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw

shots, out = Path(sys.argv[1]), Path(sys.argv[2])
out.mkdir(parents=True, exist_ok=True)
for look in sorted(p for p in shots.iterdir() if p.is_dir()):
    pages = []
    for f in sorted(look.glob("*.jpg"), key=lambda f: int(f.name.split("-")[0])):
        try:
            picture = Image.open(f).convert("RGB")
        except OSError:
            print("cut off:", f)  # the emulator died while it was written
            f.unlink()
            continue
        picture.save(f.with_suffix(".webp"), quality=80, method=4)
        f.unlink()
        pages.append((f.stem, picture))
    if not pages:
        continue
    columns, width = (3, 620) if pages[0][1].width > pages[0][1].height else (7, 290)
    for n, start in enumerate(range(0, len(pages), columns), 1):
        row = [(name, p.resize((width, p.height * width // p.width), Image.LANCZOS)) for name, p in pages[start:start + columns]]
        sheet = Image.new("RGB", (columns * (width + 10) - 10, max(p.height for _, p in row) + 22), (128, 0, 128))
        pen = ImageDraw.Draw(sheet)
        for k, (name, p) in enumerate(row):
            sheet.paste(p, (k * (width + 10), 22))
            pen.text((k * (width + 10) + 4, 5), name, fill="white")
        sheet.save(out / f"{look.name}-{n:02d}.webp", quality=74, method=5)
    print(look.name, len(pages), "pictures")
