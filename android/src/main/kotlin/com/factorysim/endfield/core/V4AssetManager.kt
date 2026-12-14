package com.factorysim.endfield.core

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.assets.AssetLoaderParameters
import com.badlogic.gdx.assets.AssetManager
import com.badlogic.gdx.assets.loaders.TextureLoader
import com.badlogic.gdx.audio.Music
import com.badlogic.gdx.audio.Sound
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.model.Node
import com.badlogic.gdx.math.collision.BoundingBox
import com.badlogic.gdx.utils.Disposable
import net.mgsx.gltf.loaders.glb.GLBAssetLoader
import net.mgsx.gltf.loaders.gltf.GLTFAssetLoader
import net.mgsx.gltf.scene3d.scene.SceneAsset

private const val TAG = "V4Assets"
private const val FRAME_BUDGET_MS = 8
private const val MAX_ERROR_STREAK = 20
private const val PIVOT_NODE_ID = "v4_pivot"

private const val DIR_MACHINES = "models/machines"
private const val DIR_PROPS = "models/props"
private const val DIR_TEXTURES = "textures"
private const val DIR_AUDIO = "audio"

private val PROP_NAMES = arrayOf("andon_ground", "worker_human", "worker_robot")
private val TEXTURE_NAMES = arrayOf("floor_albedo", "floor_normal", "floor_roughness")
private val MUSIC_NAMES = arrayOf("ambient_factory", "machine_heavy", "machine_light")
private val SOUND_NAMES = arrayOf("alarm_trip", "ui_build")

/**
 * Pemuat aset V4 asinkron. Semua aset bersifat opsional: file yang hilang atau
 * rusak dicatat lalu dilewati, dan getter mengembalikan null.
 * Panggil seluruh method dari GL thread.
 */
class V4AssetManager : Disposable {

    private val manager = AssetManager()
    private val missing = LinkedHashSet<String>()
    private val failed = LinkedHashSet<String>()
    private var queued = false
    private var disposed = false
    private var errorStreak = 0

    var isLoaded: Boolean = false
        private set

    var progress: Float = 0f
        private set

    val missingAssets: Set<String> get() = missing
    val failedAssets: Set<String> get() = failed

    init {
        manager.setLoader(SceneAsset::class.java, ".gltf", GLTFAssetLoader())
        manager.setLoader(SceneAsset::class.java, ".glb", GLBAssetLoader())
        manager.setErrorListener { asset, error ->
            failed.add(asset.fileName)
            Gdx.app?.error(TAG, "Gagal memuat ${asset.fileName}: ${error.message}")
        }
    }

    fun queueAll() {
        if (queued || disposed) return
        queued = true

        for (type in MachineType.values()) {
            enqueue(machinePath(type), SceneAsset::class.java)
        }
        for (name in PROP_NAMES) {
            enqueue("$DIR_PROPS/$name.glb", SceneAsset::class.java)
        }
        for (name in TEXTURE_NAMES) {
            val params = TextureLoader.TextureParameter().apply {
                genMipMaps = true
                minFilter = Texture.TextureFilter.MipMapLinearLinear
                magFilter = Texture.TextureFilter.Linear
                wrapU = Texture.TextureWrap.Repeat
                wrapV = Texture.TextureWrap.Repeat
            }
            enqueue("$DIR_TEXTURES/$name.png", Texture::class.java, params)
        }
        for (name in MUSIC_NAMES) {
            enqueue("$DIR_AUDIO/$name.wav", Music::class.java)
        }
        for (name in SOUND_NAMES) {
            enqueue("$DIR_AUDIO/$name.wav", Sound::class.java)
        }

        if (missing.isNotEmpty()) {
            Gdx.app?.log(TAG, "Aset opsional tidak ada (${missing.size}): ${missing.joinToString()}")
        }
    }

    /** Memproses antrian dalam anggaran waktu per frame. True jika selesai. */
    fun update(): Boolean {
        if (disposed) return false
        if (!queued) queueAll()
        if (isLoaded) return true

        val done = try {
            val result = manager.update(FRAME_BUDGET_MS)
            errorStreak = 0
            result
        } catch (t: Throwable) {
            errorStreak++
            Gdx.app?.error(TAG, "Kesalahan saat memuat aset: ${t.message}")
            errorStreak >= MAX_ERROR_STREAK
        }

        if (done) {
            normalizeMachineModels()
            isLoaded = true
            progress = 1f
        } else {
            progress = maxOf(progress, manager.progress.coerceIn(0f, 0.999f))
        }
        return isLoaded
    }

    /**
     * Koreksi yaw (derajat) agar model GLB menghadap +X saat yaw dunia = 0.
     * Tambahkan ke yaw arah saat menggambar model GLB (bukan model prosedural).
     * +90 mengasumsikan bagian depan model berada di +Z (konvensi glTF);
     * ganti menjadi -90 jika model tampak terbalik.
     */
    fun getYawOffsetDeg(type: MachineType): Float = when (type) {
        MachineType.CONVEYOR,
        MachineType.FAST_CONVEYOR,
        MachineType.SPLITTER,
        MachineType.MERGER,
        MachineType.UNDERGROUND_BELT,
        MachineType.MOLDING_MACHINE,
        MachineType.QC_STATION -> 90f
        else -> 0f
    }

    /**
     * Memusatkan bounds X/Z ke 0 dan menapakkan dasar model di Y = 0.
     * Aman dipanggil berulang. Panggil sebelum membuat ModelInstance.
     * Offset disimpan di node induk agar tidak tertimpa animasi node asli.
     */
    fun normalizeLoadedModel(type: MachineType, model: Model) {
        try {
            var pivot: Node? = model.nodes.firstOrNull { it.id == PIVOT_NODE_ID }
            if (pivot == null) {
                val wrapper = Node()
                wrapper.id = PIVOT_NODE_ID
                val roots = model.nodes.toList()
                model.nodes.clear()
                for (root in roots) wrapper.addChild(root)
                model.nodes.add(wrapper)
                pivot = wrapper
            }
            model.calculateTransforms()
            val bounds = model.calculateBoundingBox(BoundingBox())
            if (!bounds.isValid) return
            pivot.translation.add(-bounds.centerX, -bounds.min.y, -bounds.centerZ)
            model.calculateTransforms()
        } catch (t: Throwable) {
            Gdx.app?.error(TAG, "Gagal menormalkan model ${type.name}: ${t.message}")
        }
    }

    fun getMachineScene(type: MachineType): SceneAsset? =
        fetch(machinePath(type), SceneAsset::class.java)

    fun getPropScene(name: String): SceneAsset? =
        fetch(resolve(DIR_PROPS, name, ".glb"), SceneAsset::class.java)

    fun getTexture(path: String): Texture? =
        fetch(resolve(DIR_TEXTURES, path, ".png"), Texture::class.java)

    fun getSound(path: String): Sound? =
        fetch(resolve(DIR_AUDIO, path, ".wav"), Sound::class.java)

    fun getMusic(path: String): Music? =
        fetch(resolve(DIR_AUDIO, path, ".wav"), Music::class.java)

    private fun normalizeMachineModels() {
        for (type in MachineType.values()) {
            val model = getMachineScene(type)?.scene?.model ?: continue
            normalizeLoadedModel(type, model)
        }
    }

    private fun machinePath(type: MachineType): String {
        val fileName = if (type == MachineType.PACKAGING_MACHINE) "packager" else type.name.lowercase()
        return "$DIR_MACHINES/$fileName.glb"
    }

    private fun resolve(dir: String, name: String, ext: String): String {
        var path = name.removePrefix("assets/")
        if (!path.contains('/')) path = "$dir/$path"
        if (!path.substringAfterLast('/').contains('.')) path += ext
        return path
    }

    private fun <T : Any> enqueue(path: String, type: Class<T>, params: AssetLoaderParameters<T>? = null) {
        try {
            if (!Gdx.files.internal(path).exists()) {
                missing.add(path)
                return
            }
            manager.load(path, type, params)
        } catch (t: Throwable) {
            failed.add(path)
            Gdx.app?.error(TAG, "Gagal mengantrikan $path: ${t.message}")
        }
    }

    private fun <T : Any> fetch(path: String, type: Class<T>): T? {
        if (disposed || path in failed || path in missing) return null
        return try {
            if (manager.isLoaded(path)) manager.get(path, type) else null
        } catch (_: Throwable) {
            null
        }
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
        isLoaded = false
        try {
            manager.dispose()
        } catch (t: Throwable) {
            Gdx.app?.error(TAG, "Kesalahan saat dispose: ${t.message}")
        }
    }
}
