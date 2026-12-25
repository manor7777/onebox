"""Prints small JPEGs of a folder's PNGs as base64, so they can be read from a CI log where artifacts can't be reached."""
import base64, glob, io, os, sys
from PIL import Image

for f in sorted(glob.glob(os.path.join(sys.argv[1], "*.png"))):
    try:
        im = Image.open(f).convert("RGB")
        im.thumbnail((720, 1600))
        b = io.BytesIO()
        im.save(b, "JPEG", quality=85)
        print(f"=====BEGIN {os.path.basename(f)}=====")
        print(base64.b64encode(b.getvalue()).decode())
        print(f"=====END {os.path.basename(f)}=====")
    except Exception as e:
        print("skip", f, e)
