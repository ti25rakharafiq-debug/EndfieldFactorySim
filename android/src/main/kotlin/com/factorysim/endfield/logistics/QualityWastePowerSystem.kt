package com.factorysim.endfield.logistics

import com.factorysim.endfield.core.CheatFlags
import com.factorysim.endfield.core.Direction
import com.factorysim.endfield.core.GameMode
import com.factorysim.endfield.core.HistoricalSample
import com.factorysim.endfield.core.MachineType
import com.factorysim.endfield.core.RecipeRegistry
import com.factorysim.endfield.core.V3RuntimeState
import com.factorysim.endfield.core.WasteMetrics
import com.factorysim.endfield.world.FactoryGrid
import com.factorysim.endfield.world.GridCoord
import kotlin.math.max
import kotlin.math.min

class QualityWastePowerSystem(private val grid: FactoryGrid) {

    private enum class Kind { INCINERATOR, QC, STORAGE, SPLITTER, BUFFER, SUBSTATION, PRODUCER, OTHER }

    var autoEmitWaste: Boolean = true
    var autoInspectOutput: Boolean = true
    var enforceBlackoutOnGrid: Boolean = true

    var tripDurationSec: Float = DEFAULT_TRIP_SEC
    var onGridTripped: (() -> Unit)? = null
    var onMinuteSample: ((HistoricalSample) -> Unit)? = null

    val isBlackout: Boolean get() = V3RuntimeState.powerV3.isTripped
    val isSurgeActive: Boolean get() = V3RuntimeState.powerV3.inrushTimerSec > 0f

    private val rng = java.util.Random()
    private val kindCache = HashMap<MachineType, Kind>()

    private var clock = 0f
    private var scanTimer = 0f
    private var firstScan = true
    private var pruneTimer = 0f
    private var sampleTimer = 0f
    private var surgeCooldown = 0f
    private var prevGenKw = -1f
    private var lastScanActive = -1

    private val sinkRateByCoord = HashMap<GridCoord, Float>()
    private val rejectDirByNode = HashMap<GridCoord, Direction>()
    private val defectBornAt = HashMap<Int, Float>()
    /** Item yang sudah diinspeksi. Berurutan supaya yang tertua dibuang lebih dulu. */
    private val inspectedBeltIds = LinkedHashSet<Long>()
    private val countedRejectIds = HashSet<Long>()

    private var goodWindow = 0
    private var defectWindow = 0
    private var rejectWindow = 0
    private var wasteEmittedWindow = 0f
    private var powerAccum = 0f

    fun update(delta: Float, baseGenKw: Float, baseUseKw: Float) {
        val dt = delta.coerceIn(0f, MAX_DT)
        val state = V3RuntimeState
        val mode = state.gameMode
        clock += dt

        state.powerV3.baseGeneratedKw = baseGenKw
        state.powerV3.baseConsumedKw = baseUseKw

        scanTimer += dt
        if (firstScan || scanTimer >= SCAN_INTERVAL_SEC) {
            firstScan = false
            scanTimer = 0f
            rescan(mode)
        }

        if (mode == GameMode.HARDCORE) {
            updatePower(dt, baseGenKw, baseUseKw)
        } else {
            releasePowerV3()
        }

        if (mode != GameMode.EASY) {
            updateWaste(dt, mode)
        }

        if (mode == GameMode.HARDCORE) {
            inspectOutputs()
            routeDefects()
            pruneDefects(dt)
        }

        updateSampling(dt, baseUseKw)
        prevGenKw = baseGenKw
    }

    fun rollSixSigmaDefect(coord: GridCoord, itemId: Int): Boolean {
        val state = V3RuntimeState
        if (state.gameMode != GameMode.HARDCORE) return false
        if (state.defectItemIds.contains(itemId)) return true

        val defective = rng.nextFloat() < defectProbability(coord)
        if (defective) {
            state.defectItemIds.add(itemId)
            defectBornAt[itemId] = clock
            state.totalDefectItems += 1
            defectWindow += 1
        } else {
            state.totalGoodItems += 1
            goodWindow += 1
        }
        return defective
    }

    fun defectProbability(coord: GridCoord): Float {
        val health = machineHealth(coord)
        val worker = V3RuntimeState.workers[coord]
        var p = BASE_DEFECT_RATE + (1f - health) * HEALTH_DEFECT_WEIGHT
        if (worker != null) {
            if (worker.isBroken) p += BROKEN_DEFECT_BONUS
            val stamina = worker.staminaPercent
            if (stamina < FATIGUE_STAMINA_THRESHOLD) {
                val deficit = (FATIGUE_STAMINA_THRESHOLD - stamina) / FATIGUE_STAMINA_THRESHOLD
                p += FATIGUE_BASE_BONUS + deficit.coerceIn(0f, 1f) * FATIGUE_SCALE_BONUS
            }
        }
        return p.coerceIn(0f, MAX_DEFECT_RATE)
    }

    fun registerMachineWaste(coord: GridCoord, solid: Float, liquid: Float) {
        if (V3RuntimeState.gameMode == GameMode.EASY) return
        val s = max(0f, solid)
        val l = max(0f, liquid)
        if (s <= 0f && l <= 0f) return
        val w = V3RuntimeState.wasteByCoord.getOrPut(coord) { WasteMetrics() }
        val hardCap = max(1f, w.maxWasteCapacity) * OVERFLOW_HARD_CAP_MULT
        w.solidWasteStored = min(hardCap, w.solidWasteStored + s)
        w.liquidWasteStored = min(hardCap, w.liquidWasteStored + l)
        wasteEmittedWindow += s + l
    }

    fun triggerInrushSurge(durationSec: Float = 3f) {
        if (V3RuntimeState.gameMode != GameMode.HARDCORE) return
        if (CheatFlags.infinitePower) return
        val p = V3RuntimeState.powerV3
        if (p.isTripped || durationSec <= 0f) return
        p.inrushMultiplier = INRUSH_MULTIPLIER
        p.inrushTimerSec = max(p.inrushTimerSec, durationSec)
    }

    fun resetGridTrip() {
        val p = V3RuntimeState.powerV3
        p.isTripped = false
        p.tripCooldownSec = 0f
        p.inrushMultiplier = 1f
        p.inrushTimerSec = 0f
        p.capacitorChargeKj = max(p.capacitorChargeKj, p.maxCapacitorKj * MANUAL_RESET_FILL)
        grid.syncPowerFlags()
        surgeCooldown = AUTO_SURGE_LOCKOUT_SEC
        triggerInrushSurge(DEFAULT_SURGE_SEC)
    }

    fun resetInternalState() {
        sinkRateByCoord.clear()
        rejectDirByNode.clear()
        defectBornAt.clear()
        inspectedBeltIds.clear()
        countedRejectIds.clear()
        kindCache.clear()
        clock = 0f
        scanTimer = 0f
        firstScan = true
        pruneTimer = 0f
        sampleTimer = 0f
        surgeCooldown = 0f
        prevGenKw = -1f
        lastScanActive = -1
        goodWindow = 0
        defectWindow = 0
        rejectWindow = 0
        wasteEmittedWindow = 0f
        powerAccum = 0f
    }

    private fun releasePowerV3() {
        val p = V3RuntimeState.powerV3
        p.inrushMultiplier = 1f
        p.inrushTimerSec = 0f
        p.isTripped = false
        p.tripCooldownSec = 0f
    }

    private fun updatePower(dt: Float, gen: Float, use: Float) {
        val p = V3RuntimeState.powerV3
        if (surgeCooldown > 0f) surgeCooldown -= dt
        p.capacitorChargeKj = p.capacitorChargeKj.coerceIn(0f, p.maxCapacitorKj)

        if (CheatFlags.infinitePower) {
            p.inrushMultiplier = 1f
            p.inrushTimerSec = 0f
            p.isTripped = false
            p.tripCooldownSec = 0f
            return
        }

        if (p.isTripped) {
            p.inrushMultiplier = 1f
            p.inrushTimerSec = 0f
            p.capacitorChargeKj = min(p.maxCapacitorKj, p.capacitorChargeKj + max(0f, gen) * BLACKOUT_CHARGE_RATIO * dt)
            p.tripCooldownSec -= dt
            if (p.tripCooldownSec <= 0f) {
                recoverFromTrip()
            } else if (enforceBlackoutOnGrid) {
                grid.setAllPowered(false)
            }
            return
        }

        if (prevGenKw >= 0f && prevGenKw <= 0.01f && gen > 0.01f && use > 0.01f) autoSurge()

        val headroomKw = max(0f, gen - use)
        if (p.inrushMultiplier > 1f && p.inrushTimerSec > 0f) {
            val extraKw = use * (p.inrushMultiplier - 1f)
            val unabsorbedKw = max(0f, extraKw - headroomKw)
            val needKj = unabsorbedKw * dt
            if (needKj > p.capacitorChargeKj) {
                tripGrid()
                return
            }
            p.capacitorChargeKj -= needKj
            p.inrushTimerSec -= dt
            if (p.inrushTimerSec <= 0f) {
                p.inrushTimerSec = 0f
                p.inrushMultiplier = 1f
            }
        } else {
            p.inrushMultiplier = 1f
            p.inrushTimerSec = 0f
            p.capacitorChargeKj = min(p.maxCapacitorKj, p.capacitorChargeKj + headroomKw * CAP_CHARGE_RATIO * dt)
        }
    }

    private fun tripGrid() {
        val p = V3RuntimeState.powerV3
        p.isTripped = true
        p.tripCooldownSec = tripDurationSec
        p.inrushMultiplier = 1f
        p.inrushTimerSec = 0f
        p.capacitorChargeKj = 0f
        if (enforceBlackoutOnGrid) grid.setAllPowered(false)
        onGridTripped?.invoke()
    }

    private fun recoverFromTrip() {
        val p = V3RuntimeState.powerV3
        p.isTripped = false
        p.tripCooldownSec = 0f
        grid.syncPowerFlags()
        surgeCooldown = AUTO_SURGE_LOCKOUT_SEC
        triggerInrushSurge(DEFAULT_SURGE_SEC)
    }

    private fun autoSurge() {
        val p = V3RuntimeState.powerV3
        if (surgeCooldown > 0f || p.inrushTimerSec > 0f || p.isTripped) return
        surgeCooldown = AUTO_SURGE_LOCKOUT_SEC
        triggerInrushSurge(DEFAULT_SURGE_SEC)
    }

    private fun rescan(mode: GameMode) {
        val state = V3RuntimeState
        val machines = grid.getAllMachines()
        val nodes = grid.getAllLogistics()

        var buffers = 0
        var substations = 0
        var active = 0
        for (m in machines) {
            when (kindOf(m.type)) {
                Kind.BUFFER -> buffers++
                Kind.SUBSTATION -> substations++
                Kind.PRODUCER -> if (m.isCrafting && m.isPowered) active++
                else -> {}
            }
        }
        for (n in nodes) {
            when (kindOf(n.type)) {
                Kind.BUFFER -> buffers++
                Kind.SUBSTATION -> substations++
                else -> {}
            }
        }

        val p = state.powerV3
        p.maxCapacitorKj = BASE_MAX_CAPACITOR_KJ + buffers * BUFFER_CAPACITY_KJ + substations * SUBSTATION_CAPACITY_KJ
        if (p.capacitorChargeKj > p.maxCapacitorKj) p.capacitorChargeKj = p.maxCapacitorKj

        if (mode == GameMode.HARDCORE && lastScanActive >= 0 && active - lastScanActive >= SIMULTANEOUS_START_COUNT) {
            autoSurge()
        }
        lastScanActive = active

        sinkRateByCoord.clear()
        if (mode != GameMode.EASY) {
            val iterator = state.wasteByCoord.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                val cell = grid.getCell(entry.key)
                if (cell == null || (cell.machine == null && cell.logistics == null)) {
                    iterator.remove()
                    continue
                }
                val w = entry.value
                if (w.solidWasteStored > 0.001f || w.liquidWasteStored > 0.001f) {
                    val rate = sinkRateFor(entry.key)
                    if (rate > 0f) sinkRateByCoord[entry.key] = rate
                }
            }
        }

        rejectDirByNode.clear()
        if (mode == GameMode.HARDCORE) {
            for (n in nodes) {
                val kind = kindOf(n.type)
                if (kind != Kind.SPLITTER && kind != Kind.QC) continue
                val dir = findRejectDirection(n, allowQc = kind == Kind.SPLITTER)
                if (dir != null) rejectDirByNode[n.coord] = dir
            }
        }
    }

    private fun updateWaste(dt: Float, mode: GameMode) {
        val state = V3RuntimeState
        val blackout = mode == GameMode.HARDCORE && state.powerV3.isTripped

        if (autoEmitWaste && !blackout) emitWaste(dt)

        var overflowFraction = 0f
        for ((coord, w) in state.wasteByCoord) {
            val cap = max(1f, w.maxWasteCapacity)
            val rate = sinkRateByCoord[coord] ?: 0f
            if (rate > 0f && !blackout) {
                val takeSolid = min(w.solidWasteStored, rate * dt)
                val takeLiquid = min(w.liquidWasteStored, rate * dt)
                w.solidWasteStored -= takeSolid
                w.liquidWasteStored -= takeLiquid
                w.totalProcessed += takeSolid + takeLiquid
            }
            val hardCap = cap * OVERFLOW_HARD_CAP_MULT
            if (w.solidWasteStored > hardCap) w.solidWasteStored = hardCap
            if (w.liquidWasteStored > hardCap) w.liquidWasteStored = hardCap
            val over = max(0f, w.solidWasteStored - cap) + max(0f, w.liquidWasteStored - cap)
            if (over > 0f) overflowFraction += over / cap
        }

        if (overflowFraction > 0f) {
            state.factoryReputation -= REPUTATION_LOSS_PER_SEC * overflowFraction * dt
        } else if (state.factoryReputation < 100f) {
            state.factoryReputation += REPUTATION_RECOVER_PER_SEC * dt
        }
        state.factoryReputation = state.factoryReputation.coerceIn(0f, 100f)
    }

    private fun emitWaste(dt: Float) {
        for (m in grid.getAllMachines()) {
            if (kindOf(m.type) != Kind.PRODUCER) continue
            if (!m.isCrafting || !m.isPowered) continue
            val kw = m.type.powerKw
            val solid = (WASTE_SOLID_PER_KW * kw + WASTE_SOLID_BASE) * dt
            val liquid = (WASTE_LIQUID_PER_KW * kw + WASTE_LIQUID_BASE) * dt
            registerMachineWaste(m.coord, solid, liquid)
        }
    }

    private fun sinkRateFor(coord: GridCoord): Float {
        var best = rateOfCell(coord)
        for (dir in Direction.values()) {
            val nc = coord.step(dir)
            val cell = grid.getCell(nc) ?: continue
            best = max(best, rateOfCell(nc))
            val node = cell.logistics ?: continue
            best = max(best, followChainForSink(node))
            if (best >= SINK_INCINERATOR_RATE) break
        }
        return best
    }

    private fun followChainForSink(start: LogisticsNode): Float {
        var cur: LogisticsNode? = start
        var hops = 0
        var best = 0f
        while (cur != null && hops < MAX_CHAIN_HOPS) {
            best = max(best, rateOfCell(cur.coord))
            val target = cur.targetMachine
            if (target != null) best = max(best, rateOfCell(target.coord))
            val ahead = cur.coord.step(cur.facing)
            best = max(best, rateOfCell(ahead))
            if (best >= SINK_INCINERATOR_RATE) break
            cur = cur.nextNode ?: grid.getCell(ahead)?.logistics
            hops++
        }
        return best
    }

    private fun rateOfCell(coord: GridCoord): Float {
        val cell = grid.getCell(coord) ?: return 0f
        val powered = CheatFlags.infinitePower || cell.isPowered || (cell.machine?.isPowered ?: false)
        var rate = 0f
        val machine = cell.machine
        if (machine != null) rate = max(rate, sinkRateOfKind(kindOf(machine.type), powered))
        val node = cell.logistics
        if (node != null) rate = max(rate, sinkRateOfKind(kindOf(node.type), powered))
        return rate
    }

    private fun sinkRateOfKind(kind: Kind, powered: Boolean): Float = when (kind) {
        Kind.INCINERATOR -> if (powered) SINK_INCINERATOR_RATE else 0f
        Kind.QC -> if (powered) SINK_QC_RATE else 0f
        Kind.STORAGE -> SINK_STORAGE_RATE
        else -> 0f
    }

    /**
     * Satu-satunya tempat roll Six Sigma: tiap item hasil mesin di-roll tepat satu kali.
     * Dipanggil juga setiap langkah simulasi agar item tidak terlewat pada kecepatan tinggi.
     */
    internal fun inspectOutputs() {
        if (!autoInspectOutput || V3RuntimeState.gameMode != GameMode.HARDCORE) return
        for (m in grid.getAllMachines()) {
            if (kindOf(m.type) != Kind.PRODUCER) continue
            val out = m.outputNode ?: grid.getCell(m.coord.step(m.facing))?.logistics ?: continue
            if (out.itemsOnBelt.isEmpty()) continue
            val recipes = RecipeRegistry.getRecipesFor(m.type)
            for (item in out.itemsOnBelt) {
                // Bahan yang sekadar lewat di depan mesin bukan hasil produksinya.
                if (item.material.tier <= 1 || recipes.none { it.output == item.material }) continue
                if (!inspectedBeltIds.add(item.id)) continue
                rollSixSigmaDefect(m.coord, item.id.toInt())
            }
        }
        val oldest = inspectedBeltIds.iterator()
        while (inspectedBeltIds.size > MAX_TRACKED_IDS && oldest.hasNext()) {
            oldest.next()
            oldest.remove()
        }
    }

    private fun routeDefects() {
        val defects = V3RuntimeState.defectItemIds
        if (defects.isEmpty()) return
        for (node in grid.getAllLogistics()) {
            val kind = kindOf(node.type)
            if (kind != Kind.SPLITTER && kind != Kind.QC) continue
            if (node.itemsOnBelt.isEmpty()) continue
            val rejectDir = rejectDirByNode[node.coord]
            val iterator = node.itemsOnBelt.iterator()
            while (iterator.hasNext()) {
                val item = iterator.next()
                if (!defects.contains(item.id.toInt())) continue
                if (rejectDir != null) {
                    if (item.exitDirection != rejectDir) item.exitDirection = rejectDir
                    if (countedRejectIds.add(item.id)) rejectWindow += 1
                } else if (kind == Kind.QC && item.progress >= SCRAP_MIN_PROGRESS) {
                    iterator.remove()
                    defects.remove(item.id.toInt())
                    defectBornAt.remove(item.id.toInt())
                    if (countedRejectIds.add(item.id)) rejectWindow += 1
                    registerMachineWaste(node.coord, SCRAP_SOLID_WASTE, 0f)
                }
            }
        }
        if (countedRejectIds.size > MAX_TRACKED_IDS) countedRejectIds.clear()
    }

    private fun pruneDefects(dt: Float) {
        pruneTimer += dt
        if (pruneTimer < PRUNE_INTERVAL_SEC) return
        pruneTimer = 0f
        val defects = V3RuntimeState.defectItemIds
        val iterator = defectBornAt.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (clock - entry.value > DEFECT_TTL_SEC) {
                defects.remove(entry.key)
                iterator.remove()
            }
        }
        if (defects.size > MAX_TRACKED_IDS) {
            defects.clear()
            defectBornAt.clear()
        }
    }

    private fun findRejectDirection(node: LogisticsNode, allowQc: Boolean): Direction? {
        val outputs = node.getOutputDirections()
        val candidates: List<Direction> = if (outputs.isEmpty()) Direction.values().toList() else outputs
        for (dir in candidates) {
            val nc = node.coord.step(dir)
            val cell = grid.getCell(nc) ?: continue
            if (isRejectKind(cell.machine?.type, allowQc) || isRejectKind(cell.logistics?.type, allowQc)) return dir
            val next = cell.logistics ?: continue
            if (chainReachesReject(next, allowQc)) return dir
        }
        return null
    }

    private fun chainReachesReject(start: LogisticsNode, allowQc: Boolean): Boolean {
        var cur: LogisticsNode? = start
        var hops = 0
        while (cur != null && hops < MAX_CHAIN_HOPS) {
            if (isRejectKind(cur.type, allowQc)) return true
            val target = cur.targetMachine
            if (target != null && isRejectKind(target.type, allowQc)) return true
            val ahead = cur.coord.step(cur.facing)
            val aheadCell = grid.getCell(ahead)
            if (aheadCell != null) {
                if (isRejectKind(aheadCell.machine?.type, allowQc) || isRejectKind(aheadCell.logistics?.type, allowQc)) return true
            }
            cur = cur.nextNode ?: aheadCell?.logistics
            hops++
        }
        return false
    }

    private fun isRejectKind(type: MachineType?, allowQc: Boolean): Boolean {
        if (type == null) return false
        val kind = kindOf(type)
        return kind == Kind.INCINERATOR || (allowQc && kind == Kind.QC)
    }

    private fun machineHealth(coord: GridCoord): Float {
        var health = 1f
        val worker = V3RuntimeState.workers[coord]
        if (worker != null) {
            if (worker.isBroken) return 0f
            health -= min(worker.uptimeSec / WEAR_FULL_SEC, MAX_WEAR)
        }
        val machine = grid.getCell(coord)?.machine
        if (machine != null) health *= machine.powerEfficiency.coerceIn(0.25f, 1f)
        return health.coerceIn(0f, 1f)
    }

    private fun updateSampling(dt: Float, useKw: Float) {
        sampleTimer += dt
        powerAccum += useKw * dt
        if (sampleTimer < SAMPLE_PERIOD_SEC) return

        val window = sampleTimer
        val perMin = 60f / window
        val rolled = goodWindow + defectWindow
        val defectRate = if (rolled > 0) defectWindow * 100f / rolled else 0f
        val history = V3RuntimeState.history
        val mark = (history.lastOrNull()?.minuteMark ?: 0) + 1
        val sample = HistoricalSample(
            minuteMark = mark,
            outputPerMin = rolled * perMin,
            powerKw = powerAccum / window,
            wastePerMin = wasteEmittedWindow * perMin,
            defectRatePercent = defectRate,
            goodFlow = goodWindow * perMin,
            rejectFlow = rejectWindow * perMin
        )
        history.add(sample)
        while (history.size > MAX_HISTORY) history.removeAt(0)
        onMinuteSample?.invoke(sample)

        sampleTimer = 0f
        powerAccum = 0f
        goodWindow = 0
        defectWindow = 0
        rejectWindow = 0
        wasteEmittedWindow = 0f
    }

    private fun kindOf(type: MachineType): Kind = kindCache.getOrPut(type) { classify(type) }

    private fun classify(type: MachineType): Kind {
        val n = type.name
        return when {
            n.contains("INCINERATOR") -> Kind.INCINERATOR
            n.contains("QC_STATION") -> Kind.QC
            n.contains("SPLITTER") -> Kind.SPLITTER
            n.contains("SUBSTATION") -> Kind.SUBSTATION
            n.contains("BUFFER") || n.contains("BATTERY") -> Kind.BUFFER
            n.contains("STORAGE") || n.contains("WAREHOUSE") -> Kind.STORAGE
            type.isLogistics -> Kind.OTHER
            n.contains("GENERATOR") || n.contains("SOLAR") || n.contains("TURBINE") ||
                n.contains("REACTOR") || n.contains("POLE") || n.contains("PYLON") -> Kind.OTHER
            type.powerKw > 0f -> Kind.PRODUCER
            else -> Kind.OTHER
        }
    }

    private companion object {
        const val MAX_DT = 0.5f
        const val SCAN_INTERVAL_SEC = 0.5f
        const val SAMPLE_PERIOD_SEC = 60f
        const val MAX_HISTORY = 240
        const val MAX_TRACKED_IDS = 4096
        const val MAX_CHAIN_HOPS = 24

        const val BASE_DEFECT_RATE = 0.008f
        const val HEALTH_DEFECT_WEIGHT = 0.15f
        const val BROKEN_DEFECT_BONUS = 0.35f
        const val FATIGUE_STAMINA_THRESHOLD = 30f
        const val FATIGUE_BASE_BONUS = 0.04f
        const val FATIGUE_SCALE_BONUS = 0.14f
        const val MAX_DEFECT_RATE = 0.6f
        const val WEAR_FULL_SEC = 1200f
        const val MAX_WEAR = 0.4f
        const val SCRAP_MIN_PROGRESS = 0.8f
        const val SCRAP_SOLID_WASTE = 0.5f
        const val DEFECT_TTL_SEC = 180f
        const val PRUNE_INTERVAL_SEC = 5f

        const val WASTE_SOLID_PER_KW = 0.008f
        const val WASTE_SOLID_BASE = 0.02f
        const val WASTE_LIQUID_PER_KW = 0.004f
        const val WASTE_LIQUID_BASE = 0.01f
        const val OVERFLOW_HARD_CAP_MULT = 2f
        const val SINK_INCINERATOR_RATE = 3f
        const val SINK_QC_RATE = 1.5f
        const val SINK_STORAGE_RATE = 0.4f
        const val REPUTATION_LOSS_PER_SEC = 0.08f
        const val REPUTATION_RECOVER_PER_SEC = 0.02f

        const val INRUSH_MULTIPLIER = 1.5f
        const val DEFAULT_SURGE_SEC = 3f
        const val DEFAULT_TRIP_SEC = 6f
        const val BASE_MAX_CAPACITOR_KJ = 500f
        const val BUFFER_CAPACITY_KJ = 400f
        const val SUBSTATION_CAPACITY_KJ = 250f
        const val CAP_CHARGE_RATIO = 0.5f
        const val BLACKOUT_CHARGE_RATIO = 0.25f
        const val MANUAL_RESET_FILL = 0.5f
        const val SIMULTANEOUS_START_COUNT = 3
        const val AUTO_SURGE_LOCKOUT_SEC = 6f
    }
}
