"""Packs the shoot: single pictures as lossless WebP, series of pictures as visually lossless video. Usage: python3 film/pack.py IN OUT"""
import glob, os, re, subprocess, sys
from concurrent.futures import ProcessPoolExecutor
from PIL import Image
import imageio_ffmpeg
I, O = sys.argv[1], sys.argv[2]
FF = imageio_ffmpeg.get_ffmpeg_exe()
def still(p):
    try: Image.open(p).convert("RGB").save(os.path.join(O, os.path.basename(p)[:-4] + ".webp"), lossless=True, quality=60, method=3); return None
    except Exception as e: return f"{p}: {e}"
if __name__ == "__main__":
    os.makedirs(O, exist_ok=True)
    series = {}
    for p in sorted(glob.glob(I + "/*.png")):
        m = re.match(r"(drive|move|type)-(\d+)\.png$", os.path.basename(p))
        if m: series.setdefault(m[1], []).append(p)
    for k, ps in series.items():
        lst = os.path.join(I, k + ".txt")
        open(lst, "w").write("".join(f"file '{os.path.abspath(p)}'\nduration 0.0333333\n" for p in ps))
        r = subprocess.run([FF, "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", lst, "-fps_mode", "passthrough", "-c:v", "libx264", "-qp", "4", "-pix_fmt", "yuv444p", "-preset", "veryfast", os.path.join(O, k + ".mp4")], capture_output=True, text=True)
        print(k, len(ps), r.returncode, r.stderr[-300:])
    rest = [p for p in glob.glob(I + "/*.png") if p not in {x for v in series.values() for x in v}]
    with ProcessPoolExecutor(4) as ex: print([e for e in ex.map(still, rest) if e])
    print(len(rest), "stills", sum(os.path.getsize(os.path.join(O, f)) for f in os.listdir(O)) // 1000000, "MB")
