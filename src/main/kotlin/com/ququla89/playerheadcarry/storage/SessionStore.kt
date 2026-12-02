package com.ququla89.playerheadcarry.storage

import com.ququla89.playerheadcarry.model.BlockPos
import com.ququla89.playerheadcarry.model.CarrySession
import com.ququla89.playerheadcarry.model.HeadLocationState
import com.ququla89.playerheadcarry.model.StoredLocation
import org.bukkit.GameMode
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.Plugin
import java.io.File
import java.util.UUID

class SessionStore(
    private val plugin: Plugin,
) {
    private val file: File = File(plugin.dataFolder, "sessions.yml")

    fun save(sessions: Collection<CarrySession>) {
        if (!plugin.dataFolder.exists()) {
            plugin.dataFolder.mkdirs()
        }
        val config = YamlConfiguration()
        val root = config.createSection("sessions")
        for (session in sessions) {
            val sec = root.createSection(session.sessionId.toString())
            sec.set("victim-uuid", session.victimUuid.toString())
            sec.set("victim-name", session.victimName)
            sec.set("previous-gamemode", session.previousGameMode.name)
            sec.set("pending-death", session.pendingDeath)
            sec.set("pending-death-reason", session.pendingDeathReason)
            session.pendingReleaseLocation?.let { loc ->
                writeStoredLocation(sec.createSection("pending-release"), loc)
            }
            writeState(sec.createSection("state"), session.locationState)
        }
        config.save(file)
    }

    fun load(): List<CarrySession> {
        if (!file.exists()) return emptyList()
        val config = YamlConfiguration.loadConfiguration(file)
        val root = config.getConfigurationSection("sessions") ?: return emptyList()
        val loaded = mutableListOf<CarrySession>()

        for (key in root.getKeys(false)) {
            val sec = root.getConfigurationSection(key) ?: continue
            val sessionId = runCatching { UUID.fromString(key) }.getOrNull() ?: continue
            val victimUuid =
                sec.getString("victim-uuid")?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    ?: continue
            val victimName = sec.getString("victim-name") ?: "Unknown"
            val prevMode =
                sec.getString("previous-gamemode")?.let {
                    runCatching { GameMode.valueOf(it) }.getOrNull()
                } ?: GameMode.SURVIVAL
            val pendingDeath = sec.getBoolean("pending-death", false)
            val pendingDeathReason = sec.getString("pending-death-reason")
            val pendingRelease = sec.getConfigurationSection("pending-release")?.let { readStoredLocation(it) }
            val state =
                sec.getConfigurationSection("state")?.let { readState(it) }
                    ?: HeadLocationState.PendingResolution

            loaded.add(
                CarrySession(
                    sessionId = sessionId,
                    victimUuid = victimUuid,
                    victimName = victimName,
                    previousGameMode = prevMode,
                    locationState = state,
                    cameraAnchorUuid = null,
                    pendingDeath = pendingDeath,
                    pendingDeathReason = pendingDeathReason,
                    pendingReleaseLocation = pendingRelease,
                ),
            )
        }
        return loaded
    }

    private fun writeState(
        sec: ConfigurationSection,
        state: HeadLocationState,
    ) {
        when (state) {
            is HeadLocationState.HeldByPlayer -> {
                sec.set("type", "HELD_BY_PLAYER")
                sec.set("holder-uuid", state.holderUuid.toString())
            }
            is HeadLocationState.InContainer -> {
                sec.set("type", "IN_CONTAINER")
                writeBlockPos(sec, state.pos)
            }
            is HeadLocationState.InEntityInventory -> {
                sec.set("type", "IN_ENTITY_INVENTORY")
                sec.set("entity-uuid", state.entityUuid.toString())
            }
            is HeadLocationState.InItemFrame -> {
                sec.set("type", "IN_ITEM_FRAME")
                sec.set("frame-uuid", state.frameUuid.toString())
            }
            is HeadLocationState.Dropped -> {
                sec.set("type", "DROPPED")
                sec.set("item-uuid", state.itemEntityUuid.toString())
                writeBlockPos(sec, state.lastPos)
            }
            is HeadLocationState.PlacedBlock -> {
                sec.set("type", "PLACED_BLOCK")
                writeBlockPos(sec, state.pos)
                sec.set("yaw", state.yaw.toDouble())
            }
            is HeadLocationState.PendingResolution -> {
                sec.set("type", "PENDING_RESOLUTION")
            }
        }
    }

    private fun readState(sec: ConfigurationSection): HeadLocationState {
        return when (sec.getString("type")) {
            "HELD_BY_PLAYER" -> {
                val holder = parseUuid(sec.getString("holder-uuid")) ?: return HeadLocationState.PendingResolution
                HeadLocationState.HeldByPlayer(holder)
            }
            "IN_CONTAINER" -> {
                val pos = readBlockPos(sec) ?: return HeadLocationState.PendingResolution
                HeadLocationState.InContainer(pos)
            }
            "IN_ENTITY_INVENTORY" -> {
                val entity = parseUuid(sec.getString("entity-uuid")) ?: return HeadLocationState.PendingResolution
                HeadLocationState.InEntityInventory(entity)
            }
            "IN_ITEM_FRAME" -> {
                val frame = parseUuid(sec.getString("frame-uuid")) ?: return HeadLocationState.PendingResolution
                HeadLocationState.InItemFrame(frame)
            }
            "DROPPED" -> {
                val itemUuid = parseUuid(sec.getString("item-uuid")) ?: return HeadLocationState.PendingResolution
                val pos = readBlockPos(sec) ?: return HeadLocationState.PendingResolution
                HeadLocationState.Dropped(itemUuid, pos)
            }
            "PLACED_BLOCK" -> {
                val pos = readBlockPos(sec) ?: return HeadLocationState.PendingResolution
                val yaw = sec.getDouble("yaw", 0.0).toFloat()
                HeadLocationState.PlacedBlock(pos, yaw)
            }
            else -> HeadLocationState.PendingResolution
        }
    }

    private fun writeBlockPos(
        sec: ConfigurationSection,
        pos: BlockPos,
    ) {
        sec.set("world-uuid", pos.worldUuid.toString())
        sec.set("x", pos.x)
        sec.set("y", pos.y)
        sec.set("z", pos.z)
    }

    private fun readBlockPos(sec: ConfigurationSection): BlockPos? {
        val worldUuid = parseUuid(sec.getString("world-uuid")) ?: return null
        return BlockPos(
            worldUuid = worldUuid,
            x = sec.getInt("x"),
            y = sec.getInt("y"),
            z = sec.getInt("z"),
        )
    }

    private fun writeStoredLocation(
        sec: ConfigurationSection,
        loc: StoredLocation,
    ) {
        sec.set("world-uuid", loc.worldUuid.toString())
        sec.set("x", loc.x)
        sec.set("y", loc.y)
        sec.set("z", loc.z)
        sec.set("yaw", loc.yaw.toDouble())
        sec.set("pitch", loc.pitch.toDouble())
    }

    private fun readStoredLocation(sec: ConfigurationSection): StoredLocation? {
        val worldUuid = parseUuid(sec.getString("world-uuid")) ?: return null
        return StoredLocation(
            worldUuid = worldUuid,
            x = sec.getDouble("x"),
            y = sec.getDouble("y"),
            z = sec.getDouble("z"),
            yaw = sec.getDouble("yaw", 0.0).toFloat(),
            pitch = sec.getDouble("pitch", 0.0).toFloat(),
        )
    }

    private fun parseUuid(raw: String?): UUID? = raw?.let { runCatching { UUID.fromString(it) }.getOrNull() }
}
