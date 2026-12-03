package com.factorysim.endfield.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.input.GestureDetector
import com.badlogic.gdx.math.Intersector
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Plane
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.factorysim.endfield.world.FactoryGrid
import com.factorysim.endfield.world.GridCoord
import kotlin.math.abs

/**
 * Orbit camera. Register it directly as an InputProcessor (do not wrap it in a GestureDetector):
 * it tracks raw pointers itself, so a finger resting on the UI never corrupts a world gesture.
 */
class IsometricCameraController : InputAdapter(), GestureDetector.GestureListener {

    companion object {
        private const val FIELD_OF_VIEW = 45f
        private const val MIN_DISTANCE = 10f
        private const val MAX_DISTANCE = 55f
        private const val MIN_ELEVATION = 32f
        private const val MAX_ELEVATION = 62f
        private const val SCROLL_ZOOM_STEP = 2.5f
        private const val MOUSE_ORBIT_SPEED = 0.35f
        private const val MOUSE_TILT_SPEED = 0.2f
        private const val SPIN_SMOOTHING = 10f
        private const val MIN_PINCH_SPAN = 24f
        private const val TAP_SLOP_DP = 12f
        private const val NONE = -1
    }

    private enum class Mode { IDLE, PENDING, PAN, PATH, PINCH, ORBIT, SPENT }

    val camera: PerspectiveCamera = PerspectiveCamera(
        FIELD_OF_VIEW,
        Gdx.graphics.width.toFloat(),
        Gdx.graphics.height.toFloat()
    )

    val target: Vector3 = Vector3(8f, 0f, 14f)

    var distance: Float = 20f
        set(value) {
            field = value.coerceIn(MIN_DISTANCE, MAX_DISTANCE)
        }

    /** Degrees, kept in [0, 360). */
    var azimuth: Float = 45f
        set(value) {
            field = ((value % 360f) + 360f) % 360f
        }

    var elevationDegrees: Float = 45f
        set(value) {
            field = value.coerceIn(MIN_ELEVATION, MAX_ELEVATION)
        }

    var grid: FactoryGrid? = null
    var onTileTapped: ((GridCoord) -> Unit)? = null
    var onDragPathUpdated: ((List<GridCoord>) -> Unit)? = null
    var onDragPathCommitted: ((List<GridCoord>) -> Unit)? = null
    var isConveyorDragMode: Boolean = false
    var inputEnabled: Boolean = true

    private val floorPlane = Plane(Vector3.Y, 0f)
    private val pickHit = Vector3()

    private var mode = Mode.IDLE
    private var firstPointer = NONE
    private var secondPointer = NONE
    private val first = Vector2()
    private val second = Vector2()
    private val start = Vector2()
    private val initialFirst = Vector2()
    private val initialSecond = Vector2()
    private val path = ArrayList<GridCoord>()

    private var pinchActive = false
    private var lastPinchAngle = 0f
    private var lastPinchSpan = 0f
    private var pendingSpin = 0f

    init {
        applyCamera()
    }

    fun attachGrid(factoryGrid: FactoryGrid) {
        grid = factoryGrid
        clampTarget()
        applyCamera()
    }

    fun resize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        camera.viewportWidth = width.toFloat()
        camera.viewportHeight = height.toFloat()
        applyCamera()
    }

    /** Kept so the existing rotate button still works; the turn is eased in by [update]. */
    fun rotate90DegreesClockwise() {
        pendingSpin += 90f
    }

    fun update(delta: Float) {
        if (pendingSpin != 0f) {
            var step = pendingSpin * (delta * SPIN_SMOOTHING).coerceIn(0f, 1f)
            if (abs(pendingSpin - step) < 0.1f) step = pendingSpin
            azimuth += step
            pendingSpin -= step
        }
        clampTarget()
        applyCamera()
    }

    fun screenToGridCoord(screenX: Float, screenY: Float, grid: FactoryGrid): GridCoord? {
        applyCamera()
        val ray = camera.getPickRay(screenX, screenY)
        if (!Intersector.intersectRayPlane(ray, floorPlane, pickHit)) return null
        return grid.worldToGrid(pickHit.x, pickHit.z)
    }

    /** Writes window pixels into [out] with a bottom-left origin (y up). out.z above 1 means off the far side. */
    fun worldToScreen(worldX: Float, worldY: Float, worldZ: Float, out: Vector3): Vector3 {
        applyCamera()
        out.set(worldX, worldY, worldZ)
        camera.project(out)
        return out
    }

    private fun applyCamera() {
        val horizontal = distance * MathUtils.cosDeg(elevationDegrees)
        camera.position.set(
            target.x + horizontal * MathUtils.sinDeg(azimuth),
            target.y + distance * MathUtils.sinDeg(elevationDegrees),
            target.z + horizontal * MathUtils.cosDeg(azimuth)
        )
        camera.up.set(0f, 1f, 0f)
        camera.lookAt(target)
        camera.near = 2f
        camera.far = 260f
        camera.update()
    }

    private fun clampTarget() {
        val g = grid ?: return
        target.x = target.x.coerceIn(0f, g.width * g.tileSize)
        target.z = target.z.coerceIn(0f, g.height * g.tileSize)
        target.y = 0f
    }

    override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        if (!inputEnabled) {
            cancelGesture()
            return false
        }
        if (pointer == firstPointer) firstPointer = NONE
        if (pointer == secondPointer) secondPointer = NONE
        if (firstPointer == NONE && secondPointer == NONE) {
            cancelPath()
            mode = Mode.IDLE
        }
        when {
            firstPointer == NONE -> {
                firstPointer = pointer
                first.set(screenX.toFloat(), screenY.toFloat())
            }
            secondPointer == NONE -> {
                secondPointer = pointer
                second.set(screenX.toFloat(), screenY.toFloat())
            }
            else -> return true
        }
        if (firstPointer != NONE && secondPointer != NONE) beginPinch() else beginSingle(button)
        return true
    }

    private fun beginSingle(button: Int) {
        start.set(first)
        pendingSpin = 0f
        mode = when {
            button == Input.Buttons.RIGHT -> Mode.ORBIT
            isConveyorDragMode -> Mode.PATH
            else -> Mode.PENDING
        }
        if (mode == Mode.PATH) extendPath(first.x, first.y)
    }

    private fun beginPinch() {
        cancelPath()
        pinchStop()
        initialFirst.set(first)
        initialSecond.set(second)
        mode = Mode.PINCH
    }

    override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
        if (!inputEnabled) {
            cancelGesture()
            return false
        }
        val x = screenX.toFloat()
        val y = screenY.toFloat()
        val point = when (pointer) {
            firstPointer -> first
            secondPointer -> second
            else -> return false
        }
        val dx = x - point.x
        val dy = y - point.y
        point.set(x, y)
        when (mode) {
            Mode.PINCH -> pinch(initialFirst, initialSecond, first, second)
            Mode.ORBIT -> {
                azimuth -= dx * MOUSE_ORBIT_SPEED
                elevationDegrees += dy * MOUSE_TILT_SPEED
                applyCamera()
            }
            Mode.PENDING -> {
                if (point.dst(start) > TAP_SLOP_DP * Gdx.graphics.density.coerceAtLeast(1f)) {
                    mode = Mode.PAN
                    pan(x, y, x - start.x, y - start.y)
                }
            }
            Mode.PAN -> pan(x, y, dx, dy)
            Mode.PATH -> {
                if (isConveyorDragMode) {
                    extendPath(x, y)
                } else {
                    cancelPath()
                    mode = Mode.SPENT
                }
            }
            Mode.IDLE, Mode.SPENT -> Unit
        }
        return true
    }

    override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        if (pointer != firstPointer && pointer != secondPointer) return false
        if (!inputEnabled) {
            cancelGesture()
            return false
        }
        val x = screenX.toFloat()
        val y = screenY.toFloat()
        val ended = mode
        if (pointer == firstPointer) firstPointer = NONE else secondPointer = NONE
        // After a pinch the remaining finger stays inert until it is lifted.
        mode = if (firstPointer == NONE && secondPointer == NONE) Mode.IDLE else Mode.SPENT
        when (ended) {
            Mode.PINCH -> pinchStop()
            Mode.PENDING -> tap(x, y, 1, button)
            Mode.PAN -> panStop(x, y, pointer, button)
            Mode.PATH -> if (isConveyorDragMode) commitPath(x, y) else cancelPath()
            Mode.IDLE, Mode.ORBIT, Mode.SPENT -> Unit
        }
        return true
    }

    override fun touchCancelled(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        if (pointer != firstPointer && pointer != secondPointer) return false
        cancelGesture()
        return true
    }

    override fun scrolled(amountX: Float, amountY: Float): Boolean {
        if (!inputEnabled) return false
        distance += amountY * SCROLL_ZOOM_STEP
        applyCamera()
        return true
    }

    private fun cancelGesture() {
        cancelPath()
        pinchStop()
        firstPointer = NONE
        secondPointer = NONE
        mode = Mode.IDLE
    }

    private fun extendPath(screenX: Float, screenY: Float) {
        val g = grid ?: return
        val coord = screenToGridCoord(screenX, screenY, g) ?: return
        val last = path.lastOrNull()
        if (last == coord) return
        if (last == null) {
            path.add(coord)
        } else {
            for (step in g.connectDragPoints(listOf(last, coord)).drop(1)) {
                val seen = path.indexOf(step)
                if (seen < 0) {
                    path.add(step)
                } else {
                    // Dragging back over the path rewinds it, so tiles stay unique and contiguous.
                    while (path.size > seen + 1) path.removeAt(path.size - 1)
                }
            }
        }
        onDragPathUpdated?.invoke(path.toList())
    }

    private fun commitPath(screenX: Float, screenY: Float) {
        extendPath(screenX, screenY)
        if (path.isEmpty()) return
        val result = path.toList()
        path.clear()
        onDragPathCommitted?.invoke(result)
    }

    private fun cancelPath() {
        if (path.isEmpty()) return
        path.clear()
        onDragPathUpdated?.invoke(emptyList())
    }

    override fun touchDown(x: Float, y: Float, pointer: Int, button: Int): Boolean = false

    override fun tap(x: Float, y: Float, count: Int, button: Int): Boolean {
        if (!inputEnabled || button != Input.Buttons.LEFT) return false
        val g = grid ?: return false
        val callback = onTileTapped ?: return false
        val coord = screenToGridCoord(x, y, g) ?: return false
        callback.invoke(coord)
        return true
    }

    override fun longPress(x: Float, y: Float): Boolean = false

    override fun fling(velocityX: Float, velocityY: Float, button: Int): Boolean = false

    override fun pan(x: Float, y: Float, deltaX: Float, deltaY: Float): Boolean {
        if (!inputEnabled || isConveyorDragMode) return false
        val heightPx = Gdx.graphics.height.toFloat().coerceAtLeast(1f)
        val unitsPerPixel = 2f * distance * MathUtils.tanDeg(FIELD_OF_VIEW * 0.5f) / heightPx
        val sin = MathUtils.sinDeg(azimuth)
        val cos = MathUtils.cosDeg(azimuth)
        val right = -deltaX * unitsPerPixel
        val forward = deltaY * unitsPerPixel / MathUtils.sinDeg(elevationDegrees)
        target.x += cos * right - sin * forward
        target.z += -sin * right - cos * forward
        clampTarget()
        applyCamera()
        return true
    }

    override fun panStop(x: Float, y: Float, pointer: Int, button: Int): Boolean = false

    /** Zoom is handled together with rotation in [pinch]. */
    override fun zoom(initialDistance: Float, distance: Float): Boolean = false

    override fun pinch(
        initialPointer1: Vector2,
        initialPointer2: Vector2,
        pointer1: Vector2,
        pointer2: Vector2
    ): Boolean {
        if (!inputEnabled) return false
        if (!pinchActive) {
            pinchActive = true
            lastPinchAngle = angleBetween(initialPointer1, initialPointer2)
            lastPinchSpan = initialPointer1.dst(initialPointer2)
        }
        val angle = angleBetween(pointer1, pointer2)
        val span = pointer1.dst(pointer2)
        if (span > MIN_PINCH_SPAN && lastPinchSpan > MIN_PINCH_SPAN) {
            distance *= lastPinchSpan / span
            var turn = angle - lastPinchAngle
            if (turn > 180f) turn -= 360f
            if (turn < -180f) turn += 360f
            azimuth += turn
        }
        lastPinchAngle = angle
        lastPinchSpan = span
        applyCamera()
        return true
    }

    override fun pinchStop() {
        pinchActive = false
    }

    private fun angleBetween(a: Vector2, b: Vector2): Float =
        MathUtils.atan2(b.y - a.y, b.x - a.x) * MathUtils.radiansToDegrees
}
