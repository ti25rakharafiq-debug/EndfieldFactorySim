#!/data/data/com.termux/files/usr/bin/bash
set -e

if [ ! -d ".git" ]; then
  FOUND=$(find "$HOME" /storage/emulated/0 -maxdepth 5 -name "AndroidManifest.xml" 2>/dev/null | head -n 1)
  if [ -n "$FOUND" ]; then
    ROOT=$(dirname "$FOUND")
    while [ "$ROOT" != "/" ] && [ ! -d "$ROOT/.git" ]; do
      ROOT=$(dirname "$ROOT")
    done
    cd "$ROOT"
  fi
fi

echo "Root proyek: $(pwd)"

# Deteksi folder res dan AndroidManifest.xml
if [ -d "android/src/main/res" ]; then
  RES_DIR="android/src/main/res"
elif [ -d "android/res" ]; then
  RES_DIR="android/res"
else
  RES_DIR="android/src/main/res"
  mkdir -p "$RES_DIR"
fi

if [ -f "android/src/main/AndroidManifest.xml" ]; then
  MANIFEST="android/src/main/AndroidManifest.xml"
elif [ -f "android/AndroidManifest.xml" ]; then
  MANIFEST="android/AndroidManifest.xml"
else
  MANIFEST=$(find . -maxdepth 4 -name "AndroidManifest.xml" | head -n 1)
fi

echo "Target RES_DIR : $RES_DIR"
echo "Target MANIFEST: $MANIFEST"

# Hapus icon bawaan robot Android lama agar tidak bentrok saat mergeResources
find "$RES_DIR" -type f \( \
  -name "ic_launcher.png" -o \
  -name "ic_launcher.webp" -o \
  -name "ic_launcher.xml" -o \
  -name "ic_launcher_round.png" -o \
  -name "ic_launcher_round.webp" -o \
  -name "ic_launcher_round.xml" -o \
  -name "ic_launcher_background.xml" -o \
  -name "ic_launcher_foreground.xml" \
\) -delete 2>/dev/null || true

mkdir -p "$RES_DIR/drawable"
mkdir -p "$RES_DIR/mipmap-anydpi-v26"

# 1. Background Vector (108x108dp): Dark Industrial Slate & Blueprint Grid
cat << 'EOF' > "$RES_DIR/drawable/ic_launcher_background.xml"
<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">

    <!-- Base dark industrial slate -->
    <path
        android:fillColor="#0E1621"
        android:pathData="M0,0H108V108H0Z" />

    <!-- Subtle diagonal architectural facets -->
    <path
        android:fillColor="#132030"
        android:pathData="M0,0H108V62L0,88Z" />
    <path
        android:fillColor="#18293D"
        android:pathData="M36,0H108V46L58,0Z" />

    <!-- Minimalist blueprint grid lines -->
    <path
        android:strokeColor="#22364F"
        android:strokeWidth="0.6"
        android:pathData="M24,0V108 M54,0V108 M84,0V108 M0,24H108 M0,54H108 M0,84H108" />

    <!-- Technical corner framing marks -->
    <path
        android:strokeColor="#2F4B6E"
        android:strokeWidth="1.0"
        android:pathData="M18,26V18H26 M82,18H90V26 M18,82V90H26 M82,90H90V82" />
</vector>
EOF

# 2. Foreground Vector (108x108dp): Modern Minimalist Factory + Industrial Gear
cat << 'EOF' > "$RES_DIR/drawable/ic_launcher_foreground.xml"
<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">

    <!-- Industrial Precision Gear (Top-Right behind factory, center 66,44) -->
    <path
        android:fillColor="#F59E0B"
        android:pathData="M79.1,41.0 L83.3,41.6 L83.3,46.4 L79.1,47.0 L77.3,51.3 L79.9,54.5 L76.5,57.9 L73.3,55.3 L69.0,57.1 L68.4,61.3 L63.6,61.3 L63.0,57.1 L58.7,55.3 L55.5,57.9 L52.1,54.5 L54.7,51.3 L52.9,47.0 L48.7,46.4 L48.7,41.6 L52.9,41.0 L54.7,36.7 L52.1,33.5 L55.5,30.1 L58.7,32.7 L63.0,30.9 L63.6,26.7 L68.4,26.7 L69.0,30.9 L73.3,32.7 L76.5,30.1 L79.9,33.5 L77.3,36.7 Z" />

    <!-- Inner dark bevel ring of gear -->
    <path
        android:fillColor="#B45309"
        android:pathData="M66,35.5 L72.0,38.0 L74.5,44.0 L72.0,50.0 L66,52.5 L60.0,50.0 L57.5,44.0 L60.0,38.0 Z" />

    <!-- Center axle cutout -->
    <path
        android:fillColor="#132030"
        android:pathData="M66,39.2 L69.4,40.6 L70.8,44.0 L69.4,47.4 L66,48.8 L62.6,47.4 L61.2,44.0 L62.6,40.6 Z" />

    <!-- Minimalist Geometric Steam Wisps -->
    <path
        android:fillColor="#94A3B8"
        android:pathData="M32.5,25.5 H38.5 V28.0 H32.5 Z M39.5,23.5 H45.0 V26.0 H39.5 Z" />

    <!-- Twin Smokestacks -->
    <path
        android:fillColor="#CBD5E1"
        android:pathData="M31.5,31.0 H36.0 V50.0 H31.5 Z M38.5,34.5 H43.0 V50.0 H38.5 Z" />

    <!-- Amber Hazard Stripes on Smokestacks -->
    <path
        android:fillColor="#F59E0B"
        android:pathData="M31.5,34.0 H36.0 V36.5 H31.5 Z M38.5,37.5 H43.0 V40.0 H38.5 Z" />

    <!-- Modern Sawtooth Factory Roof -->
    <path
        android:fillColor="#F8FAFC"
        android:pathData="M28.0,53.0 V44.5 L42.5,51.5 V44.5 L57.0,51.5 V44.5 L71.5,51.5 V53.0 Z" />

    <!-- Cyan Skylight Slits on Sawtooth Roof -->
    <path
        android:fillColor="#38BDF8"
        android:pathData="M29.5,46.8 L31.2,47.6 V51.5 H29.5 Z M44.0,46.8 L45.7,47.6 V51.5 H44.0 Z M58.5,46.8 L60.2,47.6 V51.5 H58.5 Z" />

    <!-- Main Factory Body (Left Lit Facade) -->
    <path
        android:fillColor="#E2E8F0"
        android:pathData="M28.0,53.0 H56.0 V74.0 H28.0 Z" />

    <!-- Right Wing Factory Body (Shaded Steel Facade) -->
    <path
        android:fillColor="#94A3B8"
        android:pathData="M56.0,53.0 H72.5 V74.0 H56.0 Z" />

    <!-- Horizontal Architectural Window Strip -->
    <path
        android:fillColor="#0F172A"
        android:pathData="M31.5,56.5 H52.5 V60.0 H31.5 Z M59.0,56.5 H69.5 V60.0 H59.0 Z" />
    <path
        android:fillColor="#38BDF8"
        android:pathData="M32.5,57.3 H43.0 V59.2 H32.5 Z M60.0,57.3 H68.5 V59.2 H60.0 Z" />
    <path
        android:fillColor="#F59E0B"
        android:pathData="M44.5,57.3 H51.5 V59.2 H44.5 Z" />

    <!-- Recessed Industrial Loading Bay Gate -->
    <path
        android:fillColor="#0F172A"
        android:pathData="M35.0,64.0 H49.0 V74.0 H35.0 Z" />
    <path
        android:fillColor="#334155"
        android:pathData="M36.5,65.5 H47.5 V67.2 H36.5 Z M36.5,68.8 H47.5 V70.5 H36.5 Z" />

    <!-- Right Wing Control Panel Accent -->
    <path
        android:fillColor="#1E293B"
        android:pathData="M59.5,63.5 H68.5 V70.0 H59.5 Z" />
    <path
        android:fillColor="#F59E0B"
        android:pathData="M61.0,65.2 H64.0 V67.2 H61.0 Z" />
    <path
        android:fillColor="#38BDF8"
        android:pathData="M65.2,65.2 H67.2 V67.2 H65.2 Z" />

    <!-- Ground Conveyor / Foundation Line -->
    <path
        android:fillColor="#334155"
        android:pathData="M24.5,74.0 H83.5 V77.5 H24.5 Z" />
    <path
        android:fillColor="#38BDF8"
        android:pathData="M27.0,75.0 H33.0 V76.5 H27.0 Z M49.0,75.0 H57.0 V76.5 H49.0 Z M73.0,75.0 H81.0 V76.5 H73.0 Z" />
</vector>
EOF

# 3. Adaptive Icon XML (Android 8.0+ / API 26+)
cat << 'EOF' > "$RES_DIR/mipmap-anydpi-v26/ic_launcher.xml"
<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
</adaptive-icon>
EOF

cat << 'EOF' > "$RES_DIR/mipmap-anydpi-v26/ic_launcher_round.xml"
<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
</adaptive-icon>
EOF

# 4. Generate fallback raster PNGs (mdpi..xxxhdpi) memakai Python stdlib (jika tersedia)
if command -v python3 >/dev/null 2>&1; then
python3 - "$RES_DIR" << 'PYEOF'
import sys, os, math, zlib, struct

res_dir = sys.argv[1]

def write_png(path, w, h, rgba_bytes):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    raw = bytearray()
    stride = w * 4
    for y in range(h):
        raw.append(0)
        raw.extend(rgba_bytes[y*stride:(y+1)*stride])
    def chunk(tag, data):
        return struct.pack("!I", len(data)) + tag + data + struct.pack("!I", zlib.crc32(tag + data) & 0xffffffff)
    ihdr = struct.pack("!IIBBBBB", w, h, 8, 6, 0, 0, 0)
    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(bytes(raw), 9)) + chunk(b"IEND", b"")
    with open(path, "wb") as f:
        f.write(png)

def render_icon(size, round_mask=False):
    buf = bytearray(size * size * 4)
    for py in range(size):
        for px in range(size):
            # Map pixel to 108x108 virtual space (zoom slightly 1.18x for legacy launcher)
            u = 54.0 + ((px + 0.5) / size - 0.5) * 90.0
            v = 54.0 + ((py + 0.5) / size - 0.5) * 90.0
            nx = (px + 0.5) / size - 0.5
            ny = (py + 0.5) / size - 0.5

            # Rounded-square or circle mask
            alpha = 255
            if round_mask:
                dist = math.hypot(nx, ny)
                if dist > 0.48:
                    alpha = 0
                elif dist > 0.465:
                    alpha = int(255 * (0.48 - dist) / 0.015)
            else:
                ax, ay = abs(nx), abs(ny)
                r = 0.14
                lim = 0.46 - r
                dx = max(ax - lim, 0.0)
                dy = max(ay - lim, 0.0)
                sd = math.hypot(dx, dy) - r
                if sd > 0.015:
                    alpha = 0
                elif sd > 0.0:
                    alpha = int(255 * (0.015 - sd) / 0.015)

            if alpha <= 0:
                continue

            # Background color
            r, g, b = (19, 32, 48) if (v < 88.0 - 0.24 * u) else (14, 22, 33)
            if abs((u - 24.0) % 30.0) < 0.45 or abs((v - 24.0) % 30.0) < 0.45:
                r, g, b = (34, 54, 79)

            # Gear centered at (66, 44)
            gd = math.hypot(u - 66.0, v - 44.0)
            ang = (math.atan2(v - 44.0, u - 66.0) + math.pi) % (math.pi / 4.0)
            tooth = abs(ang - math.pi / 8.0) < 0.16
            outer_r = 17.5 if tooth else 13.5
            if 4.8 <= gd <= outer_r:
                if gd <= 8.5:
                    r, g, b = (180, 83, 9)
                else:
                    r, g, b = (245, 158, 11)

            # Smokestacks
            if (31.5 <= u <= 36.0 and 31.0 <= v <= 53.0) or (38.5 <= u <= 43.0 and 34.5 <= v <= 53.0):
                r, g, b = (203, 213, 225)
                if (31.5 <= u <= 36.0 and 34.0 <= v <= 36.5) or (38.5 <= u <= 43.0 and 37.5 <= v <= 40.0):
                    r, g, b = (245, 158, 11)

            # Sawtooth roof
            for bx in (28.0, 42.5, 57.0):
                if bx <= u <= bx + 14.5:
                    top_y = 44.5 + (u - bx) * (7.0 / 14.5)
                    if top_y <= v <= 53.0:
                        r, g, b = (56, 189, 248) if (u - bx) < 3.2 else (248, 250, 252)

            # Factory walls
            if 28.0 <= u <= 56.0 and 53.0 <= v <= 74.0:
                r, g, b = (226, 232, 240)
            elif 56.0 < u <= 72.5 and 53.0 <= v <= 74.0:
                r, g, b = (148, 163, 184)

            # Windows & gate
            if (31.5 <= u <= 52.5 and 56.5 <= v <= 60.0) or (59.0 <= u <= 69.5 and 56.5 <= v <= 60.0):
                r, g, b = (56, 189, 248) if u < 44.0 or u > 58.0 else (245, 158, 11)
            if 35.0 <= u <= 49.0 and 64.0 <= v <= 74.0:
                r, g, b = (15, 23, 42)
            if 24.5 <= u <= 83.5 and 74.0 <= v <= 77.5:
                r, g, b = (51, 65, 85)

            idx = (py * size + px) * 4
            buf[idx] = r
            buf[idx + 1] = g
            buf[idx + 2] = b
            buf[idx + 3] = alpha
    return buf

densities = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}
for folder, sz in densities.items():
    write_png(os.path.join(res_dir, folder, "ic_launcher.png"), sz, sz, render_icon(sz, False))
    write_png(os.path.join(res_dir, folder, "ic_launcher_round.png"), sz, sz, render_icon(sz, True))
print("PNG multi-DPI fallback selesai dibuat.")
PYEOF
fi

# 5. Pastikan AndroidManifest.xml memakai @mipmap/ic_launcher dan @mipmap/ic_launcher_round
if [ -n "$MANIFEST" ] && [ -f "$MANIFEST" ]; then
  if grep -q 'android:icon=' "$MANIFEST"; then
    sed -i 's|android:icon="[^"]*"|android:icon="@mipmap/ic_launcher"|g' "$MANIFEST"
  else
    sed -i 's|<application|<application android:icon="@mipmap/ic_launcher"|' "$MANIFEST"
  fi
  if grep -q 'android:roundIcon=' "$MANIFEST"; then
    sed -i 's|android:roundIcon="[^"]*"|android:roundIcon="@mipmap/ic_launcher_round"|g' "$MANIFEST"
  else
    sed -i 's|<application|<application android:roundIcon="@mipmap/ic_launcher_round"|' "$MANIFEST"
  fi
fi

git status -s
git add -A
git commit -m "feat(ui): pasang vector adaptive app icon pabrik & gerigi industrial"
git push origin main
