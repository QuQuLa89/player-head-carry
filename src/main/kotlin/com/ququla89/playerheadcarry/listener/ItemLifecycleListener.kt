package com.ququla89.playerheadcarry.listener

import com.ququla89.playerheadcarry.item.HeadItemFactory
import com.ququla89.playerheadcarry.manager.CarryManager
import com.ququla89.playerheadcarry.model.BlockPos
import com.ququla89.playerheadcarry.model.HeadLocationState
import io.papermc.paper.block.TileStateInventoryHolder
import io.papermc.paper.event.entity.EntityEquipmentChangedEvent
import org.bukkit.entity.Entity
import org.bukkit.entity.Item
import org.bukkit.entity.ItemFrame
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.entity.EntityRemoveEvent
import org.bukkit.event.entity.ItemDespawnEvent
import org.bukkit.event.entity.ItemMergeEvent
import org.bukkit.event.entity.ItemSpawnEvent
import org.bukkit.event.inventory.InventoryPickupItemEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.util.UUID

class ItemLifecycleListener(
    private val plugin: Plugin,
    private val carryManager: CarryManager,
    private val headItemFactory: HeadItemFactory,
) : Listener {
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onPlayerDropItem(event: PlayerDropItemEvent) {
        val itemEntity = event.itemDrop
        val sessionIds = headItemFactory.findSessionIdsInItem(itemEntity.itemStack)
        if (sessionIds.isEmpty()) return
        val pos = BlockPos.from(itemEntity.location)
        for (sessionId in sessionIds) {
            carryManager.updateLocation(sessionId, HeadLocationState.Dropped(itemEntity.uniqueId, pos))
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onItemSpawn(event: ItemSpawnEvent) {
        val itemEntity = event.entity
        val sessionIds = headItemFactory.findSessionIdsInItem(itemEntity.itemStack)
        if (sessionIds.isEmpty()) return
        val pos = BlockPos.from(event.location)
        for (sessionId in sessionIds) {
            carryManager.updateLocation(sessionId, HeadLocationState.Dropped(itemEntity.uniqueId, pos))
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onItemMerge(event: ItemMergeEvent) {
        if (headItemFactory.findSessionIdsInItem(event.entity.itemStack).isNotEmpty() ||
            headItemFactory.findSessionIdsInItem(event.target.itemStack).isNotEmpty()
        ) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onEntityPickupItem(event: EntityPickupItemEvent) {
        val sessionIds = headItemFactory.findSessionIdsInItem(event.item.itemStack)
        if (sessionIds.isEmpty()) return

        val picker = event.entity
        if (picker !is Player) {
            event.isCancelled = true
            return
        }

        for (sessionId in sessionIds) {
            carryManager.updateLocation(sessionId, HeadLocationState.HeldByPlayer(picker.uniqueId))
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onInventoryPickupItem(event: InventoryPickupItemEvent) {
        val sessionIds = headItemFactory.findSessionIdsInItem(event.item.itemStack)
        if (sessionIds.isEmpty()) return

        val nextState = carryManager.resolveLocationStateFromInventory(event.inventory) ?: return
        for (sessionId in sessionIds) {
            carryManager.updateLocation(sessionId, nextState)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onItemDespawn(event: ItemDespawnEvent) {
        val sessionIds = headItemFactory.findSessionIdsInItem(event.entity.itemStack)
        if (sessionIds.isEmpty()) return
        for (sessionId in sessionIds) {
            carryManager.killVictim(sessionId, "頭ブロックが5分経過してロストしたため死亡しました。")
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onItemDamage(event: EntityDamageEvent) {
        val item = event.entity as? Item ?: return
        val sessionIds = headItemFactory.findSessionIdsInItem(item.itemStack)
        if (sessionIds.isEmpty()) return

        val causeLabel =
            when (event.cause) {
                EntityDamageEvent.DamageCause.LAVA -> "溶岩"
                EntityDamageEvent.DamageCause.FIRE, EntityDamageEvent.DamageCause.FIRE_TICK -> "炎"
                EntityDamageEvent.DamageCause.CONTACT -> "サボテン"
                EntityDamageEvent.DamageCause.VOID -> "奈落"
                EntityDamageEvent.DamageCause.BLOCK_EXPLOSION, EntityDamageEvent.DamageCause.ENTITY_EXPLOSION -> "爆発"
                else -> "破壊"
            }

        plugin.server.scheduler.runTask(
            plugin,
            Runnable {
                if (!item.isValid || item.isDead) {
                    for (sessionId in sessionIds) {
                        carryManager.killVictim(sessionId, "頭ブロックが${causeLabel}により消滅したため死亡しました。")
                    }
                }
            },
        )
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onEntityRemove(event: EntityRemoveEvent) {
        val entity = event.entity
        if (entity is Item) {
            val isDestructionCause =
                when (event.cause) {
                    EntityRemoveEvent.Cause.DEATH,
                    EntityRemoveEvent.Cause.DESPAWN,
                    EntityRemoveEvent.Cause.OUT_OF_WORLD,
                    EntityRemoveEvent.Cause.EXPLODE,
                    -> true

                    else -> false
                }
            if (!isDestructionCause) return

            val sessionIds = headItemFactory.findSessionIdsInItem(entity.itemStack)
            if (sessionIds.isEmpty()) return

            val reason =
                if (event.cause == EntityRemoveEvent.Cause.DESPAWN) {
                    "頭ブロックが5分経過してロストしたため死亡しました。"
                } else {
                    "頭ブロックが消滅したため死亡しました。"
                }
            for (sessionId in sessionIds) {
                carryManager.killVictim(sessionId, reason)
            }
            return
        }

        if (entity is Player) return

        val isEntityDestructionCause =
            when (event.cause) {
                EntityRemoveEvent.Cause.DEATH,
                EntityRemoveEvent.Cause.DESPAWN,
                EntityRemoveEvent.Cause.OUT_OF_WORLD,
                EntityRemoveEvent.Cause.EXPLODE,
                EntityRemoveEvent.Cause.PLUGIN,
                -> true

                else -> false
            }
        if (!isEntityDestructionCause) return

        val itemSessionIds = collectEntitySessionIds(entity)
        val trackedSessionIds = carryManager.findSessionsTrackedInEntity(entity.uniqueId).map { it.sessionId }
        val candidateIds = itemSessionIds + trackedSessionIds
        if (candidateIds.isEmpty()) return

        for (sessionId in candidateIds) {
            val session = carryManager.getSession(sessionId) ?: continue
            if (session.pendingDeath || session.pendingReleaseLocation != null) continue
            if (session.locationState is HeadLocationState.Dropped) continue
            val trackedOnThisEntity =
                when (val state = session.locationState) {
                    is HeadLocationState.InEntityInventory -> state.entityUuid == entity.uniqueId
                    is HeadLocationState.InItemFrame -> state.frameUuid == entity.uniqueId
                    else -> false
                }
            if (!trackedOnThisEntity && sessionId !in itemSessionIds) continue
            carryManager.releasePlayer(
                sessionId = sessionId,
                releaseLocation = entity.location,
                removePlacedBlock = false,
                notifyReason = "頭ブロックを保持していたエンティティが消滅したため解放されました。",
            )
        }
    }

    private fun collectEntitySessionIds(entity: Entity): Set<UUID> {
        val result = linkedSetOf<UUID>()
        if (entity is ItemFrame) {
            result.addAll(headItemFactory.findSessionIdsInItem(entity.item))
        }
        if (entity is LivingEntity) {
            val equip = entity.equipment
            if (equip != null) {
                val items =
                    listOf<ItemStack?>(
                        equip.helmet,
                        equip.chestplate,
                        equip.leggings,
                        equip.boots,
                        equip.itemInMainHand,
                        equip.itemInOffHand,
                    )
                for (item in items) {
                    result.addAll(headItemFactory.findSessionIdsInItem(item))
                }
            }
        }
        if (entity is InventoryHolder) {
            for (item in entity.inventory.contents) {
                result.addAll(headItemFactory.findSessionIdsInItem(item))
            }
        }
        return result
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onEntityEquipmentChanged(event: EntityEquipmentChangedEvent) {
        val entity = event.entity
        if (entity is Player) return

        val removedIds = mutableSetOf<UUID>()
        for (change in event.equipmentChanges.values) {
            val newIds = headItemFactory.findSessionIdsInItem(change.newItem())
            for (id in newIds) {
                carryManager.updateLocation(id, HeadLocationState.InEntityInventory(entity.uniqueId))
            }
            val oldIds = headItemFactory.findSessionIdsInItem(change.oldItem())
            removedIds.addAll(oldIds - newIds)
        }

        if (removedIds.isEmpty()) return

        val loc = entity.location.clone()
        plugin.server.scheduler.runTask(
            plugin,
            Runnable {
                val world = loc.world ?: return@Runnable
                val cx = loc.blockX
                val cy = loc.blockY
                val cz = loc.blockZ
                for (dx in -4..4) {
                    val bx = cx + dx
                    for (dz in -4..4) {
                        val bz = cz + dz
                        if (!world.isChunkLoaded(bx shr 4, bz shr 4)) continue
                        for (dy in -2..2) {
                            val state = world.getBlockAt(bx, cy + dy, bz).state
                            if (state is TileStateInventoryHolder) {
                                carryManager.syncInventorySessionLocations(state.inventory)
                            }
                        }
                    }
                }
            },
        )
    }
}
