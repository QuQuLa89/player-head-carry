package com.ququla89.playerheadcarry.listener

import com.ququla89.playerheadcarry.item.HeadItemFactory
import com.ququla89.playerheadcarry.manager.CarryManager
import com.ququla89.playerheadcarry.model.BlockPos
import com.ququla89.playerheadcarry.model.HeadLocationState
import io.papermc.paper.block.TileStateInventoryHolder
import io.papermc.paper.event.player.PlayerPickBlockEvent
import io.papermc.paper.event.player.PlayerPickEntityEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.block.Crafter
import org.bukkit.block.Skull
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Item
import org.bukkit.entity.ItemFrame
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockDispenseArmorEvent
import org.bukkit.event.block.CrafterCraftEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.CraftItemEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.inventory.PrepareAnvilEvent
import org.bukkit.event.inventory.PrepareItemCraftEvent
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
        if (event is InventoryCreativeEvent) return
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
            val syncTask = {
                carryManager.syncInventorySessionLocations(top)
                carryManager.syncInventorySessionLocations(bottom)
            }
            if (player != null) {
                carryManager.registerPendingTransferCheck(player.uniqueId, syncTask)
            }
            plugin.server.scheduler.runTask(
                plugin,
                Runnable {
                    if (player != null) {
                        carryManager.unregisterPendingTransferCheck(player.uniqueId, syncTask)
                    }
                    syncTask()
                },
            )
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onInventoryCreative(event: InventoryCreativeEvent) {
        val player = event.whoClicked as? Player ?: return
        val cursor = event.cursor
        val cursorIds = headItemFactory.findSessionIdsInItem(cursor)
        val currentIds = headItemFactory.findSessionIdsInItem(event.currentItem)

        for (id in cursorIds) {
            val session = carryManager.getSession(id)
            if (session == null || session.pendingDeath || session.pendingReleaseLocation != null) {
                event.isCancelled = true
                player.sendMessage(Component.text("この頭ブロックは無効です。", NamedTextColor.RED))
                return
            }

            val heldState = session.locationState as? HeadLocationState.HeldByPlayer
            val isDirectStackedHead = headItemFactory.extractSessionId(cursor) == id && cursor.amount > 1
            val totalInInv = headItemFactory.countOccurrencesInInventory(player.inventory, null, id)
            val isDuplicate =
                heldState?.holderUuid != player.uniqueId ||
                    isDirectStackedHead ||
                    (totalInInv >= 1 && id !in currentIds)

            if (isDuplicate) {
                event.isCancelled = true
                player.sendMessage(Component.text("持ち運び中の頭は複製できません。", NamedTextColor.RED))
                return
            }
        }

        if (currentIds.isNotEmpty()) {
            plugin.server.scheduler.runTaskLater(
                plugin,
                Runnable {
                    for (id in currentIds) {
                        val session = carryManager.getSession(id) ?: continue
                        carryManager.verifyHeldItemPresence(session, increment = 2)
                    }
                },
                2L,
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
        val player = event.whoClicked as? Player
        val syncTask = {
            carryManager.syncInventorySessionLocations(top)
            carryManager.syncInventorySessionLocations(bottom)
        }
        if (player != null) {
            carryManager.registerPendingTransferCheck(player.uniqueId, syncTask)
        }
        plugin.server.scheduler.runTask(
            plugin,
            Runnable {
                if (player != null) {
                    carryManager.unregisterPendingTransferCheck(player.uniqueId, syncTask)
                }
                syncTask()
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
        val state =
            if (target is Player) {
                HeadLocationState.HeldByPlayer(target.uniqueId)
            } else {
                HeadLocationState.InEntityInventory(target.uniqueId)
            }
        for (sessionId in sessionIds) {
            carryManager.updateLocation(sessionId, state)
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onPickBlock(event: PlayerPickBlockEvent) {
        val block = event.block
        val pos = BlockPos.from(block.location)
        if (carryManager.getSessionByPlacedBlock(pos) != null) {
            event.isCancelled = true
            return
        }
        val state = block.state
        if (state is Skull && headItemFactory.extractSessionId(state.persistentDataContainer) != null) {
            event.isCancelled = true
            return
        }
        if (state is TileStateInventoryHolder) {
            val hasTracked =
                state.inventory.contents.any {
                    headItemFactory.findSessionIdsInItem(it).isNotEmpty()
                }
            if (hasTracked) {
                event.isCancelled = true
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onPickEntity(event: PlayerPickEntityEvent) {
        val entity = event.entity
        when (entity) {
            is Item -> {
                if (headItemFactory.findSessionIdsInItem(entity.itemStack).isNotEmpty()) {
                    event.isCancelled = true
                }
            }

            is ItemFrame -> {
                if (headItemFactory.findSessionIdsInItem(entity.item).isNotEmpty()) {
                    event.isCancelled = true
                }
            }

            is ArmorStand -> {
                val equip = entity.equipment
                val items =
                    listOf(
                        equip.helmet,
                        equip.chestplate,
                        equip.leggings,
                        equip.boots,
                        equip.itemInMainHand,
                        equip.itemInOffHand,
                    )
                if (items.any { headItemFactory.findSessionIdsInItem(it).isNotEmpty() }) {
                    event.isCancelled = true
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onPrepareItemCraft(event: PrepareItemCraftEvent) {
        if (event.inventory.matrix.any { headItemFactory.extractSessionId(it) != null }) {
            event.inventory.result = null
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onCraftItem(event: CraftItemEvent) {
        if (event.inventory.matrix.any { headItemFactory.extractSessionId(it) != null }) {
            event.isCancelled = true
            (event.whoClicked as? Player)?.sendMessage(
                Component.text("持ち運び中の頭はクラフト材料に使えません。", NamedTextColor.RED),
            )
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onCrafterCraft(event: CrafterCraftEvent) {
        val crafter = event.block.state as? Crafter ?: return
        if (crafter.inventory.contents.any { headItemFactory.extractSessionId(it) != null }) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onPrepareAnvil(event: PrepareAnvilEvent) {
        if (headItemFactory.extractSessionId(event.inventory.firstItem) != null ||
            headItemFactory.extractSessionId(event.inventory.secondItem) != null
        ) {
            event.result = null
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
