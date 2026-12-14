package com.factorysim.endfield.core

enum class Direction(val dx: Int, val dz: Int) {
    NORTH(0, -1),
    EAST(1, 0),
    SOUTH(0, 1),
    WEST(-1, 0);

    fun nextClockwise(): Direction = when (this) {
        NORTH -> EAST
        EAST -> SOUTH
        SOUTH -> WEST
        WEST -> NORTH
    }

    fun opposite(): Direction = when (this) {
        NORTH -> SOUTH
        EAST -> WEST
        SOUTH -> NORTH
        WEST -> EAST
    }
}

enum class MachineCategory(val label: String) {
    LOGISTICS("Logistik"),
    PRODUCTION("Produksi"),
    UTILITY("Utilitas")
}

enum class MaterialId(val displayName: String, val tier: Int, val hexColor: String) {
    RAW_ORE("Bijih Mentah", 1, "#8D6E63"),
    RAW_SILICON("Silikon Mentah", 1, "#90A4AE"),
    RAW_POLYMER("Polimer Mentah", 1, "#F48FB1"),
    RAW_COAL("Batu Bara", 1, "#424242"),
    CRUSHED_ORE("Bijih Hancur", 2, "#BCAAA4"),
    INGOT_STEEL("Batang Baja", 2, "#607D8B"),
    WAFER_SILICON("Wafer Silikon", 2, "#4FC3F7"),
    RESIN_MOLD("Cetakan Resin", 2, "#FFB74D"),
    CHEMICAL_SOLVENT("Pelarut Kimia", 2, "#AED581"),
    CIRCUIT_BOARD("Papan Sirkuit", 3, "#2E7D32"),
    SERVO_UNIT("Unit Servo", 3, "#7E57C2"),
    BATTERY_CELL("Sel Baterai", 3, "#FDD835"),
    ENDFIELD_CORE("Inti Endfield", 3, "#FF7043"),
    PACKAGED_CRATE("Peti Kemasan", 3, "#A1887F")
}

enum class MachineType(
    val displayName: String,
    val category: MachineCategory,
    val powerKw: Float,
    val baseCycleSec: Float,
    val isLogistics: Boolean,
    val summary: String,
    val usageGuide: String
) {
    STORAGE_IN(
        "Gudang Masuk", MachineCategory.LOGISTICS, 0f, 2.2f, true,
        "Sumber bahan mentah. Mengeluarkan bahan terus-menerus ke jalur.",
        "Pilih bahan mentah, lalu pasang konveyor di sisi depan (arah panah). Mode multi output mengirim ke semua sisi yang tersambung dan bergantian jenis bahan."
    ),
    CONVEYOR(
        "Konveyor", MachineCategory.LOGISTICS, 1f, 1.47f, true,
        "Sabuk berjalan biasa untuk memindahkan barang antar kotak.",
        "Letakkan berurutan dan arahkan panah menuju tujuan. Barang masuk dari belakang atau samping, lalu keluar di depan."
    ),
    FAST_CONVEYOR(
        "Konveyor Ekspres", MachineCategory.LOGISTICS, 3f, 0.69f, true,
        "Sabuk cepat, sekitar dua kali lipat kecepatan konveyor biasa.",
        "Pasang seperti konveyor biasa. Gunakan di jalur utama yang sering macet atau jaraknya jauh."
    ),
    SPLITTER(
        "Pembagi Jalur", MachineCategory.LOGISTICS, 1f, 1.47f, true,
        "Membagi satu jalur masuk menjadi tiga jalur keluar secara bergiliran.",
        "Masukkan barang dari belakang. Sambungkan konveyor keluar di depan, kiri, atau kanan. Sisi yang penuh atau kosong akan dilewati."
    ),
    MERGER(
        "Penggabung Jalur", MachineCategory.LOGISTICS, 1f, 1.47f, true,
        "Menyatukan beberapa jalur masuk menjadi satu jalur keluar.",
        "Arahkan konveyor masuk dari belakang, kiri, atau kanan. Pasang satu konveyor keluar di depan."
    ),
    UNDERGROUND_BELT(
        "Sabuk Bawah Tanah", MachineCategory.LOGISTICS, 2f, 1.47f, true,
        "Terowongan untuk melewati jalur atau mesin lain.",
        "Pasang pintu masuk dan pintu keluar dengan arah panah yang sama, jarak maksimal 4 kotak. Barang melompat dari pintu masuk ke pintu keluar."
    ),
    STORAGE_OUT(
        "Gudang Keluar", MachineCategory.LOGISTICS, 0f, 2.2f, true,
        "Tempat akhir untuk menampung barang jadi.",
        "Arahkan konveyor menuju gudang ini dari sisi mana saja. Jumlah barang yang masuk dihitung sebagai hasil pabrik."
    ),
    CRUSHER(
        "Penghancur", MachineCategory.PRODUCTION, 30f, 4.4f, false,
        "Menghancurkan bijih mentah menjadi bijih hancur.",
        "Sambungkan konveyor berisi Bijih Mentah ke sisi masuk, lalu pasang konveyor keluar menuju Peleburan."
    ),
    SMELTER(
        "Peleburan", MachineCategory.PRODUCTION, 60f, 8.8f, false,
        "Melebur bahan menjadi Batang Baja atau Wafer Silikon.",
        "Masukkan Bijih Hancur dan Batu Bara untuk baja, atau Silikon Mentah untuk wafer. Ambil hasilnya lewat konveyor keluar."
    ),
    MOLDING_MACHINE(
        "Mesin Cetak", MachineCategory.PRODUCTION, 40f, 6.6f, false,
        "Mencetak polimer menjadi Cetakan Resin.",
        "Beri pasokan Polimer Mentah lewat konveyor masuk, lalu kirim hasilnya ke Perakit atau Pengemas."
    ),
    CHEMICAL_MIXER(
        "Pencampur Kimia", MachineCategory.PRODUCTION, 45f, 7.7f, false,
        "Mencampur batu bara dan polimer menjadi Pelarut Kimia.",
        "Butuh dua pasokan: Batu Bara dan Polimer Mentah. Pelarut yang keluar dipakai untuk membuat Sel Baterai."
    ),
    ASSEMBLER(
        "Perakit", MachineCategory.PRODUCTION, 75f, 11.0f, false,
        "Merakit beberapa komponen menjadi barang tingkat tinggi.",
        "Pilih resep, masukkan semua komponen yang diminta (gabungkan jalur bila perlu), lalu sambungkan konveyor keluar."
    ),
    PACKAGING_MACHINE(
        "Pengemas", MachineCategory.PRODUCTION, 35f, 6.6f, false,
        "Mengemas Inti Endfield menjadi Peti Kemasan.",
        "Masukkan Inti Endfield dan Cetakan Resin, lalu arahkan konveyor keluar ke Gudang Keluar."
    ),
    QC_STATION(
        "Stasiun Kendali Mutu", MachineCategory.PRODUCTION, 20f, 3.3f, false,
        "Memeriksa mutu barang sebelum dikirim.",
        "Pasang di antara mesin terakhir dan Gudang Keluar: konveyor masuk di satu sisi, konveyor keluar di sisi depan."
    ),
    INCINERATOR(
        "Insinerator", MachineCategory.PRODUCTION, 25f, 2.2f, false,
        "Membakar barang berlebih agar jalur tidak macet.",
        "Arahkan kelebihan barang ke sini, misalnya dari salah satu sisi Pembagi Jalur. Barang yang dibakar hilang."
    ),
    POWER_GENERATOR(
        "Generator Listrik", MachineCategory.UTILITY, -150f, 1.0f, false,
        "Pembangkit utama yang menghasilkan 150 kW.",
        "Letakkan dekat jaringan listrik. Hubungkan ke mesin lewat Tiang Listrik atau Gardu."
    ),
    SOLAR_ARRAY(
        "Panel Surya", MachineCategory.UTILITY, -80f, 1.0f, false,
        "Pembangkit tenaga matahari yang menghasilkan 80 kW.",
        "Pasang di area kosong dan sambungkan ke jaringan lewat Tiang Listrik."
    ),
    POWER_POLE(
        "Tiang Listrik", MachineCategory.UTILITY, 0f, 1.0f, false,
        "Meneruskan listrik ke area sekitarnya.",
        "Pasang berantai dari pembangkit menuju mesin yang belum mendapat daya."
    ),
    SUBSTATION(
        "Gardu Induk", MachineCategory.UTILITY, 0f, 1.0f, false,
        "Penyalur listrik berjangkauan luas untuk area pabrik besar.",
        "Letakkan di tengah kelompok mesin dan sambungkan ke pembangkit."
    ),
    BUFFER_BATTERY(
        "Baterai Penyangga", MachineCategory.UTILITY, 0f, 1.0f, false,
        "Menyimpan listrik berlebih sebagai cadangan.",
        "Sambungkan ke jaringan listrik. Baterai terisi saat daya berlebih dan membantu saat daya kurang."
    )
}

enum class BottleneckStatus { BALANCED_GREEN, STARVED_YELLOW, BOTTLENECK_RED, NO_POWER_GRAY }

object CheatFlags {
    var unlimitedStorage: Boolean = false
    var zeroCycleTime: Boolean = false
    var infinitePower: Boolean = false
    var simSpeedMultiplier: Float = 1.0f
    var autoBalanceTrigger: Boolean = false
}

object UiThemeState {
    var isDarkTheme: Boolean = false
}

data class Recipe(
    val id: String,
    val machineType: MachineType,
    val inputs: Map<MaterialId, Int>,
    val output: MaterialId,
    val outputQty: Int,
    val standardCycleTimeSec: Float
)

data class MachineMetrics(
    var standardCycleTime: Float = 0f,
    var actualCycleTime: Float = 0f,
    var transferTimeSec: Float = 0f,
    var utilizationRate: Float = 0f,
    var oeeScore: Float = 0f,
    var throughputPerMin: Float = 0f,
    var status: BottleneckStatus = BottleneckStatus.NO_POWER_GRAY,
    var diagnosis: String = "Initializing"
)
