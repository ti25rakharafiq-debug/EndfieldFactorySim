package com.factorysim.endfield.render

import com.badlogic.gdx.Gdx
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
import kotlin.math.exp
import kotlin.math.roundToInt

class IsometricCameraController : InputAdapter(), GestureDetector.GestureListener {

    companion object {
        const val FIELD_OF_VIEW = 45f
        const val ELEVATION_DEGREES = 45f
        const val MIN_DISTANCE = 12f
        const val MAX_DISTANCE = 55f
        private const val ROTATION_SMOOTHING = 8f
        private const val SCROLL_ZOOM_STEP = 2.5f
        val AZIMUTH_STEPS: FloatArray = floatArrayOf(45f, 135f, 225f, 315f)
    }

    val camera: PerspectiveCamera = PerspectiveCamera(
        FIELD_OF_VIEW,
        Gdx.graphics.width.toFloat(),
        Gdx.graphics.height.toFloat()
    )

    val target: Vector3 = Vector3(8f, 0f, 14f)

    var boundsWidth: Float = 32f
    var boundsDepth: Float = 32f

    var distance: Float = 20f
        set(value) {
            field = MathUtils.clamp(value, MIN_DISTANCE, MAX_DISTANCE)
        }

    var azimuth: Float = 45f
        private set

    private var targetAzimuth: Float = 45f

    val isRotating: Boolean
        get() = abs(targetAzimuth - azimuth) > 0.05f

    val viewQuarterTurns: Int
        get() {
            val idx = (((targetAzimuth - 45f) / 90f).roundToInt() % 4 + 4) % 4
            return idx
        }

    var grid: FactoryGrid? = null
    var onTileTapped: ((GridCoord) -> Unit)? = null
    var inputEnabled: Boolean = true

    private val gestureDetector = GestureDetector(this)
    private val floorPlane = Plane(Vector3.Y, 0f)
    private val pickHit = Vector3()
    private var pinchBaseDistance = 0f
    private var pinchInitialSpan = -1f

    init {
        camera.near = 1f
        camera.far = 260f
        applyCamera()
    }

    fun attachGrid(factoryGrid: FactoryGrid) {
        grid = factoryGrid
        boundsWidth = factoryGrid.width.toFloat()
        boundsDepth = factoryGrid.height.toFloat()
        applyCamera()
    }

    fun resize(width: Int, height: Int) {
        camera.viewportWidth = width.toFloat()
        camera.viewportHeight = height.toFloat()
        applyCamera()
    }

    fun rotate90DegreesClockwise() {
        targetAzimuth += 90f
    }

    fun update(delta: Float) {
        val diff = targetAzimuth - azimuth
        if (abs(diff) > 0.001f) {
            val t = 1f - exp(-ROTATION_SMOOTHING * delta)
            azimuth += diff * t
            if (abs(targetAzimuth - azimuth) < 0.1f) {
                azimuth = targetAzimuth
                while (targetAzimuth >= 360f) {
                    targetAzimuth -= 360f
                    azimuth -= 360f
                }
            }
        }
        applyCamera()
    }

    private fun applyCamera() {
        val horizontal = distance * MathUtils.cosDeg(ELEVATION_DEGREES)
        val vertical = distance * MathUtils.sinDeg(ELEVATION_DEGREES)
        camera.position.set(
            target.x + horizontal * MathUtils.sinDeg(azimuth),
            target.y + vertical,
            target.z + horizontal * MathUtils.cosDeg(azimuth)
        )
        camera.up.set(0f, 1f, 0f)
        camera.lookAt(target.x, target.y, target.z)
        camera.near = 1f
        camera.far = 260f
        camera.update()
    }

    fun screenToGridCoord(screenX: Float, screenY: Float, grid: FactoryGrid): GridCoord? {
        val ray = camera.getPickRay(screenX, screenY)
        if (!Intersector.intersectRayPlane(ray, floorPlane, pickHit)) return null
        val gx = MathUtils.floor(pickHit.x)
        val gz = MathUtils.floor(pickHit.z)
        if (gx < 0 || gz < 0 || gx >= grid.width || gz >= grid.height) return null
        return GridCoord(gx, gz)
    }

    override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        if (!inputEnabled) return false
        return gestureDetector.touchDown(screenX, screenY, pointer, button)
    }

    override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        if (!inputEnabled) return false
        return gestureDetector.touchUp(screenX, screenY, pointer, button)
    }

    override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
        if (!inputEnabled) return false
        return gestureDetector.touchDragged(screenX, screenY, pointer)
    }

    override fun scrolled(amountX: Float, amountY: Float): Boolean {
        if (!inputEnabled) return false
        distance += amountY * SCROLL_ZOOM_STEP
        return true
    }

    override fun touchDown(x: Float, y: Float, pointer: Int, button: Int): Boolean = false

    override fun tap(x: Float, y: Float, count: Int, button: Int): Boolean {
        val g = grid ?: return false
        val callback = onTileTapped ?: return false
        val coord = screenToGridCoord(x, y, g) ?: return false
        callback.invoke(coord)
        return true
    }

    override fun longPress(x: Float, y: Float): Boolean = false

    override fun fling(velocityX: Float, velocityY: Float, button: Int): Boolean = false

    override fun pan(x: Float, y: Float, deltaX: Float, deltaY: Float): Boolean {
        if (!inputEnabled) return false
        val heightPx = Gdx.graphics.height.toFloat().coerceAtLeast(1f)
        val unitsPerPixel = 2f * distance * MathUtils.tanDeg(FIELD_OF_VIEW * 0.5f) / heightPx
        val forwardX = -MathUtils.sinDeg(azimuth)
        val forwardZ = -MathUtils.cosDeg(azimuth)
        val rightX = MathUtils.cosDeg(azimuth)
        val rightZ = -MathUtils.sinDeg(azimuth)
        val moveRight = -deltaX * unitsPerPixel
        val moveForward = deltaY * unitsPerPixel / MathUtils.sinDeg(ELEVATION_DEGREES)
        target.x += rightX * moveRight + forwardX * moveForward
        target.z += rightZ * moveRight + forwardZ * moveForward
        target.x = MathUtils.clamp(target.x, 0f, boundsWidth)
        target.z = MathUtils.clamp(target.z, 0f, boundsDepth)
        target.y = 0f
        return true
    }

    override fun panStop(x: Float, y: Float, pointer: Int, button: Int): Boolean = false

    override fun zoom(initialDistance: Float, currentSpan: Float): Boolean {
        if (!inputEnabled || currentSpan <= 0.001f) return false
        if (pinchInitialSpan < 0f || abs(initialDistance - pinchInitialSpan) > 0.001f) {
            pinchInitialSpan = initialDistance
            pinchBaseDistance = this.distance
        }
        this.distance = pinchBaseDistance * (initialDistance / currentSpan)
        return true
    }

    override fun pinch(
        initialPointer1: Vector2,
        initialPointer2: Vector2,
        pointer1: Vector2,
        pointer2: Vector2
    ): Boolean = false

    override fun pinchStop() {
        pinchInitialSpan = -1f
    }
}
