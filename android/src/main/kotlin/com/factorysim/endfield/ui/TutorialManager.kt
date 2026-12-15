package com.factorysim.endfield.ui

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Preferences

/** Jenis simpul pada diagram alur visual; menentukan warna kotak di overlay. */
enum class TutorialNodeKind { ACTION, SOURCE, BELT, MACHINE, MATERIAL, POWER, OUTPUT, QUALITY }

/** Satu kotak pada diagram alur, misalnya [Gudang Masuk]. */
data class TutorialFlowNode(val label: String, val kind: TutorialNodeKind)

/** Satu baris diagram: kotak-kotak yang dihubungkan panah, dengan keterangan opsional di atasnya. */
data class TutorialFlowRow(val nodes: List<TutorialFlowNode>, val caption: String? = null)

/** Satu langkah (atau kartu resep) di dalam bab. */
data class TutorialStep(
    val title: String,
    val body: String,
    val flowRows: List<TutorialFlowRow>,
    val details: List<String> = emptyList(),
    val tip: String? = null
)

/** Satu bab kurikulum. [tabLabel] dipakai pada tab pemilih bab di mode panduan bebas. */
data class TutorialChapter(
    val id: Int,
    val tabLabel: String,
    val title: String,
    val steps: List<TutorialStep>
)

/**
 * Sumber tunggal kurikulum tutorial V5.5 dan status "sudah selesai" (disimpan di Preferences).
 * Kontrak publik object ini dikunci karena dipanggil oleh Akun 4.
 */
object TutorialManager {

    const val PREFS_NAME = "endfield_factory_prefs"
    const val KEY_TUTORIAL_DONE = "tutorial_v55_done"

    /** Cadangan bila Preferences tidak tersedia (misalnya Gdx.app belum siap). */
    @Volatile
    private var memoryCompleted = false

    private val cachedChapters: List<TutorialChapter> by lazy { buildChapters() }

    private fun prefsOrNull(): Preferences? =
        try {
            Gdx.app?.getPreferences(PREFS_NAME)
        } catch (t: Throwable) {
            null
        }

    fun isTutorialCompleted(): Boolean {
        val prefs = prefsOrNull() ?: return memoryCompleted
        return try {
            prefs.getBoolean(KEY_TUTORIAL_DONE, false)
        } catch (t: Throwable) {
            memoryCompleted
        }
    }

    fun markTutorialCompleted() {
        memoryCompleted = true
        try {
            val prefs = prefsOrNull() ?: return
            prefs.putBoolean(KEY_TUTORIAL_DONE, true)
            prefs.flush()
        } catch (t: Throwable) {
            // Status tetap tersimpan di memori untuk sesi ini.
        }
    }

    fun resetTutorial() {
        memoryCompleted = false
        try {
            val prefs = prefsOrNull() ?: return
            prefs.putBoolean(KEY_TUTORIAL_DONE, false)
            prefs.flush()
        } catch (t: Throwable) {
            // Abaikan: pemanggil hanya ingin status kembali ke "belum selesai".
        }
    }


    fun getChapters(): List<TutorialChapter> = cachedChapters

    // ================================================================ builders

    private fun nd(label: String, kind: TutorialNodeKind) = TutorialFlowNode(label, kind)

    private fun lane(caption: String?, vararg nodes: TutorialFlowNode) =
        TutorialFlowRow(nodes.toList(), caption)

    private fun buildChapters(): List<TutorialChapter> = listOf(chapter1(), chapter2(), chapter3())

    // ---------------------------------------------------------------- Bab 1

    private fun chapter1() = TutorialChapter(
        id = 1,
        tabLabel = "1. Dasar Hulu-Hilir",
        title = "Bab 1: Panduan Dasar Hulu ke Hilir",
        steps = listOf(
            TutorialStep(
                title = "Langkah 1 - Pasang Gudang Masuk (Storage In)",
                body = "Gudang Masuk adalah titik awal pabrik: ia mengeluarkan bahan mentah ke jalur di depannya. " +
                    "Pilih Gudang Masuk di toolbar Logistik bawah, tap kotak lahan kosong di grid, " +
                    "atur arah panah keluar dengan tombol Putar (Rotate), lalu tekan Bangun.",
                flowRows = listOf(
                    lane(
                        "Gambaran alur pabrik",
                        nd("Gudang Masuk", TutorialNodeKind.SOURCE),
                        nd("Konveyor", TutorialNodeKind.BELT),
                        nd("Mesin", TutorialNodeKind.MACHINE),
                        nd("Gudang Keluar", TutorialNodeKind.OUTPUT)
                    ),
                    lane(
                        "Cara memasang Gudang Masuk",
                        nd("Toolbar Logistik", TutorialNodeKind.ACTION),
                        nd("Tap Kotak Kosong", TutorialNodeKind.ACTION),
                        nd("Putar (Rotate)", TutorialNodeKind.ACTION),
                        nd("Bangun", TutorialNodeKind.ACTION)
                    )
                ),
                details = listOf(
                    "Konsumsi daya: 0 kW",
                    "Laju keluar: 1 item / 2,2 detik"
                )
            ),
            TutorialStep(
                title = "Langkah 2 - Pilih Bahan Mentah",
                body = "Tap bangunan Gudang Masuk yang sudah berdiri, tekan ikon Info (Info IE), " +
                    "lalu tekan tombol Ganti Bahan untuk memutar 4 pilihan bahan mentah Tier 1 secara berurutan.",
                flowRows = listOf(
                    lane(
                        "Cara mengganti bahan",
                        nd("Tap Gudang Masuk", TutorialNodeKind.ACTION),
                        nd("Ikon Info", TutorialNodeKind.ACTION),
                        nd("Ganti Bahan", TutorialNodeKind.ACTION)
                    ),
                    lane(
                        "Putaran 4 bahan mentah Tier 1",
                        nd("Bijih Mentah", TutorialNodeKind.MATERIAL),
                        nd("Silikon Mentah", TutorialNodeKind.MATERIAL),
                        nd("Polimer Mentah", TutorialNodeKind.MATERIAL),
                        nd("Batu Bara", TutorialNodeKind.MATERIAL)
                    )
                ),
                tip = "Satu Gudang Masuk mengeluarkan satu jenis bahan pada satu waktu. " +
                    "Bangun beberapa Gudang Masuk bila pabrik membutuhkan beberapa bahan sekaligus."
            ),
            TutorialStep(
                title = "Langkah 3 - Tarik Jalur Sabuk Konveyor",
                body = "Pilih Konveyor atau Konveyor Ekspres, lalu tahan dan geser jari (drag path) " +
                    "dari depan panah Gudang Masuk menuju lokasi mesin pemroses.",
                flowRows = listOf(
                    lane(
                        "Jalur bahan",
                        nd("Gudang Masuk", TutorialNodeKind.SOURCE),
                        nd("Konveyor", TutorialNodeKind.BELT),
                        nd("Mesin Pemroses", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Cara menarik jalur",
                        nd("Pilih Konveyor", TutorialNodeKind.ACTION),
                        nd("Tahan & Geser Jari", TutorialNodeKind.ACTION),
                        nd("Lepas di Mesin", TutorialNodeKind.ACTION)
                    )
                ),
                details = listOf(
                    "Konveyor: 0,68 kotak/dtk, 1 kW",
                    "Konveyor Ekspres: 1,45 kotak/dtk, 3 kW"
                )
            ),
            TutorialStep(
                title = "Langkah 4 - Pasang Mesin & Jaringan Listrik",
                body = "Bangun mesin pemroses yang sesuai dengan bahan, lalu pasang Generator Listrik atau Panel Surya " +
                    "beserta Tiang Listrik di dekatnya agar area mesin masuk cakupan daya.",
                flowRows = listOf(
                    lane(
                        "Mesin",
                        nd("Konveyor", TutorialNodeKind.BELT),
                        nd("Mesin Pemroses", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Daya",
                        nd("Generator Listrik / Panel Surya", TutorialNodeKind.POWER),
                        nd("Tiang Listrik", TutorialNodeKind.POWER),
                        nd("Area Mesin Terjangkau", TutorialNodeKind.POWER)
                    )
                ),
                details = listOf(
                    "Generator Listrik: 150 kW, radius 5 kotak",
                    "Panel Surya: 80 kW, radius 5 kotak"
                ),
                tip = "Mesin di luar cakupan daya berstatus Tanpa Daya (abu-abu) di inspektur."
            ),
            TutorialStep(
                title = "Langkah 5 - Alur Lanjutan ke Gudang Keluar (Storage Out)",
                body = "Sambungkan konveyor dari panah keluar mesin menuju mesin tahap berikutnya (untuk resep kombinasi) " +
                    "atau langsung masuk ke Gudang Keluar dari sisi mana pun untuk mencatat output pabrik (items/menit).",
                flowRows = listOf(
                    lane(
                        "Satu tahap",
                        nd("Mesin", TutorialNodeKind.MACHINE),
                        nd("Konveyor", TutorialNodeKind.BELT),
                        nd("Gudang Keluar", TutorialNodeKind.OUTPUT)
                    ),
                    lane(
                        "Resep kombinasi",
                        nd("Mesin Tahap 1", TutorialNodeKind.MACHINE),
                        nd("Konveyor", TutorialNodeKind.BELT),
                        nd("Mesin Tahap 2", TutorialNodeKind.MACHINE),
                        nd("Konveyor", TutorialNodeKind.BELT),
                        nd("Gudang Keluar", TutorialNodeKind.OUTPUT)
                    )
                )
            )
        )
    )

    // ---------------------------------------------------------------- Bab 2

    private fun chapter2() = TutorialChapter(
        id = 2,
        tabLabel = "2. Bahan Tunggal",
        title = "Bab 2: Panduan Bahan Dasar (Single-Input)",
        steps = listOf(
            TutorialStep(
                title = "Rute Bijih Mentah (RAW_ORE)",
                body = "Bijih Mentah dihancurkan menjadi Bijih Hancur, bahan baku utama peleburan baja (lihat Bab 3).",
                flowRows = listOf(
                    lane(
                        "Rute",
                        nd("Gudang Masuk [Bijih Mentah]", TutorialNodeKind.SOURCE),
                        nd("Konveyor", TutorialNodeKind.BELT),
                        nd("Penghancur", TutorialNodeKind.MACHINE),
                        nd("Bijih Hancur", TutorialNodeKind.MATERIAL)
                    )
                ),
                details = listOf(
                    "Penghancur: 30 kW, 4,4 dtk per siklus",
                    "Rasio: 1 Bijih Mentah -> 1 Bijih Hancur"
                )
            ),
            TutorialStep(
                title = "Rute Silikon (RAW_SILICON)",
                body = "Silikon Mentah dilebur menjadi Wafer Silikon. Peleburan memakai resep Batang Baja secara bawaan, " +
                    "jadi buka Info mesin lalu ubah resep ke Wafer Silikon (tombol Ganti Resep).",
                flowRows = listOf(
                    lane(
                        "Rute",
                        nd("Gudang Masuk [Silikon Mentah]", TutorialNodeKind.SOURCE),
                        nd("Konveyor", TutorialNodeKind.BELT),
                        nd("Peleburan", TutorialNodeKind.MACHINE),
                        nd("Wafer Silikon", TutorialNodeKind.MATERIAL),
                        nd("Gudang Keluar", TutorialNodeKind.OUTPUT)
                    )
                ),
                details = listOf(
                    "Peleburan: 60 kW, resep Wafer Silikon 8,8 dtk",
                    "Rasio: 2 Silikon Mentah -> 1 Wafer Silikon"
                )
            ),
            TutorialStep(
                title = "Rute Polimer / Karet (RAW_POLYMER)",
                body = "Polimer Mentah dicetak menjadi Cetakan Resin oleh Mesin Cetak.",
                flowRows = listOf(
                    lane(
                        "Rute",
                        nd("Gudang Masuk [Polimer Mentah]", TutorialNodeKind.SOURCE),
                        nd("Konveyor", TutorialNodeKind.BELT),
                        nd("Mesin Cetak", TutorialNodeKind.MACHINE),
                        nd("Cetakan Resin", TutorialNodeKind.MATERIAL),
                        nd("Gudang Keluar", TutorialNodeKind.OUTPUT)
                    )
                ),
                details = listOf(
                    "Mesin Cetak: 40 kW, 6,6 dtk per siklus",
                    "Rasio: 2 Polimer Mentah -> 1 Cetakan Resin"
                )
            ),
            TutorialStep(
                title = "Rute Kelistrikan & Penyangga",
                body = "Perluas jangkauan daya Generator Listrik atau Panel Surya memakai Tiang Listrik atau Gardu Induk, " +
                    "dan pasang Baterai Penyangga untuk menjaga kestabilan saat beban puncak.",
                flowRows = listOf(
                    lane(
                        "Perluas jangkauan daya",
                        nd("Generator Listrik / Panel Surya", TutorialNodeKind.POWER),
                        nd("Tiang Listrik (radius 5)", TutorialNodeKind.POWER),
                        nd("Gardu Induk (radius 9)", TutorialNodeKind.POWER),
                        nd("Mesin Pemroses", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Penyangga beban puncak",
                        nd("Jaringan Listrik", TutorialNodeKind.POWER),
                        nd("Baterai Penyangga", TutorialNodeKind.POWER)
                    )
                ),
                details = listOf(
                    "Generator Listrik: 150 kW, radius 5 kotak",
                    "Panel Surya: 80 kW, radius 5 kotak",
                    "Tiang Listrik: radius 5 kotak",
                    "Gardu Induk: radius 9 kotak"
                )
            )
        )
    )

    // ---------------------------------------------------------------- Bab 3

    private fun chapter3() = TutorialChapter(
        id = 3,
        tabLabel = "3. Kombinasi & Rakitan",
        title = "Bab 3: Panduan Kombinasi Bahan & Rakitan Lanjutan (Multi-Input)",
        steps = listOf(
            TutorialStep(
                title = "Kombinasi Baja (INGOT_STEEL)",
                body = "Jalur Bijih Hancur (dari Penghancur) dan jalur Batu Bara harus masuk dari 2 sisi berbeda ke Peleburan. " +
                    "Pastikan resep Peleburan adalah Resep 1: Batang Baja.",
                flowRows = listOf(
                    lane(
                        "Jalur 1 (sisi masuk A)",
                        nd("Gudang Masuk [Bijih Mentah]", TutorialNodeKind.SOURCE),
                        nd("Penghancur", TutorialNodeKind.MACHINE),
                        nd("Bijih Hancur", TutorialNodeKind.MATERIAL),
                        nd("Peleburan", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Jalur 2 (sisi masuk B)",
                        nd("Gudang Masuk [Batu Bara]", TutorialNodeKind.SOURCE),
                        nd("Peleburan", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Keluaran",
                        nd("Peleburan", TutorialNodeKind.MACHINE),
                        nd("Batang Baja", TutorialNodeKind.MATERIAL),
                        nd("Gudang Keluar", TutorialNodeKind.OUTPUT)
                    )
                ),
                details = listOf(
                    "Peleburan: 60 kW, Resep 1 Batang Baja, 8,8 dtk",
                    "Rasio: 2 Bijih Hancur + 1 Batu Bara -> 1 Batang Baja"
                ),
                tip = "Anti-Macet: hindari menggabungkan 2 bahan berbeda dalam 1 jalur Merger. " +
                    "Beri tiap bahan jalurnya sendiri sampai ke sisi masuk mesin."
            ),
            TutorialStep(
                title = "Kombinasi Kimia + Polimer (CHEMICAL_SOLVENT)",
                body = "Jalur Batu Bara dan jalur Polimer Mentah masuk ke Pencampur Kimia untuk menghasilkan Pelarut Kimia.",
                flowRows = listOf(
                    lane(
                        "Jalur 1",
                        nd("Gudang Masuk [Batu Bara]", TutorialNodeKind.SOURCE),
                        nd("Pencampur Kimia", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Jalur 2",
                        nd("Gudang Masuk [Polimer Mentah]", TutorialNodeKind.SOURCE),
                        nd("Pencampur Kimia", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Keluaran",
                        nd("Pencampur Kimia", TutorialNodeKind.MACHINE),
                        nd("Pelarut Kimia", TutorialNodeKind.MATERIAL),
                        nd("Gudang Keluar", TutorialNodeKind.OUTPUT)
                    )
                ),
                details = listOf(
                    "Pencampur Kimia: 45 kW, 7,7 dtk per siklus",
                    "Rasio: 1 Batu Bara + 1 Polimer Mentah -> 1 Pelarut Kimia"
                )
            ),
            TutorialStep(
                title = "Kombinasi Sirkuit (CIRCUIT_BOARD)",
                body = "Jalur Wafer Silikon dan jalur Cetakan Resin masuk ke Perakit dengan Resep 1: Papan Sirkuit.",
                flowRows = listOf(
                    lane(
                        "Jalur 1",
                        nd("Wafer Silikon", TutorialNodeKind.MATERIAL),
                        nd("Perakit", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Jalur 2",
                        nd("Cetakan Resin", TutorialNodeKind.MATERIAL),
                        nd("Perakit", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Keluaran",
                        nd("Perakit", TutorialNodeKind.MACHINE),
                        nd("Papan Sirkuit", TutorialNodeKind.MATERIAL),
                        nd("Gudang Keluar", TutorialNodeKind.OUTPUT)
                    )
                ),
                details = listOf(
                    "Perakit: 75 kW, Resep 1 Papan Sirkuit, 11,0 dtk",
                    "Rasio: 1 Wafer Silikon + 1 Cetakan Resin -> 1 Papan Sirkuit"
                )
            ),
            TutorialStep(
                title = "Kombinasi Kimia + Baja (BATTERY_CELL)",
                body = "Jalur Pelarut Kimia dan jalur Batang Baja masuk ke Perakit. " +
                    "Buka Info mesin lalu ubah resep ke Resep 3: Sel Baterai.",
                flowRows = listOf(
                    lane(
                        "Jalur 1",
                        nd("Pelarut Kimia", TutorialNodeKind.MATERIAL),
                        nd("Perakit", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Jalur 2",
                        nd("Batang Baja", TutorialNodeKind.MATERIAL),
                        nd("Perakit", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Keluaran",
                        nd("Perakit", TutorialNodeKind.MACHINE),
                        nd("Sel Baterai", TutorialNodeKind.MATERIAL),
                        nd("Gudang Keluar", TutorialNodeKind.OUTPUT)
                    )
                ),
                details = listOf(
                    "Perakit: 75 kW, Resep 3 Sel Baterai, 12,1 dtk",
                    "Rasio: 1 Batang Baja + 2 Pelarut Kimia -> 1 Sel Baterai"
                )
            ),
            TutorialStep(
                title = "Kombinasi Mekanik (SERVO_UNIT)",
                body = "Jalur Batang Baja dan jalur Papan Sirkuit masuk ke Perakit. " +
                    "Buka Info mesin lalu ubah resep ke Resep 2: Unit Servo.",
                flowRows = listOf(
                    lane(
                        "Jalur 1",
                        nd("Batang Baja", TutorialNodeKind.MATERIAL),
                        nd("Perakit", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Jalur 2",
                        nd("Papan Sirkuit", TutorialNodeKind.MATERIAL),
                        nd("Perakit", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Keluaran",
                        nd("Perakit", TutorialNodeKind.MACHINE),
                        nd("Unit Servo", TutorialNodeKind.MATERIAL),
                        nd("Gudang Keluar", TutorialNodeKind.OUTPUT)
                    )
                ),
                details = listOf(
                    "Perakit: 75 kW, Resep 2 Unit Servo, 13,2 dtk",
                    "Rasio: 2 Batang Baja + 1 Papan Sirkuit -> 1 Unit Servo"
                )
            ),
            TutorialStep(
                title = "Rakitan Akhir - Tahap 1: Inti Endfield (ENDFIELD_CORE)",
                body = "Unit Servo, Sel Baterai, dan Papan Sirkuit masuk dari 3 sisi berbeda ke Perakit. " +
                    "Buka Info mesin lalu ubah resep ke Resep 4: Inti Endfield.",
                flowRows = listOf(
                    lane(
                        "Sisi masuk 1",
                        nd("Unit Servo", TutorialNodeKind.MATERIAL),
                        nd("Perakit", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Sisi masuk 2",
                        nd("Sel Baterai", TutorialNodeKind.MATERIAL),
                        nd("Perakit", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Sisi masuk 3",
                        nd("Papan Sirkuit", TutorialNodeKind.MATERIAL),
                        nd("Perakit", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Keluaran",
                        nd("Perakit", TutorialNodeKind.MACHINE),
                        nd("Inti Endfield", TutorialNodeKind.MATERIAL)
                    )
                ),
                details = listOf(
                    "Perakit: 75 kW, Resep 4 Inti Endfield, 17,6 dtk",
                    "Rasio: 1 Unit Servo + 1 Sel Baterai + 1 Papan Sirkuit -> 1 Inti Endfield"
                )
            ),
            TutorialStep(
                title = "Rakitan Akhir - Tahap 2: Pengemasan (PACKAGED_CRATE)",
                body = "Inti Endfield dan Cetakan Resin masuk ke Pengemas, lalu hasilnya melewati Stasiun Kendali Mutu " +
                    "sebelum masuk Gudang Keluar. Stasiun Kendali Mutu wajib dipasang di mode Hardcore " +
                    "agar item cacat dibuang ke Insinerator.",
                flowRows = listOf(
                    lane(
                        "Sisi masuk 1",
                        nd("Inti Endfield", TutorialNodeKind.MATERIAL),
                        nd("Pengemas", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Sisi masuk 2",
                        nd("Cetakan Resin", TutorialNodeKind.MATERIAL),
                        nd("Pengemas", TutorialNodeKind.MACHINE)
                    ),
                    lane(
                        "Keluaran",
                        nd("Pengemas", TutorialNodeKind.MACHINE),
                        nd("Stasiun Kendali Mutu", TutorialNodeKind.QUALITY),
                        nd("Gudang Keluar", TutorialNodeKind.OUTPUT)
                    ),
                    lane(
                        "Item cacat (mode Hardcore)",
                        nd("Stasiun Kendali Mutu", TutorialNodeKind.QUALITY),
                        nd("Insinerator", TutorialNodeKind.QUALITY)
                    )
                ),
                details = listOf(
                    "Pengemas: 35 kW, 6,6 dtk per siklus",
                    "Rasio: 1 Inti Endfield + 1 Cetakan Resin -> 1 Kotak Kemasan (PACKAGED_CRATE)",
                    "Pasang Insinerator di sebelah Stasiun Kendali Mutu agar item cacat terbuang"
                )
            )
        )
    )
}
