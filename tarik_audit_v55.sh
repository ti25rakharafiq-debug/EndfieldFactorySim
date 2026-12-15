#!/data/data/com.termux/files/usr/bin/bash
set -e

DOWNLOAD_DIR="/storage/emulated/0/Download"
if [ ! -w "$DOWNLOAD_DIR" ]; then
  echo "Meminta izin akses penyimpanan internal HP..."
  termux-setup-storage || true
  sleep 2
fi

OUT_FILE="$DOWNLOAD_DIR/audit_v5_5_lengkap.txt"

PROJECT_ROOT="."
if [ ! -d ".git" ]; then
  FOUND=$(find "$HOME" /storage/emulated/0 -maxdepth 5 -name "Contract.kt" 2>/dev/null | head -n 1)
  if [ -n "$FOUND" ]; then
    PROJECT_ROOT=$(dirname "$FOUND")
    while [ "$PROJECT_ROOT" != "/" ] && [ ! -d "$PROJECT_ROOT/.git" ]; do
      PROJECT_ROOT=$(dirname "$PROJECT_ROOT")
    done
  fi
fi

cd "$PROJECT_ROOT"
echo "Root proyek terdeteksi: $(pwd)"

# 1. Tulis Konteks Lengkap & Permintaan User di Bagian Paling Atas File TXT
cat << 'CONTEXT_EOF' > "$OUT_FILE"
================================================================================
KONTEKS UTAMA & PERMINTAAN USER UNTUK AUDIT UPDATE V5.5
================================================================================
CATATAN PENTING UNTUK AI ANALYST:
Dokumen ini berisi seluruh source code, konfigurasi, UI, engine simulasi, dan
metadata aset 3D (.glb) dari proyek EndfieldFactorySim. Baca konteks permintaan
user di bawah ini terlebih dahulu sebelum menganalisis kode di bawahnya:

1. AUDIT CARA KERJA GAME & RESEP / KOMBINASI BAHAN:
   - User ingin mengetahui secara utuh bagaimana cara kerja game ini, alur
     gameplay dari hulu ke hilir, cara memilih bahan di Storage In, mesin apa
     saja yang dipakai untuk setiap bahan mentah maupun kombinasi bahan
     (misalnya karet, besi, kimia, kombinasi kimia + karet, kimia + besi,
     rakitan lanjutan, dll.), hingga masuk ke Storage Out.
   - Audit seluruh resep dan mesin yang terlibat: apakah kombinasi-kombinasi
     bahan tersebut sudah berjalan lancar atau masih ada bug logika, input/output
     macet, rasio tidak seimbang, atau kendala fisika / study motion / study time
     pada mesin-mesin yang menangani kombinasi bahan.

2. PERANCANGAN FITUR TUTORIAL INTERAKTIF (UNTUK UPDATE V5.5):
   - Saat game pertama kali diinstal/dibuka (first launch), langsung tampilkan
     tutorial interaktif langkah demi langkah.
   - Sediakan tombol "Lewati / Skip Tutorial" agar pemain yang sudah paham bisa
     langsung melewati tutorial.
   - Sediakan tombol "Lanjut / Next" untuk berpindah ke tahap berikutnya secara
     terstruktur, misalnya:
     * Langkah 1: Mengambil dan memasang Storage In.
     * Langkah 2: Memilih jenis bahan pada Storage In.
     * Langkah 3: Memasang Conveyor dari Storage In.
     * Langkah 4: Memasang mesin pemroses yang sesuai dengan bahan tersebut.
     * Langkah 5: Memasang Conveyor lanjutan dan mengarahkannya ke mesin
       berikutnya (jika kombinasi) atau langsung sampai ke Storage Out (end-to-end).
   - Tutorial harus mencakup panduan untuk setiap bahan dasar maupun kombinasi
     bahan (karena tiap bahan berbeda mesin tujuan dan arah jalurnya).
   - Setelah tutorial awal selesai atau di-skip, fitur tutorial TIDAK boleh hilang
     permanen: tempatkan tombol/ikon "Tutorial" di bagian menu pojok kanan atas
     yang hanya muncul/terbuka saat dipencet pemain, berisi pilihan panduan
     lengkap per bahan dan per kombinasi.

3. CATATAN TAMBAHAN (ANIMASI CONVEYOR):
   - User juga mencatat bahwa animasi sabuk conveyor di V4 masih belum terlihat
     bergerak nyata (hanya overlay panah di atasnya yang bergerak). Periksa
     penyebab teknis pada material/UV/shader GLB conveyor agar bisa sekalian
     dibereskan bila diperlukan.

================================================================================
STRUKTUR DIREKTORI PROYEK
================================================================================
CONTEXT_EOF

find . -path "./.git" -prune -o -path "./build" -prune -o -path "*/build" -prune -o -path "./.gradle" -prune -o -print | sort >> "$OUT_FILE"

# 2. Ekstrak Metadata JSON dari semua file .glb (Material, Node, Texture, Animasi)
if command -v python3 >/dev/null 2>&1; then
python3 - "$OUT_FILE" << 'PYEOF'
import sys, os, struct, json

out_file = sys.argv[1]
glb_files = []
for root, dirs, files in os.walk("."):
    dirs[:] = [d for d in dirs if d not in (".git", "build", ".gradle", ".idea")]
    for f in sorted(files):
        if f.lower().endswith(".glb"):
            glb_files.append(os.path.join(root, f))

with open(out_file, "a", encoding="utf-8") as out:
    out.write("\n================================================================================\n")
    out.write(f"METADATA ASET 3D GLB ({len(glb_files)} FILE)\n")
    out.write("================================================================================\n")
    for path in glb_files:
        try:
            with open(path, "rb") as f:
                magic, version, length = struct.unpack("<4sII", f.read(12))
                if magic != b"glTF":
                    continue
                chunk_len, chunk_type = struct.unpack("<II", f.read(8))
                if chunk_type == 0x4E4F534A:  # JSON
                    data = json.loads(f.read(chunk_len).decode("utf-8"))
                    summary = {
                        "materials": data.get("materials", []),
                        "textures": data.get("textures", []),
                        "images": data.get("images", []),
                        "animations": data.get("animations", []),
                        "nodes": data.get("nodes", []),
                        "meshes": [
                            {
                                "name": m.get("name"),
                                "primitives": [
                                    {
                                        "attributes": list(p.get("attributes", {}).keys()),
                                        "material": p.get("material")
                                    }
                                    for p in m.get("primitives", [])
                                ]
                            }
                            for m in data.get("meshes", [])
                        ]
                    }
                    out.write(f"\n--- GLB_METADATA: {path} ---\n")
                    out.write(json.dumps(summary, indent=2))
                    out.write("\n")
        except Exception as e:
            out.write(f"\n--- GLB_METADATA_ERROR: {path} -> {e} ---\n")
PYEOF
fi

# 3. Dump Seluruh Source Code, Konfigurasi, Shader, & Resource XML
FILE_COUNT=0
while IFS= read -r filepath; do
  printf "\n================================================================================\nFILE_PATH: %s\n================================================================================\n" "$filepath" >> "$OUT_FILE"
  cat "$filepath" >> "$OUT_FILE"
  printf "\n" >> "$OUT_FILE"
  FILE_COUNT=$((FILE_COUNT + 1))
done < <(find . \
  -path "./.git" -prune -o \
  -path "./build" -prune -o \
  -path "*/build" -prune -o \
  -path "./.gradle" -prune -o \
  -path "./.idea" -prune -o \
  -path "./gradle/wrapper" -prune -o \
  -type f \( \
    -name "*.kt" -o \
    -name "*.java" -o \
    -name "*.json" -o \
    -name "*.xml" -o \
    -name "*.gradle" -o \
    -name "*.kts" -o \
    -name "*.glsl" -o \
    -name "*.vert" -o \
    -name "*.frag" -o \
    -name "*.properties" \
  \) -print | sort)

echo ""
echo "=========================================="
echo "SELESAI! Total file kode/konfigurasi ditarik: $FILE_COUNT"
echo "Lokasi file : $OUT_FILE"
ls -lh "$OUT_FILE"
echo "=========================================="
