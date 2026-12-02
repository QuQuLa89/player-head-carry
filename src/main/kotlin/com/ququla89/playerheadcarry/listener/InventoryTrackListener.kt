package com.ququla89.playerheadcarry.listener

import com.ququla89.playerheadcarry.item.HeadItemFactory
import com.ququla89.playerheadcarry.manager.CarryManager
import com.ququla89.playerheadcarry.model.HeadLocationState
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockDispenseArmorEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.Inventory
import org.bukkit.plugin.Plugin

class InventoryTrackListener(
    private val plugin: Plugin,
    private val carryManager: CarryManager,
    private val headItemFactory: HeadItemFactory,
    private val isEnderChest: (Inventory) -> Boolean = { it.type == InventoryType.ENDER_CHEST },
) : Listener {
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onInventoryClick(event: InventoryClickEvent) {
        val top = event.view.topInventory
        val player = event.whoClicked as? Player

        if (isEnderChest(top) && isMovingHeadIntoEnderChest(event)) {
            event.isCancelled = true
            player?.sendMessage(
                Component.text("持ち運び中の頭はエンダーチェストに入れられません。", NamedTextColor.RED),
            )
            return
        }

        val touchesTracked =
            headItemFactory.findSessionIdsInItem(event.currentItem).isNotEmpty() ||
                headItemFactory.findSessionIdsInItem(event.cursor).isNotEmpty() ||
                (
                    event.click == ClickType.NUMBER_KEY &&
                        player != null &&
                        headItemFactory.findSessionIdsInItem(player.inventory.getItem(event.hotbarButton)).isNotEmpty()
                    ) ||
                (
                    event.click == ClickType.SWAP_OFFHAND &&
                        player != null &&
                        headItemFactory.findSessionIdsInItem(player.inventory.itemInOffHand).isNotEmpty()
                    )

        if (touchesTracked) {
            val bottom = event.view.bottomInventory
            plugin.server.scheduler.runTask(
                plugin,
                Runnable {
                    carryManager.syncInventorySessionLocations(top)
                    carryManager.syncInventorySessionLocations(bottom)
                },
            )
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onInventoryDrag(event: InventoryDragEvent) {
        val top = event.view.topInventory
        val draggedIds = headItemFactory.findSessionIdsInItem(event.oldCursor)
        val hasNewItemHead = event.newItems.values.any { headItemFactory.findSessionIdsInItem(it).isNotEmpty() }
        if (draggedIds.isEmpty() && !hasNewItemHead) return

        if (isEnderChest(top)) {
            val topSize = top.size
            if (event.rawSlots.any { it < topSize }) {
                event.isCancelled = true
                (event.whoClicked as? Player)?.sendMessage(
                    Component.text("持ち運び中の頭はエンダーチェストに入れられません。", NamedTextColor.RED),
                )
                return
            }
        }

        val bottom = event.view.bottomInventory
        plugin.server.scheduler.runTask(
            plugin,
            Runnable {
                carryManager.syncInventorySessionLocations(top)
                carryManager.syncInventorySessionLocations(bottom)
            },
        )
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onInventoryMoveItem(event: InventoryMoveItemEvent) {
        val sessionIds = headItemFactory.findSessionIdsInItem(event.item)
        if (sessionIds.isEmpty()) return

        if (isEnderChest(event.destination)) {
            event.isCancelled = true
            return
        }

        val nextState = carryManager.resolveLocationStateFromInventory(event.destination) ?: return
        for (sessionId in sessionIds) {
            carryManager.updateLocation(sessionId, nextState)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onDispenseArmor(event: BlockDispenseArmorEvent) {
        val sessionIds = headItemFactory.findSessionIdsInItem(event.item)
        if (sessionIds.isEmpty()) return
        val target = event.targetEntity
        val state = if (target is Player) {
            HeadLocationState.HeldByPlayer(target.uniqueId)
        } else {
            HeadLocationState.InEntityInventory(target.uniqueId)
        }
        for (sessionId in sessionIds) {
            carryManager.updateLocation(sessionId, state)
        }
    }

    private fun isMovingHeadIntoEnderChest(event: InventoryClickEvent): Boolean {
        val clickedTop = event.clickedInventory == event.view.topInventory
        if (clickedTop) {
            if (headItemFactory.findSessionIdsInItem(event.cursor).isNotEmpty()) return true
            if (event.click == ClickType.NUMBER_KEY) {
                val hotbarItem = event.whoClicked.inventory.getItem(event.hotbarButton)
                if (headItemFactory.findSessionIdsInItem(hotbarItem).isNotEmpty()) return true
            }
            if (event.click == ClickType.SWAP_OFFHAND) {
                val offhand = event.whoClicked.inventory.itemInOffHand
                if (headItemFactory.findSessionIdsInItem(offhand).isNotEmpty()) return true
            }
            return false
        }

        if (event.isShiftClick && headItemFactory.findSessionIdsInItem(event.currentItem).isNotEmpty()) {
            return true
        }
        return false
    }
}
