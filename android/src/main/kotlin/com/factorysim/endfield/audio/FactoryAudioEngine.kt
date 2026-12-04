package com.factorysim.endfield.audio

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.audio.AudioDevice
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.factorysim.endfield.core.AndonState
import com.factorysim.endfield.core.GameMode
import com.factorysim.endfield.core.V3RuntimeState
import com.factorysim.endfield.world.FactoryGrid
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.tanh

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

    var bgmGain = 0f
    var sfxGain = 0f
    var masterGain = 0f
    var layer2Gain = 0f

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

    private var rng = 0x2F6E2B1

    fun faded(): Boolean = bgmGain < 1e-3f && sfxGain < 1e-3f && layer2Gain < 1e-3f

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

    fun render(out: ShortArray, n: Int, p: Params, live: Boolean) {
        val bgmT = if (live && p.bgmOn) BGM_LEVEL else 0f
        val sfxT = if (live && p.sfxOn) 1f else 0f
        val l2T = if (p.layer2On) 1f else 0f
        val masterT = if (p.master < 0f) 0f else if (p.master > 1f) 1f else p.master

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

            val mix = (padOut + pulse * layer2Gain) * bgmGain + sfx * sfxGain * 0.8f
            val x = tanh(mix * masterGain)
            out[i] = (x * 30000f).toInt().toShort()
        }
    }
}

class FactoryAudioEngine : Disposable {

    @Volatile private var running = true
    @Volatile private var params: Params = Params(true, true, false, 0.8f, EMPTY_VOICES)
    @Volatile private var lastBeatMs: Long = 0L

    private var thread: Thread? = null
    private var disposed = false
    private var permanentlyFailed = false
    private var failCount = 0
    private var retryCooldown = 0f
    private var accum = 1f
    private val candidates = ArrayList<Candidate>()

    fun update(delta: Float, cameraPos: Vector3, grid: FactoryGrid) {
        if (disposed) return
        lastBeatMs = System.currentTimeMillis()
        try {
            ensureStarted(delta)
            accum += delta
            if (accum < 0.1f) return
            accum = 0f
            params = buildParams(cameraPos, grid)
        } catch (t: Throwable) {
        }
    }

    private fun buildParams(cameraPos: Vector3, grid: FactoryGrid): Params {
        val sfxOn = V3RuntimeState.audioSfxEnabled
        val bgmOn = V3RuntimeState.audioBgmEnabled
        val master = V3RuntimeState.masterVolume
        val layer2 = V3RuntimeState.gameMode != GameMode.EASY ||
                V3RuntimeState.activeBottleneckCount > 0 ||
                V3RuntimeState.powerV3.isTripped

        var voices = EMPTY_VOICES
        if (sfxOn && master > 0.001f) {
            candidates.clear()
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

                val ord = m.type.ordinal
                val freq = 62f + ((ord * 37) % 11) * 9.5f
                val grit = 0.04f + (m.type.category.ordinal % 4) * 0.03f
                val rate = (1f / m.type.baseCycleSec.coerceAtLeast(0.4f)).coerceIn(0.6f, 3.5f)
                candidates.add(Candidate(c.x * 4096 + c.z, d, freq, grit, rate))
            }
            if (candidates.isNotEmpty()) {
                candidates.sortBy { it.dist }
                val n = minOf(MAX_VOICES, candidates.size)
                val keys = IntArray(n)
                val freqs = FloatArray(n)
                val gains = FloatArray(n)
                val grit = FloatArray(n)
                val rates = FloatArray(n)
                var total = 0f
                for (i in 0 until n) {
                    val cd = candidates[i]
                    val a = if (cd.dist <= REF_DIST) 1f else {
                        val t = (MAX_DIST - cd.dist) / (MAX_DIST - REF_DIST)
                        t * t
                    }
                    keys[i] = cd.key
                    freqs[i] = cd.freq
                    grit[i] = cd.grit
                    rates[i] = cd.rate
                    gains[i] = a * VOICE_LEVEL
                    total += gains[i]
                }
                if (total > VOICE_SUM_CAP) {
                    val k = VOICE_SUM_CAP / total
                    for (i in 0 until n) gains[i] *= k
                }
                voices = VoiceSet(n, keys, freqs, gains, grit, rates)
            }
        }
        return Params(sfxOn, bgmOn, layer2, master, voices)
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
                val live = !stale && p.master > 0.001f &&
                        (p.bgmOn || (p.sfxOn && p.voices.count > 0))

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
        try {
            thread?.interrupt()
            thread?.join(600)
        } catch (_: Throwable) {
        }
        thread = null
    }
}
