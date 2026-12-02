package com.ququla89.playerheadcarry

import com.ququla89.playerheadcarry.command.PlayerHeadCarryCommand
import com.ququla89.playerheadcarry.item.HeadItemFactory
import com.ququla89.playerheadcarry.listener.CaptureAndPlaceListener
import com.ququla89.playerheadcarry.listener.InventoryTrackListener
import com.ququla89.playerheadcarry.listener.ItemLifecycleListener
import com.ququla89.playerheadcarry.listener.SessionLifecycleListener
import com.ququla89.playerheadcarry.listener.SpectatorLockListener
import com.ququla89.playerheadcarry.manager.CameraAnchorManager
import com.ququla89.playerheadcarry.manager.CarryManager
import com.ququla89.playerheadcarry.manager.ChunkTicketManager
import com.ququla89.playerheadcarry.storage.SessionStore
import org.bukkit.plugin.java.JavaPlugin

class PlayerHeadCarryPlugin : JavaPlugin() {
    private lateinit var carryManager: CarryManager

    override fun onEnable() {
        val headItemFactory = HeadItemFactory(this)
        val chunkTicketManager = ChunkTicketManager(this)
        val cameraAnchorManager = CameraAnchorManager(this)
        val sessionStore = SessionStore(this)

        carryManager =
            CarryManager(
                plugin = this,
                server = server,
                headItemFactory = headItemFactory,
                chunkTicketManager = chunkTicketManager,
                cameraAnchorManager = cameraAnchorManager,
                sessionStore = sessionStore,
            )
        carryManager.loadPersistedSessions()

        val pm = server.pluginManager
        pm.registerEvents(CaptureAndPlaceListener(this, carryManager, headItemFactory), this)
        pm.registerEvents(SpectatorLockListener(this, carryManager), this)
        pm.registerEvents(InventoryTrackListener(this, carryManager, headItemFactory), this)
        pm.registerEvents(ItemLifecycleListener(this, carryManager, headItemFactory), this)
        pm.registerEvents(SessionLifecycleListener(carryManager), this)

        val commandHandler = PlayerHeadCarryCommand(carryManager)
        getCommand("phc")?.apply {
            setExecutor(commandHandler)
            tabCompleter = commandHandler
        }

        server.scheduler.runTaskTimer(
            this,
            Runnable { carryManager.tickSync() },
            10L,
            10L,
        )
    }

    override fun onDisable() {
        if (::carryManager.isInitialized) {
            carryManager.shutdown()
        }
    }
}
