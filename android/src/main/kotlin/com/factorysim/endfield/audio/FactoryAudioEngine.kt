package com.factorysim.endfield.audio

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.audio.AudioDevice
import com.badlogic.gdx.audio.Music
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.factorysim.endfield.core.AndonState
import com.factorysim.endfield.core.GameMode
import com.factorysim.endfield.core.V3RuntimeState
import com.factorysim.endfield.core.V4AssetManager
import com.factorysim.endfield.world.FactoryGrid
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tanh

private const val PATH_AMBIENT = "audio/ambient_factory.wav"
private const val PATH_HEAVY = "audio/machine_heavy.wav"
private const val PATH_LIGHT = "audio/machine_light.wav"
private const val PATH_ALARM = "audio/alarm_trip.wav"
private const val PATH_BUILD = "audio/ui_build.wav"

private const val SCAN_INTERVAL = 0.1f
private const val AMBIENT_CALM = 0.42f
private const val AMBIENT_TENSE = 0.58f
private const val HEAVY_LEVEL = 0.7f
private const val LIGHT_LEVEL = 0.55f
private const val CLUSTER_SCALE = 0.6f
private const val LOOP_SMOOTH_SEC = 0.25f
private const val LOOP_SILENCE = 0.003f

private const val SAMPLE_RATE = 22050
private const val CHUNK = 1024
private const val MAX_VOICES = 6
private const val SLOTS = 8
private const val REF_DIST = 8f
private const val MAX_DIST = 45f
private const val VOICE_LEVEL = 0.4f
private const val VOICE_SUM_CAP = 0.9f
private const val BGM_LEVEL = 0.6f
private const val BPM = 124
private const val STEP_SAMPLES = SAMPLE_RATE * 60 / (BPM * 4)
private const val STALE_MS = 1000L
private const val ALARM_SAMPLES = SAMPLE_RATE * 6 / 5

private const val DT = 1f / SAMPLE_RATE
private val A_GAIN = 1f - exp(-1f / (0.05f * SAMPLE_RATE))
private val A_SLOT = 1f - exp(-1f / (0.08f * SAMPLE_RATE))
private val A_L2_IN = 1f - exp(-1f / (1.2f * SAMPLE_RATE))
private val A_L2_OUT = 1f - exp(-1f / (2.0f * SAMPLE_RATE))
private val CLICK_DECAY = exp(-1f / (0.015f * SAMPLE_RATE))
private val KICK_PITCH_DECAY = exp(-1f / (0.030f * SAMPLE_RATE))
private val KICK_AMP_DECAY = exp(-1f / (0.120f * SAMPLE_RATE))
private val HAT_DECAY = exp(-1f / (0.025f * SAMPLE_RATE))
private val BASS_DECAY = exp(-1f / (0.140f * SAMPLE_RATE))
private val BUILD_DECAY = exp(-1f / (0.060f * SAMPLE_RATE))

private val HEAVY_KEYWORDS = arrayOf(
    "CRUSH", "SMELT", "FURNACE", "FOUNDRY", "FORGE", "GRIND",
    "PRESS", "MILL", "MINER", "DRILL", "REFIN", "GENERATOR"
)

private val SIN_TABLE = FloatArray(2049) { i ->
    kotlin.math.sin(2.0 * Math.PI * i / 2048.0).toFloat()
}

private fun sinT(x: Float): Float {
    val idx = x * 2048f
    val i = idx.toInt() and 2047
    val f = idx - idx.toInt()
    val a = SIN_TABLE[i]
    return a + (SIN_TABLE[i + 1] - a) * f
}

private val BASS_PATTERN = floatArrayOf(
    55f, 0f, 55f, 82.41f, 55f, 0f, 65.41f, 55f,
    55f, 0f, 55f, 82.41f, 73.42f, 0f, 65.41f, 82.41f
)

private class VoiceSet(
    val count: Int,
    val keys: IntArray,
    val freqs: FloatArray,
    val gains: FloatArray,
    val grit: FloatArray,
    val rates: FloatArray
)

private class Params(
    val sfxOn: Boolean,
    val bgmOn: Boolean,
    val layer2On: Boolean,
    val master: Float,
    val voices: VoiceSet
)

private class Candidate(
    val key: Int,
    val dist: Float,
    val freq: Float,
    val grit: Float,
    val rate: Float
)

private val EMPTY_VOICES = VoiceSet(0, IntArray(0), FloatArray(0), FloatArray(0), FloatArray(0), FloatArray(0))

private fun attenuation(d: Float): Float {
    if (d <= REF_DIST) return 1f
    if (d >= MAX_DIST) return 0f
    val t = (MAX_DIST - d) / (MAX_DIST - REF_DIST)
    return t * t
}

/** Penjumlahan daya dari mesin terdekat agar kerumunan tidak clipping. */
private fun clusterGain(values: ArrayList<Float>): Float {
    if (values.isEmpty()) return 0f
    values.sortDescending()
    var sum = 0f
    for (i in 0 until min(MAX_VOICES, values.size)) sum += values[i] * values[i]
    return min(1f, CLUSTER_SCALE * sqrt(sum))
}

/** Satu loop WAV. Objek Music milik V4AssetManager, jadi tidak di-dispose di sini. */
private class LoopChannel(private val path: String) {
    var target = 0f
    private var music: Music? = null
    private var current = 0f
    private var broken = false

    fun resolve(assets: V4AssetManager?): Boolean {
        if (broken) return false
        if (music == null) music = assets?.getMusic(path)
        return music != null
    }

    fun apply(dt: Float) {
        val m = music ?: return
        try {
            current += (target - current) * (1f - exp(-dt / LOOP_SMOOTH_SEC))
            if (current > LOOP_SILENCE) {
                m.volume = current.coerceAtMost(1f)
                if (!m.isPlaying) {
                    m.isLooping = true
                    m.play()
                }
            } else {
                if (target <= 0f) current = 0f
                if (m.isPlaying) m.pause()
            }
        } catch (t: Throwable) {
            broken = true
            music = null
        }
    }

    fun stop() {
        try {
            music?.stop()
        } catch (_: Throwable) {
        }
        music = null
        current = 0f
        target = 0f
    }
}

private class Synth {
    private val slotKey = IntArray(SLOTS) { -1 }
    private val slotPh = FloatArray(SLOTS)
    private val slotModPh = FloatArray(SLOTS)
    private val slotFreq = FloatArray(SLOTS)
    private val slotGrit = FloatArray(SLOTS)
    private val slotRate = FloatArray(SLOTS)
    private val slotGain = FloatArray(SLOTS)
    private val slotTarget = FloatArray(SLOTS)
    private val slotClick = FloatArray(SLOTS)
    private val claimed = BooleanArray(SLOTS)

    private var bgmGain = 0f
    private var sfxGain = 0f
    private var masterGain = 0f
    private var layer2Gain = 0f

    private val padFreq = floatArrayOf(55f, 55.35f, 82.41f, 110f, 109.5f, 164.81f, 130.81f)
    private val padAmp = floatArrayOf(1.0f, 0.7f, 0.8f, 0.6f, 0.5f, 0.35f, 0.4f)
    private val padLfoRate = floatArrayOf(0.050f, 0.071f, 0.043f, 0.093f, 0.061f, 0.037f, 0.023f)
    private val padPh = FloatArray(7)
    private val padLfoPh = FloatArray(7) { it * 0.137f }
    private var breathLp = 0f
    private var breathLfo = 0f

    private var stepPos = 0
    private var stepIdx = 0
    private var kickEnv = 0f
    private var kickPitch = 0f
    private var kickPh = 0f
    private var hatEnv = 0f
    private var hatLp = 0f
    private var bassEnv = 0f
    private var bassFreq = 55f
    private var bassPh = 0f
    private var bassLp = 0f

    private var buildSeen = 0
    private var buildEnv = 0f
    private var buildAge = 0
    private var buildPh = 0f
    private var alarmSeen = 0
    private var alarmLeft = 0
    private var alarmPh = 0f

    private var rng = 0x2F6E2B1

    fun oneShotActive(): Boolean = buildEnv > 1e-3f || alarmLeft > 0

    fun faded(): Boolean =
        bgmGain < 1e-3f && sfxGain < 1e-3f && layer2Gain < 1e-3f && !oneShotActive()

    fun syncOneShots(build: Int, alarm: Int, master: Float) {
        if (build == buildSeen && alarm == alarmSeen) return
        if (faded()) masterGain = master.coerceIn(0f, 1f)
        if (build != buildSeen) {
            buildSeen = build
            buildEnv = 1f
            buildAge = 0
            buildPh = 0f
        }
        if (alarm != alarmSeen) {
            alarmSeen = alarm
            alarmLeft = ALARM_SAMPLES
        }
    }

    fun applyVoices(v: VoiceSet) {
        java.util.Arrays.fill(claimed, false)
        for (s in 0 until SLOTS) slotTarget[s] = 0f
        for (i in 0 until v.count) {
            var s = -1
            for (j in 0 until SLOTS) {
                if (slotKey[j] == v.keys[i]) { s = j; break }
            }
            if (s < 0) {
                var best = Float.MAX_VALUE
                for (j in 0 until SLOTS) {
                    if (claimed[j]) continue
                    if (slotGain[j] < best) { best = slotGain[j]; s = j }
                }
                if (s < 0) continue
                slotKey[s] = v.keys[i]
                slotClick[s] = 0f
            }
            claimed[s] = true
            slotFreq[s] = v.freqs[i]
            slotGrit[s] = v.grit[i]
            slotRate[s] = v.rates[i]
            slotTarget[s] = v.gains[i]
        }
        for (s in 0 until SLOTS) {
            if (!claimed[s] && slotGain[s] < 0.0005f) slotKey[s] = -1
        }
    }

    private fun triggerStep() {
        val k = stepIdx
        if (k % 4 == 0) { kickEnv = 1f; kickPitch = 1f }
        if (k % 4 == 2) hatEnv = 1f else if (k % 2 == 1) hatEnv = 0.3f
        val f = BASS_PATTERN[k]
        if (f > 0f) { bassFreq = f; bassEnv = 1f }
    }

    private fun renderOneShots(): Float {
        var out = 0f
        if (buildEnv > 1e-3f) {
            val f = if (buildAge < SAMPLE_RATE / 22) 660f else 990f
            buildPh += f * DT
            if (buildPh >= 1f) buildPh -= 1f
            out += sinT(buildPh) * buildEnv * 0.35f
            buildEnv *= BUILD_DECAY
            buildAge++
        }
        if (alarmLeft > 0) {
            val f = if ((alarmLeft / (SAMPLE_RATE / 5)) % 2 == 0) 880f else 660f
            alarmPh += f * DT
            if (alarmPh >= 1f) alarmPh -= 1f
            val fade = min(1f, alarmLeft / (SAMPLE_RATE * 0.05f))
            out += sinT(alarmPh) * 0.28f * fade
            alarmLeft--
        }
        return out
    }

    fun render(out: ShortArray, n: Int, p: Params, live: Boolean) {
        val bgmT = if (live && p.bgmOn) BGM_LEVEL else 0f
        val sfxT = if (live && p.sfxOn) 1f else 0f
        val l2T = if (live && p.bgmOn && p.layer2On) 1f else 0f
        val masterT = p.master.coerceIn(0f, 1f)

        for (i in 0 until n) {
            bgmGain += (bgmT - bgmGain) * A_GAIN
            sfxGain += (sfxT - sfxGain) * A_GAIN
            masterGain += (masterT - masterGain) * A_GAIN
            layer2Gain += (l2T - layer2Gain) * (if (l2T > layer2Gain) A_L2_IN else A_L2_OUT)

            rng = rng xor (rng shl 13)
            rng = rng xor (rng ushr 17)
            rng = rng xor (rng shl 5)
            val noise = rng * (1f / 2147483648f)

            var sfx = 0f
            if (sfxGain > 1e-4f) {
                for (s in 0 until SLOTS) {
                    slotGain[s] += (slotTarget[s] - slotGain[s]) * A_SLOT
                    val g = slotGain[s]
                    if (g < 1e-4f) continue
                    var ph = slotPh[s] + slotFreq[s] * DT
                    if (ph >= 1f) ph -= 1f
                    slotPh[s] = ph
                    var mp = slotModPh[s] + slotRate[s] * DT
                    if (mp >= 1f) { mp -= 1f; slotClick[s] = 1f }
                    slotModPh[s] = mp
                    val t2 = ph * 2f
                    val t3 = ph * 3f
                    val tone = sinT(ph) + 0.5f * sinT(t2 - t2.toInt()) + 0.25f * sinT(t3 - t3.toInt())
                    val mod = 0.75f + 0.25f * sinT(mp)
                    val click = slotClick[s]
                    slotClick[s] = click * CLICK_DECAY
                    sfx += (tone * 0.45f * mod + noise * (slotGrit[s] + 0.5f * click)) * g
                }
            }

            var pad = 0f
            for (k in 0 until 7) {
                var ph = padPh[k] + padFreq[k] * DT
                if (ph >= 1f) ph -= 1f
                padPh[k] = ph
                var lp = padLfoPh[k] + padLfoRate[k] * DT
                if (lp >= 1f) lp -= 1f
                padLfoPh[k] = lp
                pad += sinT(ph) * padAmp[k] * (0.55f + 0.45f * sinT(lp))
            }
            breathLp += 0.015f * (noise - breathLp)
            breathLfo += 0.04f * DT
            if (breathLfo >= 1f) breathLfo -= 1f
            val breath = breathLp * 5f * (0.6f + 0.4f * sinT(breathLfo))
            val padOut = pad * 0.11f + breath * 0.12f

            if (stepPos == 0) triggerStep()
            stepPos++
            if (stepPos >= STEP_SAMPLES) { stepPos = 0; stepIdx = (stepIdx + 1) and 15 }

            val kickFreq = 42f + 110f * kickPitch
            kickPh += kickFreq * DT
            if (kickPh >= 1f) kickPh -= 1f
            val kick = sinT(kickPh) * kickEnv
            kickPitch *= KICK_PITCH_DECAY
            kickEnv *= KICK_AMP_DECAY

            hatLp += 0.4f * (noise - hatLp)
            val hat = (noise - hatLp) * hatEnv
            hatEnv *= HAT_DECAY

            bassPh += bassFreq * DT
            if (bassPh >= 1f) bassPh -= 1f
            val saw = bassPh * 2f - 1f
            bassLp += (0.04f + 0.3f * bassEnv) * (saw - bassLp)
            val bass = bassLp * bassEnv * 1.6f
            bassEnv *= BASS_DECAY

            val pulse = kick * 0.55f + bass * 0.3f + hat * 0.16f

            val shot = renderOneShots()
            val mix = (padOut + pulse * layer2Gain) * bgmGain +
                    sfx * sfxGain * 0.8f +
                    (if (p.sfxOn) shot else 0f)
            val x = tanh(mix * masterGain)
            out[i] = (x * 30000f).toInt().toShort()
        }
    }
}

/**
 * Audio pabrik: loop WAV stereo dengan atenuasi jarak, dan sintesis prosedural
 * sebagai cadangan untuk setiap WAV yang belum/gagal dimuat.
 * Dispose engine ini SEBELUM V4AssetManager.
 */
class FactoryAudioEngine(private val assets: V4AssetManager? = null) : Disposable {

    @Volatile private var running = true
    @Volatile private var params: Params = Params(true, false, false, 0.8f, EMPTY_VOICES)
    @Volatile private var lastBeatMs: Long = 0L
    @Volatile private var buildSeq = 0
    @Volatile private var alarmSeq = 0

    private var thread: Thread? = null
    private var disposed = false
    private var permanentlyFailed = false
    private var failCount = 0
    private var retryCooldown = 0f
    private var accum = SCAN_INTERVAL
    private var synthNeeded = false
    private var wasTripped = false

    private val ambient = LoopChannel(PATH_AMBIENT)
    private val heavy = LoopChannel(PATH_HEAVY)
    private val light = LoopChannel(PATH_LIGHT)
    private val heavyNear = ArrayList<Float>()
    private val lightNear = ArrayList<Float>()
    private val candidates = ArrayList<Candidate>()

    fun update(delta: Float, cameraPos: Vector3, grid: FactoryGrid) {
        if (disposed) return
        lastBeatMs = System.currentTimeMillis()
        try {
            accum += delta
            if (accum >= SCAN_INTERVAL) {
                accum = 0f
                rescan(cameraPos, grid)
            }
            val dt = delta.coerceIn(0f, 0.1f)
            ambient.apply(dt)
            heavy.apply(dt)
            light.apply(dt)
            if (synthNeeded) ensureStarted(delta)
        } catch (t: Throwable) {
            Gdx.app?.error("FactoryAudio", "update gagal: ${t.message}")
        }
    }

    fun playBuildSfx() {
        if (disposed) return
        val master = V3RuntimeState.masterVolume.coerceIn(0f, 1f)
        if (!V3RuntimeState.audioSfxEnabled || master <= 0.001f) return
        if (playSample(PATH_BUILD, master * 0.8f)) return
        lastBeatMs = System.currentTimeMillis()
        buildSeq++
        ensureStarted(0f)
    }

    private fun playAlarm(master: Float) {
        if (playSample(PATH_ALARM, master * 0.85f)) return
        alarmSeq++
        ensureStarted(0f)
    }

    private fun playSample(path: String, volume: Float): Boolean = try {
        val sound = assets?.getSound(path)
        sound != null && sound.play(volume) != -1L
    } catch (t: Throwable) {
        false
    }

    private fun rescan(cameraPos: Vector3, grid: FactoryGrid) {
        val sfxOn = V3RuntimeState.audioSfxEnabled
        val bgmOn = V3RuntimeState.audioBgmEnabled
        val master = V3RuntimeState.masterVolume.coerceIn(0f, 1f)
        val tripped = V3RuntimeState.powerV3.isTripped
        val tension = V3RuntimeState.gameMode != GameMode.EASY ||
                V3RuntimeState.activeBottleneckCount > 0 ||
                tripped
        val audible = master > 0.001f

        val hasAmbient = ambient.resolve(assets)
        val hasHeavy = heavy.resolve(assets)
        val hasLight = light.resolve(assets)

        candidates.clear()
        heavyNear.clear()
        lightNear.clear()

        if (sfxOn && audible) {
            val ts = grid.tileSize
            for (m in grid.getAllMachines()) {
                if (m.type.isLogistics) continue
                if (!m.isCrafting || !m.isPowered) continue
                val c = m.coord
                if (V3RuntimeState.workers[c]?.isBroken == true) continue
                val st = V3RuntimeState.andonByCoord[c]
                if (st == AndonState.BROKEN_RED || st == AndonState.NO_POWER_GRAY) continue

                val center = c.toWorldCenter(ts)
                val dx = center.first - cameraPos.x
                val dy = 0.4f - cameraPos.y
                val dz = center.second - cameraPos.z
                val d = sqrt(dx * dx + dy * dy + dz * dz)
                if (d >= MAX_DIST) continue

                val typeName = m.type.name
                val isHeavy = HEAVY_KEYWORDS.any { typeName.contains(it) }
                if (isHeavy && hasHeavy) {
                    heavyNear.add(attenuation(d))
                } else if (!isHeavy && hasLight) {
                    lightNear.add(attenuation(d))
                } else {
                    val ord = m.type.ordinal
                    val freq = 62f + ((ord * 37) % 11) * 9.5f
                    val grit = 0.04f + (m.type.category.ordinal % 4) * 0.03f
                    val rate = (1f / m.type.baseCycleSec.coerceAtLeast(0.4f)).coerceIn(0.6f, 3.5f)
                    candidates.add(Candidate(c.x * 4096 + c.z, d, freq, grit, rate))
                }
            }
        }

        ambient.target = if (bgmOn && audible) {
            master * (if (tension) AMBIENT_TENSE else AMBIENT_CALM)
        } else 0f
        heavy.target = if (sfxOn && audible) master * HEAVY_LEVEL * clusterGain(heavyNear) else 0f
        light.target = if (sfxOn && audible) master * LIGHT_LEVEL * clusterGain(lightNear) else 0f

        if (tripped && !wasTripped && sfxOn && audible) playAlarm(master)
        wasTripped = tripped

        val voices = buildVoices()
        val synthBgm = bgmOn && !hasAmbient
        params = Params(sfxOn, synthBgm, tension, master, voices)
        synthNeeded = audible && (synthBgm || voices.count > 0)
    }

    private fun buildVoices(): VoiceSet {
        if (candidates.isEmpty()) return EMPTY_VOICES
        candidates.sortBy { it.dist }
        val n = min(MAX_VOICES, candidates.size)
        val keys = IntArray(n)
        val freqs = FloatArray(n)
        val gains = FloatArray(n)
        val grit = FloatArray(n)
        val rates = FloatArray(n)
        var total = 0f
        for (i in 0 until n) {
            val cd = candidates[i]
            keys[i] = cd.key
            freqs[i] = cd.freq
            grit[i] = cd.grit
            rates[i] = cd.rate
            gains[i] = attenuation(cd.dist) * VOICE_LEVEL
            total += gains[i]
        }
        if (total > VOICE_SUM_CAP) {
            val k = VOICE_SUM_CAP / total
            for (i in 0 until n) gains[i] *= k
        }
        return VoiceSet(n, keys, freqs, gains, grit, rates)
    }

    private fun ensureStarted(delta: Float) {
        if (thread != null || permanentlyFailed) return
        retryCooldown -= delta
        if (retryCooldown > 0f) return
        try {
            val audio = Gdx.audio
            if (audio == null) {
                failCount++
                retryCooldown = 2f
                if (failCount >= 5) permanentlyFailed = true
                return
            }
            val dev = audio.newAudioDevice(SAMPLE_RATE, true)
            val t = Thread({ runLoop(dev) }, "FactoryAudio")
            t.isDaemon = true
            thread = t
            t.start()
        } catch (t: Throwable) {
            thread = null
            failCount++
            retryCooldown = 3f
            if (failCount >= 3) permanentlyFailed = true
        }
    }

    private fun runLoop(dev: AudioDevice) {
        try {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
            } catch (_: Throwable) {
            }
            val synth = Synth()
            val buf = ShortArray(CHUNK)
            var errors = 0
            while (running) {
                val p = params
                val stale = System.currentTimeMillis() - lastBeatMs > STALE_MS
                synth.syncOneShots(buildSeq, alarmSeq, p.master)
                val live = !stale && p.master > 0.001f &&
                        (p.bgmOn || (p.sfxOn && (p.voices.count > 0 || synth.oneShotActive())))

                if (!live && synth.faded()) {
                    Thread.sleep(40)
                    continue
                }
                synth.applyVoices(p.voices)
                synth.render(buf, CHUNK, p, live)
                try {
                    dev.writeSamples(buf, 0, CHUNK)
                    errors = 0
                } catch (t: Throwable) {
                    errors++
                    if (errors > 5) break
                    Thread.sleep(50)
                }
            }
        } catch (_: InterruptedException) {
        } catch (_: Throwable) {
        } finally {
            try {
                dev.dispose()
            } catch (_: Throwable) {
            }
        }
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
        running = false
        ambient.stop()
        heavy.stop()
        light.stop()
        try {
            thread?.interrupt()
            thread?.join(600)
        } catch (_: Throwable) {
        }
        thread = null
    }
}
