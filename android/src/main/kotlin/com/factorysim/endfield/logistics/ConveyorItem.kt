package com.factorysim.endfield.logistics

import com.factorysim.endfield.core.Direction
import com.factorysim.endfield.core.MaterialId

/** entryDirection and exitDirection are directions of travel, not the side of the tile. */
data class ConveyorItem(
    val id: Long,
    val material: MaterialId,
    var progress: Float = 0.0f,
    var entryDirection: Direction,
    var exitDirection: Direction,
    var elapsedTransferSec: Float = 0f
)
