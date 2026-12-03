package com.factorysim.endfield.world

import com.factorysim.endfield.core.Direction
import kotlin.math.abs
import kotlin.math.max

data class GridCoord(val x: Int, val z: Int) {

    fun step(dir: Direction): GridCoord =
        GridCoord(x + dir.dx, z + dir.dz)

    fun manhattanDistance(other: GridCoord): Int =
        abs(x - other.x) + abs(z - other.z)

    fun chebyshevDistance(other: GridCoord): Int =
        max(abs(x - other.x), abs(z - other.z))

    fun toWorldCenter(tileSize: Float = 1.0f): Pair<Float, Float> =
        Pair((x + 0.5f) * tileSize, (z + 0.5f) * tileSize)
}
