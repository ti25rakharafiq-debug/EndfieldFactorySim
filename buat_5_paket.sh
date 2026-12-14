#!/data/data/com.termux/files/usr/bin/bash
set -e

DOWNLOAD_DIR="/storage/emulated/0/Download"
if [ ! -w "$DOWNLOAD_DIR" ]; then
  termux-setup-storage || true
  sleep 2
fi

OUT="$DOWNLOAD_DIR/paket_claude"
rm -rf "$OUT"
mkdir -p "$OUT"

PROJECT_ROOT="."
if [ ! -d ".git" ]; then
  FOUND_CONTRACT=$(find "$HOME" /storage/emulated/0 -maxdepth 5 -name "Contract.kt" 2>/dev/null | head -n 1)
  if [ -n "$FOUND_CONTRACT" ]; then
    PROJECT_ROOT=$(dirname "$FOUND_CONTRACT")
    while [ "$PROJECT_ROOT" != "/" ] && [ ! -d "$PROJECT_ROOT/.git" ]; do
      PROJECT_ROOT=$(dirname "$PROJECT_ROOT")
    done
  fi
fi

cd "$PROJECT_ROOT"
echo "Root proyek: $(pwd)"

dump_files() {
  local target="$1"
  shift
  for fname in "$@"; do
    found=$(find . -path "./.git" -prune -o -path "./build" -prune -o -name "$fname" -print | head -n 1)
    if [ -n "$found" ]; then
      printf "\n================================================================================\nFILE_PATH: %s\n================================================================================\n" "$found" >> "$target"
      cat "$found" >> "$target"
    else
      echo "PERINGATAN: $fname tidak ditemukan"
    fi
  done
}

# ==============================================================================
# AKUN 1
# ==============================================================================
cat << 'PROMPT_1' > "$OUT/akun_1.txt"
ROLE & OBJECTIVE:
Anda adalah Principal Kotlin Simulation & Game Systems Architect untuk game simulasi pabrik 3D isometrik LibGDX (Android).
Tugas eksklusif Anda adalah mengkalibrasi ulang skala waktu dasar simulasi menjadi 2.2x lebih tenang (faktor kecepatan 0.45x) agar aliran item di conveyor dan proses mesin nyaman dilihat mata tanpa merusak rasio keseimbangan produksi, serta mencegah double-scaling pada loop simulasi.

EXCLUSIVE FILE SCOPE (JANGAN SENTUH FILE LAIN):
1. Contract.kt
2. RecipeRegistry.kt
3. SimulationEngine.kt

TECHNICAL SPECIFICATIONS:
1. Contract.kt (enum class MachineType & CheatFlags):
   - Ubah baseCycleSec menjadi proporsional 2.2x lebih lambat:
     CONVEYOR = 1.47f, FAST_CONVEYOR = 0.69f, SPLITTER = 1.47f, MERGER = 1.47f, UNDERGROUND_BELT = 1.47f, STORAGE_IN = 2.2f, STORAGE_OUT = 2.2f, CRUSHER = 4.4f, SMELTER = 8.8f, MOLDING_MACHINE = 6.6f, CHEMICAL_MIXER = 7.7f, ASSEMBLER = 11.0f, PACKAGING_MACHINE = 6.6f, QC_STATION = 3.3f, INCINERATOR = 2.2f.
   - Pastikan CheatFlags.simSpeedMultiplier bertipe var simSpeedMultiplier: Float = 1.0f sebagai default normal.

2. RecipeRegistry.kt:
   - Kalibrasi seluruh standardCycleTimeSec menjadi 2.2x dari nilai semula:
     crush_ore = 4.4f, smelt_steel = 8.8f, smelt_wafer = 8.8f, mold_resin = 6.6f, mix_solvent = 7.7f, assemble_circuit = 11.0f, assemble_servo = 13.2f, assemble_battery = 12.1f, assemble_core = 17.6f, pack_crate = 6.6f.
   - Jangan ubah ID resep maupun komposisi input/output material.

3. SimulationEngine.kt:
   - Audit update/step simulasi. Pastikan SimulationEngine TIDAK mengalikan ulang dt atau slice dengan CheatFlags.simSpeedMultiplier (karena FactoryGameMain dan LogisticsManager sudah menanganinya). Hapus perkalian ganda jika ada.

OUTPUT & TERMUX RULES (WAJIB):
- Output HANYA satu blok kode bash siap-paste di Termux, tanpa teks penjelasan apa pun.
- Tulis ulang SELURUH ISI FILE secara utuh 100% dari baris pertama sampai terakhir (dilarang memakai komentar pemotong seperti // ... existing code ...).
- Setiap file wajib ditulis menggunakan heredoc single-quoted persis seperti contoh berikut:
cat << 'EOF' > path/ke/File.kt
(isi file lengkap)
EOF
- DILARANG menjalankan git add, git commit, atau git push. Biarkan perubahan di working tree lokal.
PROMPT_1
dump_files "$OUT/akun_1.txt" "Contract.kt" "RecipeRegistry.kt" "SimulationEngine.kt"

# ==============================================================================
# AKUN 2
# ==============================================================================
cat << 'PROMPT_2' > "$OUT/akun_2.txt"
ROLE & OBJECTIVE:
Anda adalah Principal Kotlin Logistics & Grid Graph Engineer untuk game simulasi pabrik 3D isometrik.
Tugas eksklusif Anda adalah mengkalibrasi kecepatan sabuk logistik, menghapus bug teleportasi instan 0.0 detik pada UNDERGROUND_BELT, memperbaiki bug salah sambung (chain-pairing) saat dua pasang UNDERGROUND_BELT diletakkan berurutan, dan menyediakan helper publik untuk layer renderer.

EXCLUSIVE FILE SCOPE (JANGAN SENTUH FILE LAIN):
1. LogisticsNode.kt
2. LogisticsManager.kt
3. FactoryGrid.kt

TECHNICAL SPECIFICATIONS & API CONTRACT:
1. LogisticsManager.kt:
   - Ubah konstanta BELT_SPEED = 0.68f dan FAST_SPEED = 1.45f (TUNNEL_RANGE = 4 tetap).
   - Hapus teleportasi instan pada UNDERGROUND_BELT: saat item di pintu masuk (entrance) mencapai progress >= 1f, tahan item di buffer transit internal pada LogisticsNode selama totalSec = distance.toFloat() / speedOf(entrance.type). Kurangi remainingSec setiap tick, dan ketika remainingSec <= 0f serta pintu keluar siap menerima (canAccept()), pindahkan item ke pintu keluar dengan progress = 0f.
   - Perbaiki bug pairing berantai pada findTunnelExit(): pastikan jika ada Entrance1 -> Exit1 diikuti Entrance2 -> Exit2 dalam jarak <= 4 petak dengan arah facing yang sama, Exit1 TIDAK pernah dianggap sebagai entrance yang terhubung ke Entrance2.
   - Wajib sediakan fungsi publik berikut di LogisticsManager untuk dipanggil renderer Akun 3 dan Akun 4:
     * fun isTunnelExit(node: LogisticsNode): Boolean
     * fun findPairedTunnelNode(node: LogisticsNode): LogisticsNode?
     * fun resolveIncomingDirection(node: LogisticsNode): Direction?

2. LogisticsNode.kt & FactoryGrid.kt:
   - Tambahkan struktur data buffer transit terowongan di LogisticsNode tanpa merusak kompatibilitas save/load di FactoryGrid.kt.

OUTPUT & TERMUX RULES (WAJIB):
- Output HANYA satu blok kode bash siap-paste di Termux, tanpa teks penjelasan apa pun.
- Tulis ulang SELURUH ISI FILE secara utuh 100% dari baris pertama sampai terakhir (dilarang meringkas kode).
- Setiap file wajib ditulis menggunakan heredoc single-quoted:
cat << 'EOF' > path/ke/File.kt
(isi file lengkap)
EOF
- DILARANG menjalankan git add, git commit, atau git push. Biarkan perubahan di working tree lokal.
PROMPT_2
dump_files "$OUT/akun_2.txt" "LogisticsNode.kt" "LogisticsManager.kt" "FactoryGrid.kt"

# ==============================================================================
# AKUN 3
# ==============================================================================
cat << 'PROMPT_3' > "$OUT/akun_3.txt"
ROLE & OBJECTIVE:
Anda adalah Principal LibGDX 3D Graphics & GLTF Asset Pipeline Engineer.
Tugas eksklusif Anda adalah menyelaraskan orientasi sumbu dan pivot seluruh model .glb V4 terhadap koordinat dunia game, memperbaiki rotasi tudung pintu keluar UNDERGROUND_BELT, dan menghaluskan lintasan item saat berbelok 90 derajat.

EXCLUSIVE FILE SCOPE (JANGAN SENTUH FILE LAIN):
1. V4AssetManager.kt
2. FactoryWorldRenderer.kt

TECHNICAL SPECIFICATIONS & API CONTRACT:
1. Konvensi Arah Dunia:
   - NORTH = (0, -1) = -Z (yaw 90f)
   - EAST  = (1, 0)  = +X (yaw 0f)
   - SOUTH = (0, 1)  = +Z (yaw -90f)
   - WEST  = (-1, 0) = -X (yaw 180f)

2. V4AssetManager.kt:
   - Aset conveyor.glb, fast_conveyor.glb, splitter.glb, merger.glb, underground_belt.glb, molding_machine.glb, dan qc_station.glb memiliki sumbu memanjang di Z (-0.46..0.46), bukan X (-0.34..0.34), sehingga melintang 90 derajat terhadap arah aliran.
   - Aset chemical_mixer.glb, power_generator.glb, power_pole.glb, dan substation.glb memiliki pivot X/Z melenceng atau melayang di atas Y > 0.2f.
   - Sediakan fungsi publik di V4AssetManager (dipakai juga oleh Akun 4):
     * fun getYawOffsetDeg(type: MachineType): Float (mengembalikan +90f atau -90f sesuai koreksi sumbu model GLB agar menghadap +X saat yaw=0f)
     * fun normalizeLoadedModel(type: MachineType, model: Model) (memusatkan bounds X/Z ke 0 dan menurunkan dasar minY agar menapak tepat di Y=0f).

3. FactoryWorldRenderer.kt:
   - Haluskan pergerakan dan rotasi item saat berbelok 90 derajat pada rentang progress in 0.25f..0.75f (ganti lompatan sudut mendadak di progress == 0.5f dengan interpolasi kurva halus).
   - Gunakan logisticsManager.isTunnelExit(node) (dari Akun 2) dan putar tudung UNDERGROUND_BELT sebesar +180f derajat saat menjadi pintu keluar agar mulut terowongan menghadap jalur keluar.

OUTPUT & TERMUX RULES (WAJIB):
- Output HANYA satu blok kode bash siap-paste di Termux, tanpa teks penjelasan apa pun.
- Tulis ulang SELURUH ISI FILE secara utuh 100% dari baris pertama sampai terakhir (dilarang meringkas kode).
- Setiap file wajib ditulis menggunakan heredoc single-quoted:
cat << 'EOF' > path/ke/File.kt
(isi file lengkap)
EOF
- DILARANG menjalankan git add, git commit, atau git push. Biarkan perubahan di working tree lokal.
PROMPT_3
dump_files "$OUT/akun_3.txt" "V4AssetManager.kt" "FactoryWorldRenderer.kt"

# ==============================================================================
# AKUN 4
# ==============================================================================
cat << 'PROMPT_4' > "$OUT/akun_4.txt"
ROLE & OBJECTIVE:
Anda adalah Principal LibGDX PBR Shader, Material & Procedural Animation Engineer.
Seluruh file .glb di proyek ini memiliki animations=[] dan mesh tunggal (kecuali worker_robot.glb yang memiliki node sendi joint_1 sampai joint_6). Tugas eksklusif Anda adalah menghidupkan kembali seluruh animasi visual pada V4PbrWorldRenderer.kt dan MachineEntity.kt.

EXCLUSIVE FILE SCOPE (JANGAN SENTUH FILE LAIN):
1. V4PbrWorldRenderer.kt
2. MachineEntity.kt

TECHNICAL SPECIFICATIONS:
1. Sinkronisasi Orientasi & Pintu Keluar Tunnel (V4PbrWorldRenderer.kt):
   - Terapkan V4AssetManager.getYawOffsetDeg(type) (dari Akun 3) pada seluruh model mesin dan jalur logistik V4 agar sejajar 100% dengan arah aliran item.
   - Gunakan logisticsManager.isTunnelExit(node) (dari Akun 2) untuk memutar model underground_belt.glb sebesar +180f derajat saat menjadi pintu keluar.

2. Animasi Sabuk Conveyor, Splitter, Merger, & Underground Belt:
   - Gerakkan permukaan sabuk menggunakan UV Texture Scrolling (TextureAttribute.offsetU / offsetV dengan TextureWrap.Repeat) pada material 'rubber' secara proporsional terhadap kecepatan sabuk (BELT_SPEED = 0.68f, FAST_SPEED = 1.45f) dan CheatFlags.simSpeedMultiplier. Hentikan pergeseran UV jika node.isJammed == true.
   - Animasikan denyut intensitas emissive pada material 'glow_amber', 'glow_green', dan 'glow_red'.

3. Animasi Mesin Aktif (machine.isCrafting == true):
   - Pastikan setiap mesin memiliki status animasi independen (mesin yang mati daya tidak ikut bergerak).
   - Saat machine.isCrafting == true && machine.isPowered == true, berikan gerakan mekanis ritmis berbasis craftProgressSec + modulasi pendar material emissive ('glow_amber', 'glow_blue', 'screen').

4. Animasi Worker Robot (worker_robot.glb):
   - Akses node joint_1 hingga joint_6 pada instance worker_robot.glb dan putar secara ritmis (lalu panggil calculateTransforms()) saat mesin di dekat stasiun kerjanya berstatus isCrafting == true.

5. Animasi Bahan & Barang:
   - Turunkan elevasi Y item secara mulus saat masuk ke pintu masuk UNDERGROUND_BELT (progress > 0.5f) dan naikkan dari bawah lantai saat keluar dari pintu keluar (progress < 0.5f).
   - Gunakan interpolasi belokan halus pada progress in 0.25f..0.75f.
   - Render objek bahan/produk (machine.processingMaterial) di atas meja kerja terbuka (ASSEMBLER, QC_STATION, PACKAGING_MACHINE) saat machine.isCrafting == true.
   - Gambar garis busur koneksi bawah tanah saat UNDERGROUND_BELT dipilih atau di-hover menggunakan logisticsManager.findPairedTunnelNode(node).

OUTPUT & TERMUX RULES (WAJIB):
- Output HANYA satu blok kode bash siap-paste di Termux, tanpa teks penjelasan apa pun.
- Tulis ulang SELURUH ISI FILE secara utuh 100% dari baris pertama sampai terakhir (dilarang meringkas kode).
- Setiap file wajib ditulis menggunakan heredoc single-quoted:
cat << 'EOF' > path/ke/File.kt
(isi file lengkap)
EOF
- DILARANG menjalankan git add, git commit, atau git push. Biarkan perubahan di working tree lokal.
PROMPT_4
dump_files "$OUT/akun_4.txt" "V4PbrWorldRenderer.kt" "MachineEntity.kt"

# ==============================================================================
# AKUN 5
# ==============================================================================
cat << 'PROMPT_5' > "$OUT/akun_5.txt"
ROLE & OBJECTIVE:
Anda adalah Principal Android LibGDX UI/UX & Release Integration Engineer.
Tugas eksklusif Anda adalah menambahkan tombol/kontrol pengali kecepatan simulasi pada antarmuka HUD V4 (0.0x Pause, 0.5x, 1.0x Normal, 1.5x, 2.0x, 3.0x), memverifikasi kestabilan loop utama di FactoryGameMain.kt, dan menjalankan git commit + git push final ke branch main setelah perubahan Akun 1-4 terpasang.

EXCLUSIVE FILE SCOPE (JANGAN SENTUH FILE LAIN):
Hanya file yang dilampirkan di bawah ini (FactoryGameMain.kt dan file UI *Hud*.kt / *Menu*.kt / *Panel*.kt).

TECHNICAL SPECIFICATIONS:
1. Kontrol Kecepatan Simulasi di HUD V4:
   - Tambahkan tombol kontrol kecepatan simulasi yang mudah diakses pada HUD taktis V4 (dan/atau mod menu).
   - Siklus preset kecepatan: listOf(0.0f, 0.5f, 1.0f, 1.5f, 2.0f, 3.0f) dengan tampilan label aktif di layar (misal PAUSE 0.0x, 0.5x, 1.0x, 1.5x, 2.0x, 3.0x) yang langsung mengubah CheatFlags.simSpeedMultiplier.

2. Verifikasi Loop Simulasi (FactoryGameMain.kt):
   - Pastikan saat CheatFlags.simSpeedMultiplier == 0.0f (Pause), sub-step simulasi dilewati dengan aman tanpa error pembagian nol (0f) pada FIXED_STEP / speed.

3. Finalisasi Git Release (WAJIB DI PALING AKHIR SKRIP BASH):
   - Karena Akun 5 adalah tahap terakhir setelah Akun 1, 2, 3, dan 4 selesai dijalankan, jalankan git add, git commit, dan git push origin main di baris paling akhir skrip bash.

OUTPUT & TERMUX RULES (WAJIB):
- Output HANYA satu blok kode bash siap-paste di Termux, tanpa teks penjelasan apa pun.
- Tulis ulang SELURUH ISI FILE secara utuh 100% dari baris pertama sampai terakhir (dilarang meringkas kode).
- Setiap file wajib ditulis menggunakan heredoc single-quoted:
cat << 'EOF' > path/ke/File.kt
(isi file lengkap)
EOF
- Di baris paling akhir skrip bash, WAJIB jalankan:
git status -s
git add -A
git commit -m "fix(sim,v4): kalibrasi kecepatan 0.45x, orientasi GLB & tunnel, animasi V4, dan kontrol speed HUD"
git push origin main
PROMPT_5
dump_files "$OUT/akun_5.txt" "FactoryGameMain.kt"
for ui_file in $(find . -path "./.git" -prune -o -path "./build" -prune -o \( -name "*Hud*.kt" -o -name "*Menu*.kt" -o -name "*Panel*.kt" \) -print); do
  printf "\n================================================================================\nFILE_PATH: %s\n================================================================================\n" "$ui_file" >> "$OUT/akun_5.txt"
  cat "$ui_file" >> "$OUT/akun_5.txt"
done

echo ""
echo "SUKSES! File tersimpan di: /storage/emulated/0/Download/paket_claude/"
ls -lh "$OUT"/akun_*.txt
