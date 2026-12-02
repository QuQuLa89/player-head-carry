package com.ququla89.playerheadcarry.manager

import com.ququla89.playerheadcarry.model.ChunkKey
import org.bukkit.World
import org.bukkit.plugin.Plugin
import java.util.UUID

class ChunkTicketManager(
    private val plugin: Plugin,
) {
    private val sessionToChunk = mutableMapOf<UUID, ChunkKey>()
    private val chunkToSessions = mutableMapOf<ChunkKey, MutableSet<UUID>>()
    private val worlds = mutableMapOf<UUID, World>()

    fun pin(
        sessionId: UUID,
        world: World,
        chunkX: Int,
        chunkZ: Int,
    ) {
        val targetKey = ChunkKey(world.uid, chunkX, chunkZ)
        val currentKey = sessionToChunk[sessionId]
        if (currentKey == targetKey) {
            worlds[world.uid] = world
            return
        }
        if (currentKey != null) {
            unpin(sessionId)
        }

        worlds[world.uid] = world
        sessionToChunk[sessionId] = targetKey
        val sessions = chunkToSessions.getOrPut(targetKey) { mutableSetOf() }
        val isFirstForChunk = sessions.isEmpty()
        sessions.add(sessionId)
        if (isFirstForChunk) {
            world.addPluginChunkTicket(chunkX, chunkZ, plugin)
        }
    }

    fun unpin(sessionId: UUID) {
        val currentKey = sessionToChunk.remove(sessionId) ?: return
        val sessions = chunkToSessions[currentKey] ?: return
        sessions.remove(sessionId)
        if (sessions.isEmpty()) {
            chunkToSessions.remove(currentKey)
            val world = worlds[currentKey.worldUuid] ?: plugin.server.getWorld(currentKey.worldUuid)
            world?.removePluginChunkTicket(currentKey.x, currentKey.z, plugin)
        }
    }

    fun unpinAll() {
        for (key in chunkToSessions.keys.toList()) {
            val world = worlds[key.worldUuid] ?: plugin.server.getWorld(key.worldUuid)
            world?.removePluginChunkTicket(key.x, key.z, plugin)
        }
        sessionToChunk.clear()
        chunkToSessions.clear()
    }

    fun pinnedChunkCount(): Int = chunkToSessions.size

    fun pinnedChunkFor(sessionId: UUID): ChunkKey? = sessionToChunk[sessionId]
}
