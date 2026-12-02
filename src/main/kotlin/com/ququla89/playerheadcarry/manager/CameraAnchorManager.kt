package com.ququla89.playerheadcarry.manager

import net.kyori.adventure.text.Component
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Directional
import org.bukkit.block.data.Rotatable
import org.bukkit.entity.TextDisplay
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import java.util.UUID

object HeadOrientation {
    fun yawFromBlock(block: Block): Float {
        val data = block.blockData
        return when (data) {
            is Rotatable -> yawFromBlockFace(data.rotation)
            is Directional -> yawFromBlockFace(data.facing)
            else -> 0f
        }
    }

    fun yawFromBlockFace(face: BlockFace): Float =
        when (face) {
            BlockFace.SOUTH -> 0f
            BlockFace.SOUTH_SOUTH_WEST -> 22.5f
            BlockFace.SOUTH_WEST -> 45f
            BlockFace.WEST_SOUTH_WEST -> 67.5f
            BlockFace.WEST -> 90f
            BlockFace.WEST_NORTH_WEST -> 112.5f
            BlockFace.NORTH_WEST -> 135f
            BlockFace.NORTH_NORTH_WEST -> 157.5f
            BlockFace.NORTH -> 180f
            BlockFace.NORTH_NORTH_EAST -> -157.5f
            BlockFace.NORTH_EAST -> -135f
            BlockFace.EAST_NORTH_EAST -> -112.5f
            BlockFace.EAST -> -90f
            BlockFace.EAST_SOUTH_EAST -> -67.5f
            BlockFace.SOUTH_EAST -> -45f
            BlockFace.SOUTH_SOUTH_EAST -> -22.5f
            else -> 0f
        }
}

class CameraAnchorManager(
    private val plugin: Plugin,
) {
    private val anchorKey = NamespacedKey(plugin, "camera_anchor_session_id")

    fun ensureAnchor(
        location: Location,
        sessionId: UUID,
        existingUuid: UUID?,
    ): TextDisplay? {
        val world = location.world ?: return null
        if (existingUuid != null) {
            val existing = plugin.server.getEntity(existingUuid)
            if (existing is TextDisplay && existing.isValid && !existing.isDead) {
                if (existing.world.uid == world.uid) {
                    if (existing.location.distanceSquared(location) > 0.0001 ||
                        kotlin.math.abs(existing.location.yaw - location.yaw) > 0.5f
                    ) {
                        existing.teleport(location)
                    }
                    return existing
                }
                existing.remove()
            }
        }

        val anchor =
            world.spawn(location, TextDisplay::class.java) { display ->
                display.isPersistent = false
                display.isInvulnerable = true
                display.isSilent = true
                display.text(Component.empty())
                display.backgroundColor = Color.fromARGB(0, 0, 0, 0)
                display.teleportDuration = 1
                display.persistentDataContainer.set(anchorKey, PersistentDataType.STRING, sessionId.toString())
            }
        return anchor
    }

    fun removeAnchor(uuid: UUID?) {
        if (uuid == null) return
        val entity = plugin.server.getEntity(uuid) ?: return
        if (entity is TextDisplay && entity.isValid) {
            entity.remove()
        }
    }

    fun cleanupOrphanAnchors(worlds: List<World>) {
        for (world in worlds) {
            for (display in world.getEntitiesByClass(TextDisplay::class.java)) {
                if (display.persistentDataContainer.has(anchorKey, PersistentDataType.STRING)) {
                    display.remove()
                }
            }
        }
    }
}
