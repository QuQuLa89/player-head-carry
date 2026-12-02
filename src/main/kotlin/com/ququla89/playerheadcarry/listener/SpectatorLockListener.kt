package com.ququla89.playerheadcarry.listener

import com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent
import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent
import com.ququla89.playerheadcarry.manager.CarryManager
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.plugin.Plugin

class SpectatorLockListener(
    private val plugin: Plugin,
    private val carryManager: CarryManager,
) : Listener {
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onStopSpectating(event: PlayerStopSpectatingEntityEvent) {
        val uuid = event.player.uniqueId
        if (!carryManager.isInternalTransition(uuid) && carryManager.isVictimLocked(uuid)) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onStartSpectating(event: PlayerStartSpectatingEntityEvent) {
        val uuid = event.player.uniqueId
        if (!carryManager.isInternalTransition(uuid) && carryManager.isVictimLocked(uuid)) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPlayerTeleport(event: PlayerTeleportEvent) {
        val uuid = event.player.uniqueId
        if (!carryManager.isInternalTransition(uuid) &&
            carryManager.isVictimLocked(uuid) &&
            event.cause == PlayerTeleportEvent.TeleportCause.SPECTATE
        ) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onChangedWorld(event: PlayerChangedWorldEvent) {
        val session = carryManager.getSessionByVictim(event.player.uniqueId)
        if (session != null) {
            carryManager.syncSpectatorView(session)
        }
        val holderUuid = event.player.uniqueId
        plugin.server.scheduler.runTask(
            plugin,
            Runnable {
                carryManager.syncSessionsHeldBy(holderUuid)
            },
        )
    }
}
