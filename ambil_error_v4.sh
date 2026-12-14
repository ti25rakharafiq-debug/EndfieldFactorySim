#!/data/data/com.termux/files/usr/bin/bash
set -e

DOWNLOAD_DIR="/storage/emulated/0/Download"
if [ ! -w "$DOWNLOAD_DIR" ]; then
  termux-setup-storage || true
  sleep 2
fi

OUT_FILE="$DOWNLOAD_DIR/fix_build_v4.txt"

PROJECT_ROOT="."
if [ ! -d ".git" ]; then
  FOUND=$(find "$HOME" /storage/emulated/0 -maxdepth 5 -name "V4PbrWorldRenderer.kt" 2>/dev/null | head -n 1)
  if [ -n "$FOUND" ]; then
    PROJECT_ROOT=$(dirname "$FOUND")
    while [ "$PROJECT_ROOT" != "/" ] && [ ! -d "$PROJECT_ROOT/.git" ]; do
      PROJECT_ROOT=$(dirname "$PROJECT_ROOT")
    done
  fi
fi

cd "$PROJECT_ROOT"

cat << 'ERR_HEADER' > "$OUT_FILE"
COMPILER ERRORS TO FIX:
1. V4PbrWorldRenderer.kt:414:61 -> Unresolved reference: getYawOffsetDeg
2. V4PbrWorldRenderer.kt:498:37 -> Only safe (?.) or non-null asserted (!!.) calls are allowed on a nullable receiver of type ColorAttribute?
3. V4PbrWorldRenderer.kt:498:59 -> Only safe (?.) or non-null asserted (!!.) calls are allowed on a nullable receiver of type ColorAttribute?
ERR_HEADER

for fname in "V4AssetManager.kt" "V4PbrWorldRenderer.kt"; do
  found=$(find . -path "./.git" -prune -o -path "./build" -prune -o -name "$fname" -print | head -n 1)
  if [ -n "$found" ]; then
    printf "\n================================================================================\nFILE_PATH: %s\n================================================================================\n" "$found" >> "$OUT_FILE"
    cat "$found" >> "$OUT_FILE"
  else
    echo "PERINGATAN: $fname tidak ditemukan di $(pwd)"
  fi
done

echo ""
echo "BERHASIL! File tersimpan di: $OUT_FILE"
ls -lh "$OUT_FILE"
