package com.ququla89.playerheadcarry.listener

import com.ququla89.playerheadcarry.item.HeadItemFactory
import com.ququla89.playerheadcarry.manager.CaptureResult
import com.ququla89.playerheadcarry.manager.CarryManager
import com.ququla89.playerheadcarry.model.BlockPos
import com.ququla89.playerheadcarry.model.HeadLocationState
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.Skull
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
import org.bukkit.event.entity.EntityExplodeEvent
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

        if (clicked is ItemFrame) {
            val mainIds = headItemFactory.findSessionIdsInItem(player.inventory.itemInMainHand)
            val offIds = headItemFactory.findSessionIdsInItem(player.inventory.itemInOffHand)
            val candidateIds = mainIds + offIds
            if (candidateIds.isEmpty()) return

            plugin.server.scheduler.runTask(
                plugin,
                Runnable {
                    if (!clicked.isValid || clicked.isDead) return@Runnable
                    val framedIds = headItemFactory.findSessionIdsInItem(clicked.item)
                    for (id in framedIds) {
                        carryManager.updateLocation(id, HeadLocationState.InItemFrame(clicked.uniqueId))
                    }
                },
            )
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onBlockPlace(event: BlockPlaceEvent) {
        val item = event.itemInHand
        val directSessionId = headItemFactory.extractSessionId(item)
        if (directSessionId != null) {
            val placed = carryManager.placeHeadBlock(directSessionId, event.blockPlaced)
            if (!placed) {
                // セッションが存在しない場合は通常の設置を許すが固有タグは残さない
                return
            }
            return
        }

        val nestedIds = headItemFactory.findSessionIdsInItem(item)
        if (nestedIds.isNotEmpty()) {
            val pos = BlockPos.from(event.blockPlaced.location)
            for (sessionId in nestedIds) {
                carryManager.updateLocation(sessionId, HeadLocationState.InContainer(pos))
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onInteractBlock(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        if (event.hand != EquipmentSlot.HAND) return
        if (!event.player.isSneaking) return

        val block = event.clickedBlock ?: return
        if (!isPlayerHeadBlock(block)) return

        val sessionId = resolveSessionIdFromPlacedBlock(block) ?: return
        event.isCancelled = true
        val releaseLoc = block.location.clone().add(0.5, 0.0, 0.5).apply {
            yaw = event.player.location.yaw
            pitch = 0f
        }
        carryManager.releasePlayer(
            sessionId = sessionId,
            releaseLocation = releaseLoc,
            removePlacedBlock = true,
            notifyReason = "${event.player.name} によって再スポーンしました。",
        )
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockBreak(event: BlockBreakEvent) {
        if (event.player.gameMode != GameMode.CREATIVE) return
        val block = event.block
        if (!isPlayerHeadBlock(block)) return
        val sessionId = resolveSessionIdFromPlacedBlock(block) ?: return
        val releaseLoc = block.location.clone().add(0.5, 0.0, 0.5)
        carryManager.releasePlayer(
            sessionId = sessionId,
            releaseLocation = releaseLoc,
            removePlacedBlock = false,
            notifyReason = "${event.player.name} によって頭ブロックが破壊されたため解放されました。",
        )
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onBlockDropItem(event: BlockDropItemEvent) {
        val pos = BlockPos.from(event.block.location)
        val state = event.blockState
        val sessionIdFromState = (state as? Skull)?.let {
            headItemFactory.extractSessionId(it.persistentDataContainer)
        }
        val session = carryManager.getSessionByPlacedBlock(pos)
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

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onBlockFromTo(event: BlockFromToEvent) {
        handleNaturalBreakIfPlacedHead(event.toBlock)
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onPistonExtend(event: BlockPistonExtendEvent) {
        for (block in event.blocks) {
            handleNaturalBreakIfPlacedHead(block)
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onPistonRetract(event: BlockPistonRetractEvent) {
        for (block in event.blocks) {
            handleNaturalBreakIfPlacedHead(block)
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onBlockExplode(event: BlockExplodeEvent) {
        handleExplosionBlocks(event.blockList())
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onEntityExplode(event: EntityExplodeEvent) {
        handleExplosionBlocks(event.blockList())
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
