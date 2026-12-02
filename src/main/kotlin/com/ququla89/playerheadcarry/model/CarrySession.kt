package com.ququla89.playerheadcarry.model

import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.World
import java.util.UUID

data class BlockPos(
    val worldUuid: UUID,
    val x: Int,
    val y: Int,
    val z: Int,
) {
    fun toCenterLocation(world: World): Location = Location(world, x + 0.5, y + 0.5, z + 0.5)

    fun toHeadCameraLocation(
        world: World,
        yaw: Float,
    ): Location = Location(world, x + 0.5, y + 1.35, z + 0.5, yaw, 0f)

    fun chunkKey(): ChunkKey = ChunkKey(worldUuid, x shr 4, z shr 4)

    companion object {
        fun from(location: Location): BlockPos =
            BlockPos(
                worldUuid = location.world.uid,
                x = location.blockX,
                y = location.blockY,
                z = location.blockZ,
            )
    }
}

data class ChunkKey(
    val worldUuid: UUID,
    val x: Int,
    val z: Int,
)

data class StoredLocation(
    val worldUuid: UUID,
    val x: Double,
    val y: Double,
    val z: Double,
    val yaw: Float,
    val pitch: Float,
) {
    fun toLocation(world: World): Location = Location(world, x, y, z, yaw, pitch)

    companion object {
        fun from(location: Location): StoredLocation =
            StoredLocation(
                worldUuid = location.world.uid,
                x = location.x,
                y = location.y,
                z = location.z,
                yaw = location.yaw,
                pitch = location.pitch,
            )
    }
}

sealed interface HeadLocationState {
    data class HeldByPlayer(
        val holderUuid: UUID,
    ) : HeadLocationState

    data class InContainer(
        val pos: BlockPos,
    ) : HeadLocationState

    data class InEntityInventory(
        val entityUuid: UUID,
    ) : HeadLocationState

    data class InItemFrame(
        val frameUuid: UUID,
    ) : HeadLocationState

    data class Dropped(
        val itemEntityUuid: UUID,
        val lastPos: BlockPos,
    ) : HeadLocationState

    data class PlacedBlock(
        val pos: BlockPos,
        val yaw: Float,
    ) : HeadLocationState

    data object PendingResolution : HeadLocationState
}

data class CarrySession(
    val sessionId: UUID,
    val victimUuid: UUID,
    var victimName: String,
    var previousGameMode: GameMode,
    var locationState: HeadLocationState,
    var cameraAnchorUuid: UUID? = null,
    var pendingDeath: Boolean = false,
    var pendingDeathReason: String? = null,
    var pendingReleaseLocation: StoredLocation? = null,
    var missingInventoryTicks: Int = 0,
)
