package com.ququla89.playerheadcarry.listener

import com.ququla89.playerheadcarry.item.HeadItemFactory
import com.ququla89.playerheadcarry.manager.CaptureResult
import com.ququla89.playerheadcarry.manager.CarryManager
import com.ququla89.playerheadcarry.model.BlockPos
import com.ququla89.playerheadcarry.model.HeadLocationState
import io.papermc.paper.block.TileStateInventoryHolder
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.DecoratedPot
import org.bukkit.block.Shelf
import org.bukkit.block.ShulkerBox
import org.bukkit.block.Skull
import org.bukkit.entity.Allay
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.ItemFrame
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockDropItemEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockFromToEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.hanging.HangingBreakByEntityEvent
import org.bukkit.event.player.PlayerArmorStandManipulateEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import java.util.UUID

class CaptureAndPlaceListener(
    private val plugin: Plugin,
    private val carryManager: CarryManager,
    private val headItemFactory: HeadItemFactory,
) : Listener {
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onInteractEntity(event: PlayerInteractEntityEvent) {
        if (event.hand != EquipmentSlot.HAND) return
        val clicked = event.rightClicked
        val player = event.player

        if (clicked is Player) {
            val result = carryManager.capturePlayer(player, clicked)
            when (result) {
                is CaptureResult.Success -> {
                    event.isCancelled = true
                }

                is CaptureResult.Rejected -> {
                    player.sendMessage(result.message)
                    event.isCancelled = true
                }

                is CaptureResult.Ignored -> Unit
            }
            return
        }

        if (clicked is Allay) {
            val mainIds = headItemFactory.findSessionIdsInItem(player.inventory.itemInMainHand)
            val offIds = headItemFactory.findSessionIdsInItem(player.inventory.itemInOffHand)
            if (mainIds.isNotEmpty() || offIds.isNotEmpty()) {
                event.isCancelled = true
                player.sendMessage(
                    Component.text("持ち運び中の頭はアレイに渡せません。", NamedTextColor.RED),
                )
            }
            return
        }

        if (clicked is ItemFrame) {
            val mainIds = headItemFactory.findSessionIdsInItem(player.inventory.itemInMainHand)
            val offIds = headItemFactory.findSessionIdsInItem(player.inventory.itemInOffHand)
            val candidateIds = mainIds + offIds
            if (candidateIds.isEmpty()) return

            val syncTask = {
                if (clicked.isValid && !clicked.isDead) {
                    val framedIds = headItemFactory.findSessionIdsInItem(clicked.item)
                    for (id in framedIds) {
                        carryManager.updateLocation(id, HeadLocationState.InItemFrame(clicked.uniqueId))
                        if (player.gameMode == GameMode.CREATIVE) {
                            headItemFactory.stripExtraDuplicatesFromInventory(player.inventory, id, keepFirst = false)
                        }
                    }
                }
            }
            carryManager.registerPendingTransferCheck(player.uniqueId, syncTask)
            plugin.server.scheduler.runTask(
                plugin,
                Runnable {
                    carryManager.unregisterPendingTransferCheck(player.uniqueId, syncTask)
                    syncTask()
                },
            )
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onArmorStandManipulate(event: PlayerArmorStandManipulateEvent) {
        val stand = event.rightClicked
        val player = event.player
        val playerIds = headItemFactory.findSessionIdsInItem(event.playerItem)
        val standIds = headItemFactory.findSessionIdsInItem(event.armorStandItem)
        val candidateIds = playerIds + standIds
        if (candidateIds.isEmpty()) return

        val syncTask = {
            if (stand.isValid && !stand.isDead) {
                val standEquipIds = collectArmorStandSessionIds(stand)
                for (id in standEquipIds) {
                    carryManager.updateLocation(id, HeadLocationState.InEntityInventory(stand.uniqueId))
                    if (player.gameMode == GameMode.CREATIVE) {
                        headItemFactory.stripExtraDuplicatesFromInventory(player.inventory, id, keepFirst = false)
                    }
                }
                carryManager.syncInventorySessionLocations(player.inventory)
            }
        }
        carryManager.registerPendingTransferCheck(player.uniqueId, syncTask)
        plugin.server.scheduler.runTask(
            plugin,
            Runnable {
                carryManager.unregisterPendingTransferCheck(player.uniqueId, syncTask)
                syncTask()
            },
        )
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onBlockPlace(event: BlockPlaceEvent) {
        val item = event.itemInHand
        val player = event.player
        val directSessionId = headItemFactory.extractSessionId(item) ?: return
        val session = carryManager.getSession(directSessionId)
        val targetPos = BlockPos.from(event.blockPlaced.location)
        if (session == null ||
            session.pendingDeath ||
            session.pendingReleaseLocation != null ||
            carryManager.isPlacedElsewhere(directSessionId, targetPos)
        ) {
            event.isCancelled = true
            player.sendMessage(
                Component.text("この頭ブロックは無効か、すでに別の場所に存在します。", NamedTextColor.RED),
            )
            plugin.server.scheduler.runTask(
                plugin,
                Runnable {
                    headItemFactory.stripExtraDuplicatesFromInventory(
                        player.inventory,
                        directSessionId,
                        keepFirst = false,
                    )
                },
            )
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockPlaceMonitor(event: BlockPlaceEvent) {
        val item = event.itemInHand
        val player = event.player
        val directSessionId = headItemFactory.extractSessionId(item)
        if (directSessionId != null) {
            val targetPos = BlockPos.from(event.blockPlaced.location)
            if (carryManager.isPlacedElsewhere(directSessionId, targetPos)) return
            if (!carryManager.placeHeadBlock(directSessionId, event.blockPlaced)) return
            if (player.gameMode == GameMode.CREATIVE) {
                plugin.server.scheduler.runTask(
                    plugin,
                    Runnable {
                        headItemFactory.stripExtraDuplicatesFromInventory(
                            player.inventory,
                            directSessionId,
                            keepFirst = false,
                        )
                    },
                )
            }
            return
        }

        val nestedIds = headItemFactory.findSessionIdsInItem(item)
        if (nestedIds.isNotEmpty()) {
            val pos = BlockPos.from(event.blockPlaced.location)
            for (sessionId in nestedIds) {
                carryManager.updateLocation(sessionId, HeadLocationState.InContainer(pos))
                if (player.gameMode == GameMode.CREATIVE) {
                    plugin.server.scheduler.runTask(
                        plugin,
                        Runnable {
                            headItemFactory.stripExtraDuplicatesFromInventory(
                                player.inventory,
                                sessionId,
                                keepFirst = false,
                            )
                        },
                    )
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onInteractBlock(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        if (event.hand != EquipmentSlot.HAND) return

        val block = event.clickedBlock ?: return
        val player = event.player

        if (player.isSneaking && isPlayerHeadBlock(block)) {
            resolveSessionIdFromPlacedBlock(block) ?: return
            if (!player.hasPermission("playerheadcarry.use")) {
                event.isCancelled = true
                player.sendMessage(
                    Component.text("この操作を行う権限がありません。", NamedTextColor.RED),
                )
            }
            return
        }

        val state = block.state
        if (state is DecoratedPot || state is Shelf) {
            val handIds =
                headItemFactory.findSessionIdsInItem(player.inventory.itemInMainHand) +
                    headItemFactory.findSessionIdsInItem(player.inventory.itemInOffHand)
            val relatedBlocks = if (state is Shelf) collectNearbyShelves(block) else listOf(block)
            val containerHasTracked =
                relatedBlocks.any { shelfBlock ->
                    val holder = shelfBlock.state as? TileStateInventoryHolder ?: return@any false
                    holder.inventory.contents.any { headItemFactory.findSessionIdsInItem(it).isNotEmpty() }
                }
            if (handIds.isEmpty() && !containerHasTracked) return

            val syncTask = {
                val movedIntoContainers = mutableSetOf<UUID>()
                for (targetBlock in relatedBlocks) {
                    if (!targetBlock.world.isChunkLoaded(targetBlock.x shr 4, targetBlock.z shr 4)) continue
                    val refreshed = targetBlock.state as? TileStateInventoryHolder ?: continue
                    carryManager.syncInventorySessionLocations(refreshed.inventory)
                    for (item in refreshed.inventory.contents) {
                        movedIntoContainers.addAll(headItemFactory.findSessionIdsInItem(item))
                    }
                }
                if (player.gameMode == GameMode.CREATIVE) {
                    for (id in movedIntoContainers) {
                        headItemFactory.stripExtraDuplicatesFromInventory(
                            player.inventory,
                            id,
                            keepFirst = false,
                        )
                    }
                }
                carryManager.syncInventorySessionLocations(player.inventory)
            }
            carryManager.registerPendingTransferCheck(player.uniqueId, syncTask)
            plugin.server.scheduler.runTask(
                plugin,
                Runnable {
                    carryManager.unregisterPendingTransferCheck(player.uniqueId, syncTask)
                    syncTask()
                },
            )
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onInteractBlockRelease(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        if (event.hand != EquipmentSlot.HAND) return

        val block = event.clickedBlock ?: return
        val player = event.player
        if (!player.isSneaking || !isPlayerHeadBlock(block)) return
        if (!player.hasPermission("playerheadcarry.use")) return

        val sessionId = resolveSessionIdFromPlacedBlock(block) ?: return
        event.isCancelled = true
        val releaseLoc =
            block.location.clone().add(0.5, 0.0, 0.5).apply {
                yaw = player.location.yaw
                pitch = 0f
            }
        carryManager.releasePlayer(
            sessionId = sessionId,
            releaseLocation = releaseLoc,
            removePlacedBlock = true,
            notifyReason = "${player.name} によって再スポーンしました。",
        )
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockBreak(event: BlockBreakEvent) {
        if (event.player.gameMode != GameMode.CREATIVE) return
        val block = event.block

        if (isPlayerHeadBlock(block)) {
            val sessionId = resolveSessionIdFromPlacedBlock(block) ?: return
            val session = carryManager.getSession(sessionId) ?: return
            val pos = BlockPos.from(block.location)
            val head = headItemFactory.createReplacementHead(session, plugin.server)
            val dropped = block.world.dropItemNaturally(block.location.clone().add(0.5, 0.5, 0.5), head)
            carryManager.updateLocation(
                session.sessionId,
                HeadLocationState.Dropped(dropped.uniqueId, pos),
            )
            return
        }

        val state = block.state
        if (state is TileStateInventoryHolder && state !is ShulkerBox) {
            val inv = state.inventory
            val pos = BlockPos.from(block.location)
            for (slot in 0 until inv.size) {
                val item = inv.getItem(slot) ?: continue
                val ids = headItemFactory.findSessionIdsInItem(item)
                if (ids.isEmpty()) continue
                val dropped =
                    block.world.dropItemNaturally(
                        block.location.clone().add(0.5, 0.5, 0.5),
                        item.clone(),
                    )
                inv.setItem(slot, null)
                for (id in ids) {
                    carryManager.updateLocation(
                        id,
                        HeadLocationState.Dropped(dropped.uniqueId, pos),
                    )
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onHangingBreakByEntity(event: HangingBreakByEntityEvent) {
        val frame = event.entity as? ItemFrame ?: return
        val remover = event.remover as? Player ?: return
        if (remover.gameMode != GameMode.CREATIVE) return
        dropFrameHeadIfPresent(frame)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onCreativeEntityDamage(event: EntityDamageByEntityEvent) {
        val damager = event.damager as? Player ?: return
        if (damager.gameMode != GameMode.CREATIVE) return

        val entity = event.entity
        if (entity is ItemFrame) {
            dropFrameHeadIfPresent(entity)
            return
        }

        if (entity is ArmorStand) {
            val equip = entity.equipment
            val slots =
                listOf(
                    equip.helmet to { equip.setHelmet(null) },
                    equip.chestplate to { equip.setChestplate(null) },
                    equip.leggings to { equip.setLeggings(null) },
                    equip.boots to { equip.setBoots(null) },
                    equip.itemInMainHand to { equip.setItemInMainHand(null) },
                    equip.itemInOffHand to { equip.setItemInOffHand(null) },
                )
            for ((item, clearAction) in slots) {
                val ids = headItemFactory.findSessionIdsInItem(item)
                if (ids.isEmpty()) continue
                val dropped = entity.world.dropItemNaturally(entity.location, item.clone())
                clearAction()
                val pos = BlockPos.from(dropped.location)
                for (id in ids) {
                    carryManager.updateLocation(id, HeadLocationState.Dropped(dropped.uniqueId, pos))
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockDropItem(event: BlockDropItemEvent) {
        val pos = BlockPos.from(event.block.location)
        val state = event.blockState
        val sessionIdFromState =
            (state as? Skull)?.let {
                headItemFactory.extractSessionId(it.persistentDataContainer)
            }
        val session =
            carryManager.getSessionByPlacedBlock(pos)
                ?: sessionIdFromState?.let { carryManager.getSession(it) }

        if (session != null) {
            var replaced = false
            for (itemEntity in event.items) {
                if (itemEntity.itemStack.type == Material.PLAYER_HEAD) {
                    itemEntity.itemStack = headItemFactory.createReplacementHead(session, plugin.server)
                    carryManager.updateLocation(
                        session.sessionId,
                        HeadLocationState.Dropped(itemEntity.uniqueId, pos),
                    )
                    replaced = true
                    break
                }
            }
            if (!replaced) {
                val head = headItemFactory.createReplacementHead(session, plugin.server)
                val dropped = event.block.world.dropItemNaturally(event.block.location.add(0.5, 0.5, 0.5), head)
                carryManager.updateLocation(
                    session.sessionId,
                    HeadLocationState.Dropped(dropped.uniqueId, pos),
                )
            }
            return
        }

        for (itemEntity in event.items) {
            val nestedIds = headItemFactory.findSessionIdsInItem(itemEntity.itemStack)
            for (id in nestedIds) {
                carryManager.updateLocation(
                    id,
                    HeadLocationState.Dropped(itemEntity.uniqueId, BlockPos.from(itemEntity.location)),
                )
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockFromTo(event: BlockFromToEvent) {
        handleNaturalBreakIfPlacedHead(event.toBlock)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onPistonExtend(event: BlockPistonExtendEvent) {
        for (block in event.blocks) {
            handleNaturalBreakIfPlacedHead(block)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onPistonRetract(event: BlockPistonRetractEvent) {
        for (block in event.blocks) {
            handleNaturalBreakIfPlacedHead(block)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockExplode(event: BlockExplodeEvent) {
        handleExplosionBlocks(event.blockList())
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onEntityExplode(event: EntityExplodeEvent) {
        handleExplosionBlocks(event.blockList())
    }

    private fun dropFrameHeadIfPresent(frame: ItemFrame) {
        val framedItem = frame.item
        val ids = headItemFactory.findSessionIdsInItem(framedItem)
        if (ids.isEmpty()) return
        val dropped = frame.world.dropItemNaturally(frame.location, framedItem.clone())
        frame.setItem(null, false)
        val pos = BlockPos.from(dropped.location)
        for (id in ids) {
            carryManager.updateLocation(id, HeadLocationState.Dropped(dropped.uniqueId, pos))
        }
    }

    private fun collectArmorStandSessionIds(stand: ArmorStand): Set<UUID> {
        val equip = stand.equipment
        val items =
            listOf(
                equip.helmet,
                equip.chestplate,
                equip.leggings,
                equip.boots,
                equip.itemInMainHand,
                equip.itemInOffHand,
            )
        val result = linkedSetOf<UUID>()
        for (item in items) {
            result.addAll(headItemFactory.findSessionIdsInItem(item))
        }
        return result
    }

    private fun collectNearbyShelves(origin: Block): List<Block> {
        val result = mutableListOf<Block>()
        val world = origin.world
        val ox = origin.x
        val oy = origin.y
        val oz = origin.z
        for (dx in -2..2) {
            val bx = ox + dx
            for (dz in -2..2) {
                val bz = oz + dz
                if (!world.isChunkLoaded(bx shr 4, bz shr 4)) continue
                val candidate = world.getBlockAt(bx, oy, bz)
                if (candidate.state is Shelf) {
                    result.add(candidate)
                }
            }
        }
        return result
    }

    private fun handleExplosionBlocks(blocks: MutableList<Block>) {
        val iterator = blocks.iterator()
        while (iterator.hasNext()) {
            val block = iterator.next()
            if (handleNaturalBreakIfPlacedHead(block)) {
                iterator.remove()
            }
        }
    }

    private fun handleNaturalBreakIfPlacedHead(block: Block): Boolean {
        if (!isPlayerHeadBlock(block)) return false
        val sessionId = resolveSessionIdFromPlacedBlock(block) ?: return false
        val session = carryManager.getSession(sessionId) ?: return false
        val pos = BlockPos.from(block.location)
        block.type = Material.AIR
        val head = headItemFactory.createReplacementHead(session, plugin.server)
        val dropped = block.world.dropItemNaturally(block.location.clone().add(0.5, 0.5, 0.5), head)
        carryManager.updateLocation(
            session.sessionId,
            HeadLocationState.Dropped(dropped.uniqueId, pos),
        )
        return true
    }

    private fun resolveSessionIdFromPlacedBlock(block: Block): UUID? {
        val pos = BlockPos.from(block.location)
        carryManager.getSessionByPlacedBlock(pos)?.let { return it.sessionId }
        val skull = block.state as? Skull ?: return null
        return headItemFactory.extractSessionId(skull.persistentDataContainer)
    }

    private fun isPlayerHeadBlock(block: Block): Boolean =
        block.type == Material.PLAYER_HEAD || block.type == Material.PLAYER_WALL_HEAD
}
