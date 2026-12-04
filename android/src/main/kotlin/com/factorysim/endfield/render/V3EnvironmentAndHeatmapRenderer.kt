package com.factorysim.endfield.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.graphics.glutils.ImmediateModeRenderer20
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.factorysim.endfield.core.AndonState
import com.factorysim.endfield.core.BottleneckStatus
import com.factorysim.endfield.core.GameMode
import com.factorysim.endfield.core.V3RuntimeState
import com.factorysim.endfield.logistics.LogisticsNode
import com.factorysim.endfield.machines.MachineEntity
import com.factorysim.endfield.world.FactoryGrid
import com.factorysim.endfield.world.GridCoord

class V3EnvironmentAndHeatmapRenderer(
    private val cameraController: IsometricCameraController
) : Disposable {

    private enum class ParticleKind { SMOKE, SPARK, STEAM }

    private class Particle {
        var active = false
        var kind = ParticleKind.SMOKE
        var x = 0f
        var y = 0f
        var z = 0f
        var vx = 0f
        var vy = 0f
        var vz = 0f
        var age = 0f
        var life = 1f
        var startSize = 0.1f
        var endSize = 0.3f
        var shade = 0f
    }

    private class CloudShadow(
        var u: Float,
        var v: Float,
        val radiusX: Float,
        val radiusZ: Float,
        val speedX: Float,
        val speedZ: Float,
        val alpha: Float,
        val wobble: FloatArray
    ) {
        var x = 0f
        var z = 0f
        var placed = false
    }

    private val imm = ImmediateModeRenderer20(MAX_VERTICES, false, true, 0)
    private val particles = Array(MAX_PARTICLES) { Particle() }
    private var spawnCursor = 0
    private var time = 0f

    private val billboardRight = Vector3()
    private val billboardUp = Vector3()

    private val discCos = FloatArray(DISC_SEGMENTS + 1) {
        MathUtils.cos(MathUtils.PI2 * it / DISC_SEGMENTS)
    }
    private val discSin = FloatArray(DISC_SEGMENTS + 1) {
        MathUtils.sin(MathUtils.PI2 * it / DISC_SEGMENTS)
    }
    private val cloudCos = FloatArray(CLOUD_SEGMENTS) {
        MathUtils.cos(MathUtils.PI2 * it / CLOUD_SEGMENTS)
    }
    private val cloudSin = FloatArray(CLOUD_SEGMENTS) {
        MathUtils.sin(MathUtils.PI2 * it / CLOUD_SEGMENTS)
    }

    private val clouds = Array(CLOUD_COUNT) { index ->
        CloudShadow(
            u = (index + MathUtils.random(0.1f, 0.9f)) / CLOUD_COUNT,
            v = MathUtils.random(),
            radiusX = MathUtils.random(2.8f, 5.2f),
            radiusZ = MathUtils.random(1.8f, 3.4f),
            speedX = MathUtils.random(0.22f, 0.46f),
            speedZ = MathUtils.random(0.08f, 0.20f),
            alpha = MathUtils.random(0.11f, 0.18f),
            wobble = FloatArray(CLOUD_SEGMENTS) { MathUtils.random(0.76f, 1.18f) }
        )
    }

    private var smoothedLoad = FloatArray(0)
    private var heatmapWasActive = false

    private var floorMinX = 0f
    private var floorMaxX = 0f
    private var floorMinZ = 0f
    private var floorMaxZ = 0f
    private var originX = 0f
    private var originZ = 0f

    private val heatColor = FloatArray(3)

    fun updateAndRender(delta: Float, camera: PerspectiveCamera, grid: FactoryGrid) {
        val dt = delta.coerceIn(0f, 0.05f)
        time += dt

        updateFloorBounds(grid)
        updateClouds(dt)
        updateParticles(dt)
        emitFromMachines(dt, grid)

        billboardRight.set(camera.direction).crs(camera.up).nor()
        billboardUp.set(billboardRight).crs(camera.direction).nor()

        val gl = Gdx.gl
        gl.glEnable(GL20.GL_DEPTH_TEST)
        gl.glDepthFunc(GL20.GL_LEQUAL)
        gl.glDepthMask(false)
        gl.glDisable(GL20.GL_CULL_FACE)
        gl.glEnable(GL20.GL_BLEND)
        gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)

        val projection = camera.combined

        imm.begin(projection, GL20.GL_TRIANGLES)
        drawClouds(projection)
        drawHeatmap(dt, grid, projection)
        drawSoftParticles(projection)
        imm.end()

        gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE)
        imm.begin(projection, GL20.GL_TRIANGLES)
        drawSparks(projection)
        imm.end()

        gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        gl.glDisable(GL20.GL_BLEND)
        gl.glDisable(GL20.GL_DEPTH_TEST)
        gl.glDepthMask(true)
    }

    private fun updateFloorBounds(grid: FactoryGrid) {
        val ts = grid.tileSize
        val (ox, oz) = GridCoord(0, 0).toWorldCenter(ts)
        originX = ox
        originZ = oz
        floorMinX = ox - ts * 0.5f
        floorMinZ = oz - ts * 0.5f
        floorMaxX = floorMinX + grid.width * ts
        floorMaxZ = floorMinZ + grid.height * ts
    }

    private fun updateClouds(dt: Float) {
        for (c in clouds) {
            if (!c.placed) {
                c.x = MathUtils.lerp(floorMinX, floorMaxX, c.u)
                c.z = MathUtils.lerp(floorMinZ, floorMaxZ, c.v)
                c.placed = true
            }
            c.x += c.speedX * dt
            c.z += c.speedZ * dt

            val reachX = c.radiusX * CLOUD_MAX_WOBBLE
            val reachZ = c.radiusZ * CLOUD_MAX_WOBBLE
            if (c.x - reachX > floorMaxX) {
                c.x = floorMinX - reachX
                c.z = MathUtils.random(floorMinZ, floorMaxZ)
            }
            if (c.z - reachZ > floorMaxZ) {
                c.z = floorMinZ - reachZ
                c.x = MathUtils.random(floorMinX, floorMaxX)
            }
        }
    }

    private fun updateParticles(dt: Float) {
        for (p in particles) {
            if (!p.active) continue
            p.age += dt
            if (p.age >= p.life) {
                p.active = false
                continue
            }
            when (p.kind) {
                ParticleKind.SMOKE -> {
                    p.vx += 0.10f * dt
                    p.vz += 0.04f * dt
                    p.vy *= 1f - 0.25f * dt
                }
                ParticleKind.STEAM -> {
                    p.vx += 0.07f * dt
                    p.vy *= 1f - 0.45f * dt
                }
                ParticleKind.SPARK -> p.vy -= 6.0f * dt
            }
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.z += p.vz * dt

            if (p.kind == ParticleKind.SPARK && p.y < 0.04f) {
                p.y = 0.04f
                p.vy = -p.vy * 0.35f
                p.vx *= 0.6f
                p.vz *= 0.6f
            }
        }
    }

    private fun emitFromMachines(dt: Float, grid: FactoryGrid) {
        val total = grid.width * grid.height
        if (total <= 0 || dt <= 0f) return

        val start = MathUtils.random(total - 1)
        for (i in 0 until total) {
            val index = (start + i) % total
            val cell = grid.getCellXZ(index % grid.width, index / grid.width) ?: continue
            val machine = cell.machine ?: continue
            if (!isRunning(machine)) continue

            val x = originX + machine.coord.x * grid.tileSize
            val z = originZ + machine.coord.z * grid.tileSize

            when (machine.type.name) {
                "SMELTER", "POWER_GENERATOR", "INCINERATOR" ->
                    if (MathUtils.random() < SMOKE_RATE * dt) spawnSmoke(x, 1.25f, z)

                "ASSEMBLER", "CRUSHER" ->
                    if (MathUtils.random() < SPARK_BURST_RATE * dt) spawnSparkBurst(x, 0.95f, z)

                "CHEMICAL_MIXER" ->
                    if (MathUtils.random() < STEAM_RATE * dt) spawnSteam(x, 1.15f, z)
            }
        }
    }

    private fun isRunning(machine: MachineEntity): Boolean {
        val andon = V3RuntimeState.andonByCoord[machine.coord]
        return if (andon != null) {
            andon == AndonState.RUNNING_GREEN && machine.isPowered
        } else {
            machine.isPowered && machine.isCrafting
        }
    }

    private fun obtainParticle(): Particle? {
        for (i in 0 until MAX_PARTICLES) {
            val index = (spawnCursor + i) % MAX_PARTICLES
            val p = particles[index]
            if (!p.active) {
                spawnCursor = (index + 1) % MAX_PARTICLES
                p.active = true
                p.age = 0f
                return p
            }
        }
        return null
    }

    private fun spawnSmoke(x: Float, y: Float, z: Float) {
        val p = obtainParticle() ?: return
        p.kind = ParticleKind.SMOKE
        p.x = x + MathUtils.random(-0.12f, 0.12f)
        p.y = y
        p.z = z + MathUtils.random(-0.12f, 0.12f)
        p.vx = MathUtils.random(-0.05f, 0.08f)
        p.vy = MathUtils.random(0.45f, 0.70f)
        p.vz = MathUtils.random(-0.06f, 0.06f)
        p.life = MathUtils.random(1.8f, 2.8f)
        p.startSize = MathUtils.random(0.08f, 0.13f)
        p.endSize = MathUtils.random(0.32f, 0.48f)
        p.shade = MathUtils.random(0.18f, 0.30f)
    }

    private fun spawnSteam(x: Float, y: Float, z: Float) {
        val p = obtainParticle() ?: return
        p.kind = ParticleKind.STEAM
        p.x = x + MathUtils.random(-0.10f, 0.10f)
        p.y = y
        p.z = z + MathUtils.random(-0.10f, 0.10f)
        p.vx = MathUtils.random(-0.06f, 0.06f)
        p.vy = MathUtils.random(0.70f, 1.05f)
        p.vz = MathUtils.random(-0.06f, 0.06f)
        p.life = MathUtils.random(1.1f, 1.8f)
        p.startSize = MathUtils.random(0.07f, 0.11f)
        p.endSize = MathUtils.random(0.28f, 0.40f)
        p.shade = MathUtils.random(0.86f, 0.96f)
    }

    private fun spawnSparkBurst(x: Float, y: Float, z: Float) {
        val originOffsetX = MathUtils.random(-0.25f, 0.25f)
        val originOffsetZ = MathUtils.random(-0.25f, 0.25f)
        repeat(MathUtils.random(4, 7)) {
            val p = obtainParticle() ?: return
            val angle = MathUtils.random(0f, MathUtils.PI2)
            val speed = MathUtils.random(0.5f, 1.4f)
            p.kind = ParticleKind.SPARK
            p.x = x + originOffsetX
            p.y = y
            p.z = z + originOffsetZ
            p.vx = MathUtils.cos(angle) * speed
            p.vy = MathUtils.random(0.8f, 2.1f)
            p.vz = MathUtils.sin(angle) * speed
            p.life = MathUtils.random(0.30f, 0.65f)
            p.startSize = MathUtils.random(0.018f, 0.030f)
            p.endSize = 0.006f
            p.shade = MathUtils.random()
        }
    }

    private fun drawClouds(projection: Matrix4) {
        val zoomFade = (cameraController.distance / 20f).coerceIn(0.7f, 1.15f)
        val r = 0.07f
        val g = 0.10f
        val b = 0.18f

        for (c in clouds) {
            val alpha = c.alpha * zoomFade
            for (i in 0 until CLOUD_SEGMENTS) {
                val j = (i + 1) % CLOUD_SEGMENTS
                val outerX0 = cloudCos[i] * c.radiusX * c.wobble[i]
                val outerZ0 = cloudSin[i] * c.radiusZ * c.wobble[i]
                val outerX1 = cloudCos[j] * c.radiusX * c.wobble[j]
                val outerZ1 = cloudSin[j] * c.radiusZ * c.wobble[j]

                ensureCapacity(9, projection)

                floorVertex(c.x, c.z, r, g, b, alpha)
                floorVertex(c.x + outerX0 * CLOUD_CORE, c.z + outerZ0 * CLOUD_CORE, r, g, b, alpha)
                floorVertex(c.x + outerX1 * CLOUD_CORE, c.z + outerZ1 * CLOUD_CORE, r, g, b, alpha)

                floorVertex(c.x + outerX0 * CLOUD_CORE, c.z + outerZ0 * CLOUD_CORE, r, g, b, alpha)
                floorVertex(c.x + outerX0, c.z + outerZ0, r, g, b, 0f)
                floorVertex(c.x + outerX1, c.z + outerZ1, r, g, b, 0f)

                floorVertex(c.x + outerX0 * CLOUD_CORE, c.z + outerZ0 * CLOUD_CORE, r, g, b, alpha)
                floorVertex(c.x + outerX1, c.z + outerZ1, r, g, b, 0f)
                floorVertex(c.x + outerX1 * CLOUD_CORE, c.z + outerZ1 * CLOUD_CORE, r, g, b, alpha)
            }
        }
    }

    private fun floorVertex(x: Float, z: Float, r: Float, g: Float, b: Float, a: Float) {
        vertex(
            x.coerceIn(floorMinX, floorMaxX),
            CLOUD_Y,
            z.coerceIn(floorMinZ, floorMaxZ),
            r, g, b, a
        )
    }

    private fun drawHeatmap(dt: Float, grid: FactoryGrid, projection: Matrix4) {
        val active = V3RuntimeState.heatmapEnabled && V3RuntimeState.gameMode != GameMode.EASY
        if (!active) {
            heatmapWasActive = false
            return
        }

        val total = grid.width * grid.height
        if (smoothedLoad.size != total) {
            smoothedLoad = FloatArray(total) { -1f }
        } else if (!heatmapWasActive) {
            smoothedLoad.fill(-1f)
        }
        heatmapWasActive = true

        val blend = (dt * 4f).coerceIn(0f, 1f)
        val ts = grid.tileSize
        val outer = ts * 0.49f
        val inner = ts * 0.40f

        for (gz in 0 until grid.height) {
            for (gx in 0 until grid.width) {
                val index = gz * grid.width + gx
                val cell = grid.getCellXZ(gx, gz)
                val machine = cell?.machine
                val node = cell?.logistics

                val target = when {
                    machine != null -> machineLoad(machine)
                    node != null -> logisticsLoad(node)
                    else -> -1f
                }
                if (target < 0f) {
                    smoothedLoad[index] = -1f
                    continue
                }

                val previous = smoothedLoad[index]
                val load = if (previous < 0f) target else previous + (target - previous) * blend
                smoothedLoad[index] = load

                computeHeatColor(load)
                val pulse = if (load > 0.85f) 0.85f + 0.15f * MathUtils.sin(time * 5f) else 1f

                drawHeatTile(
                    originX + gx * ts,
                    originZ + gz * ts,
                    inner,
                    outer,
                    0.36f * pulse,
                    0.78f * pulse,
                    projection
                )
            }
        }
    }

    private fun machineLoad(machine: MachineEntity): Float {
        val broken = V3RuntimeState.workers[machine.coord]?.isBroken == true ||
            V3RuntimeState.andonByCoord[machine.coord] == AndonState.BROKEN_RED
        if (broken) return 1f

        val busy = if (machine.totalTimeWindow > 0f) {
            (machine.activeTimeWindow / machine.totalTimeWindow).coerceIn(0f, 1f)
        } else {
            0f
        }
        val queued = maxOf(machine.inputTotal(), machine.outputTotal())
        val queueFill = (queued / MACHINE_BUFFER_CAPACITY).coerceIn(0f, 1f)

        var load = maxOf(busy * 0.75f, queueFill)
        if (machine.metrics.status == BottleneckStatus.BOTTLENECK_RED) {
            load = maxOf(load, 0.95f)
        }
        return load
    }

    private fun logisticsLoad(node: LogisticsNode): Float {
        if (node.isJammed || node.metrics.status == BottleneckStatus.BOTTLENECK_RED) return 1f
        return (node.itemsOnBelt.size / BELT_ITEM_CAPACITY).coerceIn(0f, 1f)
    }

    private fun computeHeatColor(load: Float) {
        val toYellow = ((load - 0.40f) / 0.20f).coerceIn(0f, 1f)
        val toRed = ((load - 0.78f) / 0.14f).coerceIn(0f, 1f)

        val r = MathUtils.lerp(0.14f, 1.00f, toYellow)
        val g = MathUtils.lerp(0.84f, 0.83f, toYellow)
        val b = MathUtils.lerp(0.32f, 0.08f, toYellow)

        heatColor[0] = MathUtils.lerp(r, 0.95f, toRed)
        heatColor[1] = MathUtils.lerp(g, 0.16f, toRed)
        heatColor[2] = MathUtils.lerp(b, 0.14f, toRed)
    }

    private fun drawHeatTile(
        cx: Float,
        cz: Float,
        inner: Float,
        outer: Float,
        fillAlpha: Float,
        edgeAlpha: Float,
        projection: Matrix4
    ) {
        ensureCapacity(30, projection)
        flatRect(cx - inner, cz - inner, cx + inner, cz + inner, fillAlpha)
        flatRect(cx - outer, cz - outer, cx + outer, cz - inner, edgeAlpha)
        flatRect(cx - outer, cz + inner, cx + outer, cz + outer, edgeAlpha)
        flatRect(cx - outer, cz - inner, cx - inner, cz + inner, edgeAlpha)
        flatRect(cx + inner, cz - inner, cx + outer, cz + inner, edgeAlpha)
    }

    private fun flatRect(x0: Float, z0: Float, x1: Float, z1: Float, a: Float) {
        val r = heatColor[0]
        val g = heatColor[1]
        val b = heatColor[2]
        vertex(x0, HEATMAP_Y, z0, r, g, b, a)
        vertex(x0, HEATMAP_Y, z1, r, g, b, a)
        vertex(x1, HEATMAP_Y, z1, r, g, b, a)
        vertex(x0, HEATMAP_Y, z0, r, g, b, a)
        vertex(x1, HEATMAP_Y, z1, r, g, b, a)
        vertex(x1, HEATMAP_Y, z0, r, g, b, a)
    }

    private fun drawSoftParticles(projection: Matrix4) {
        for (p in particles) {
            if (!p.active || p.kind == ParticleKind.SPARK) continue

            val t = (p.age / p.life).coerceIn(0f, 1f)
            val size = MathUtils.lerp(p.startSize, p.endSize, t)
            val fade = (t * 6f).coerceAtMost(1f) * (1f - t)

            if (p.kind == ParticleKind.SMOKE) {
                drawPuff(p, size, p.shade, p.shade, p.shade + 0.03f, 0.72f * fade, projection)
            } else {
                drawPuff(p, size, p.shade * 0.90f, p.shade, 1f, 0.55f * fade, projection)
            }
        }
    }

    private fun drawPuff(
        p: Particle,
        size: Float,
        r: Float,
        g: Float,
        b: Float,
        a: Float,
        projection: Matrix4
    ) {
        val core = size * 0.55f
        ensureCapacity(DISC_SEGMENTS * 9, projection)
        for (i in 0 until DISC_SEGMENTS) {
            val c0 = discCos[i]
            val s0 = discSin[i]
            val c1 = discCos[i + 1]
            val s1 = discSin[i + 1]

            vertex(p.x, p.y, p.z, r, g, b, a)
            billboardVertex(p, c0 * core, s0 * core, r, g, b, a)
            billboardVertex(p, c1 * core, s1 * core, r, g, b, a)

            billboardVertex(p, c0 * core, s0 * core, r, g, b, a)
            billboardVertex(p, c0 * size, s0 * size, r, g, b, 0f)
            billboardVertex(p, c1 * size, s1 * size, r, g, b, 0f)

            billboardVertex(p, c0 * core, s0 * core, r, g, b, a)
            billboardVertex(p, c1 * size, s1 * size, r, g, b, 0f)
            billboardVertex(p, c1 * core, s1 * core, r, g, b, a)
        }
    }

    private fun drawSparks(projection: Matrix4) {
        for (p in particles) {
            if (!p.active || p.kind != ParticleKind.SPARK) continue

            val t = (p.age / p.life).coerceIn(0f, 1f)
            val size = MathUtils.lerp(p.startSize, p.endSize, t)
            val alpha = 1f - t * t
            val heat = (t + p.shade * 0.35f).coerceIn(0f, 1f)
            val g = MathUtils.lerp(0.95f, 0.46f, heat)
            val b = MathUtils.lerp(0.45f, 0.05f, heat)

            ensureCapacity(9, projection)

            billboardVertex(p, -size, 0f, 1f, g, b, alpha)
            billboardVertex(p, 0f, size, 1f, g, b, alpha)
            billboardVertex(p, size, 0f, 1f, g, b, alpha)
            billboardVertex(p, -size, 0f, 1f, g, b, alpha)
            billboardVertex(p, size, 0f, 1f, g, b, alpha)
            billboardVertex(p, 0f, -size, 1f, g, b, alpha)

            billboardVertex(p, -size * 0.6f, 0f, 1f, g, b, alpha * 0.8f)
            billboardVertex(p, size * 0.6f, 0f, 1f, g, b, alpha * 0.8f)
            vertex(
                p.x - p.vx * SPARK_TRAIL_SEC,
                p.y - p.vy * SPARK_TRAIL_SEC,
                p.z - p.vz * SPARK_TRAIL_SEC,
                1f, g, b, 0f
            )
        }
    }

    private fun billboardVertex(
        p: Particle,
        offsetRight: Float,
        offsetUp: Float,
        r: Float,
        g: Float,
        b: Float,
        a: Float
    ) {
        vertex(
            p.x + billboardRight.x * offsetRight + billboardUp.x * offsetUp,
            p.y + billboardRight.y * offsetRight + billboardUp.y * offsetUp,
            p.z + billboardRight.z * offsetRight + billboardUp.z * offsetUp,
            r, g, b, a
        )
    }

    private fun vertex(x: Float, y: Float, z: Float, r: Float, g: Float, b: Float, a: Float) {
        imm.color(r, g, b, a)
        imm.vertex(x, y, z)
    }

    private fun ensureCapacity(vertexCount: Int, projection: Matrix4) {
        if (imm.numVertices + vertexCount > imm.maxVertices) {
            imm.end()
            imm.begin(projection, GL20.GL_TRIANGLES)
        }
    }

    override fun dispose() {
        imm.dispose()
    }

    private companion object {
        const val MAX_PARTICLES = 180
        const val MAX_VERTICES = 12000
        const val DISC_SEGMENTS = 8

        const val CLOUD_COUNT = 6
        const val CLOUD_SEGMENTS = 20
        const val CLOUD_CORE = 0.55f
        const val CLOUD_MAX_WOBBLE = 1.18f
        const val CLOUD_Y = 0.015f
        const val HEATMAP_Y = 0.022f

        const val SMOKE_RATE = 4.0f
        const val STEAM_RATE = 5.0f
        const val SPARK_BURST_RATE = 1.8f
        const val SPARK_TRAIL_SEC = 0.05f

        const val MACHINE_BUFFER_CAPACITY = 10f
        const val BELT_ITEM_CAPACITY = 3f
    }
}
