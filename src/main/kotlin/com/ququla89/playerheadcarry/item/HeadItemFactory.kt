package com.ququla89.playerheadcarry.item

import com.destroystokyo.paper.profile.PlayerProfile
import com.ququla89.playerheadcarry.model.CarrySession
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Server
import org.bukkit.block.ShulkerBox
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BlockStateMeta
import org.bukkit.inventory.meta.BundleMeta
import org.bukkit.inventory.meta.SkullMeta
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import java.util.UUID

class HeadItemFactory(
    plugin: Plugin,
) {
    val sessionKey: NamespacedKey = NamespacedKey(plugin, "carry_session_id")
    val victimKey: NamespacedKey = NamespacedKey(plugin, "carry_victim_uuid")

    fun createHeadItem(
        victimProfile: PlayerProfile,
        victimUuid: UUID,
        victimName: String,
        sessionId: UUID,
    ): ItemStack {
        val item = ItemStack(Material.PLAYER_HEAD)
        val meta = item.itemMeta as SkullMeta
        meta.playerProfile = victimProfile
        meta.displayName(
            Component
                .text("$victimName の頭", NamedTextColor.GOLD)
                .decoration(TextDecoration.ITALIC, false),
        )
        meta.lore(
            listOf(
                Component
                    .text("持ち運び中のプレイヤー", NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC, false),
                Component
                    .text("設置後: SHIFT + 右クリックで解放", NamedTextColor.YELLOW)
                    .decoration(TextDecoration.ITALIC, false),
            ),
        )
        writeSessionToPdc(meta.persistentDataContainer, sessionId, victimUuid)
        item.itemMeta = meta
        return item
    }

    fun createReplacementHead(
        session: CarrySession,
        server: Server,
    ): ItemStack {
        val online = server.getPlayer(session.victimUuid)
        val profile = online?.playerProfile ?: server.createProfile(session.victimUuid, session.victimName)
        return createHeadItem(profile, session.victimUuid, session.victimName, session.sessionId)
    }

    fun writeSessionToPdc(
        pdc: PersistentDataContainer,
        sessionId: UUID,
        victimUuid: UUID,
    ) {
        pdc.set(sessionKey, PersistentDataType.STRING, sessionId.toString())
        pdc.set(victimKey, PersistentDataType.STRING, victimUuid.toString())
    }

    fun extractSessionId(pdc: PersistentDataContainer?): UUID? {
        if (pdc == null) return null
        val raw = pdc.get(sessionKey, PersistentDataType.STRING) ?: return null
        return runCatching { UUID.fromString(raw) }.getOrNull()
    }

    fun extractSessionId(item: ItemStack?): UUID? {
        if (item == null || item.type != Material.PLAYER_HEAD || !item.hasItemMeta()) return null
        return extractSessionId(item.itemMeta.persistentDataContainer)
    }

    fun findSessionIdsInItem(item: ItemStack?): Set<UUID> {
        if (item == null || item.type == Material.AIR) return emptySet()
        val result = linkedSetOf<UUID>()
        collectSessionIds(item, result)
        return result
    }

    private fun collectSessionIds(
        item: ItemStack?,
        out: MutableSet<UUID>,
    ) {
        if (item == null || item.type == Material.AIR) return
        extractSessionId(item)?.let { out.add(it) }
        if (!item.hasItemMeta()) return
        val meta = item.itemMeta
        if (meta is BlockStateMeta) {
            val state = meta.blockState
            if (state is ShulkerBox) {
                for (content in state.inventory.contents) {
                    collectSessionIds(content, out)
                }
            }
        }
        if (meta is BundleMeta) {
            for (bundled in meta.items) {
                collectSessionIds(bundled, out)
            }
        }
    }

    fun extractAndRemoveHeadsFromInventory(
        inventory: Inventory,
        targetSessionIds: Set<UUID>,
    ): List<Pair<UUID, ItemStack>> {
        if (targetSessionIds.isEmpty()) return emptyList()
        val extracted = mutableListOf<Pair<UUID, ItemStack>>()
        for (slot in 0 until inventory.size) {
            val item = inventory.getItem(slot) ?: continue
            val (updated, found) = extractAndRemoveFromItem(item, targetSessionIds)
            if (found.isNotEmpty()) {
                inventory.setItem(slot, updated)
                extracted.addAll(found)
            }
        }
        return extracted
    }

    fun extractAndRemoveFromItem(
        item: ItemStack?,
        targetSessionIds: Set<UUID>,
    ): Pair<ItemStack?, List<Pair<UUID, ItemStack>>> {
        if (item == null || item.type == Material.AIR) return item to emptyList()
        val directId = extractSessionId(item)
        if (directId != null && directId in targetSessionIds) {
            val single = item.clone().apply { amount = 1 }
            return if (item.amount > 1) {
                val remainder = item.clone().apply { amount = item.amount - 1 }
                remainder to listOf(directId to single)
            } else {
                null to listOf(directId to single)
            }
        }

        if (!item.hasItemMeta()) return item to emptyList()
        val cloned = item.clone()
        val meta = cloned.itemMeta
        val extracted = mutableListOf<Pair<UUID, ItemStack>>()

        if (meta is BlockStateMeta) {
            val state = meta.blockState
            if (state is ShulkerBox) {
                val subInv = state.inventory
                var changed = false
                for (slot in 0 until subInv.size) {
                    val subItem = subInv.getItem(slot) ?: continue
                    val (updatedSub, found) = extractAndRemoveFromItem(subItem, targetSessionIds)
                    if (found.isNotEmpty()) {
                        subInv.setItem(slot, updatedSub)
                        extracted.addAll(found)
                        changed = true
                    }
                }
                if (changed) {
                    meta.blockState = state
                    cloned.itemMeta = meta
                }
            }
        } else if (meta is BundleMeta) {
            val newItems = mutableListOf<ItemStack>()
            var changed = false
            for (bundled in meta.items) {
                val (updatedSub, found) = extractAndRemoveFromItem(bundled, targetSessionIds)
                if (found.isNotEmpty()) {
                    extracted.addAll(found)
                    changed = true
                }
                if (updatedSub != null && updatedSub.type != Material.AIR) {
                    newItems.add(updatedSub)
                }
            }
            if (changed) {
                meta.setItems(newItems)
                cloned.itemMeta = meta
            }
        }

        return cloned to extracted
    }

    fun containsSessionInInventory(
        inventory: Inventory,
        cursor: ItemStack?,
        sessionId: UUID,
    ): Boolean {
        if (sessionId in findSessionIdsInItem(cursor)) return true
        for (slot in 0 until inventory.size) {
            val item = inventory.getItem(slot) ?: continue
            if (sessionId in findSessionIdsInItem(item)) return true
        }
        return false
    }

    fun countOccurrencesInInventory(
        inventory: Inventory,
        cursor: ItemStack?,
        sessionId: UUID,
    ): Int {
        var count = countOccurrencesInItem(cursor, sessionId)
        for (slot in 0 until inventory.size) {
            val item = inventory.getItem(slot) ?: continue
            count += countOccurrencesInItem(item, sessionId)
        }
        return count
    }

    private fun countOccurrencesInItem(
        item: ItemStack?,
        sessionId: UUID,
    ): Int {
        if (item == null || item.type == Material.AIR) return 0
        var count = 0
        if (extractSessionId(item) == sessionId) {
            count += item.amount.coerceAtLeast(1)
        }
        if (!item.hasItemMeta()) return count
        val meta = item.itemMeta
        if (meta is BlockStateMeta) {
            val state = meta.blockState
            if (state is ShulkerBox) {
                for (content in state.inventory.contents) {
                    count += countOccurrencesInItem(content, sessionId)
                }
            }
        } else if (meta is BundleMeta) {
            for (bundled in meta.items) {
                count += countOccurrencesInItem(bundled, sessionId)
            }
        }
        return count
    }

    fun stripExtraDuplicatesFromInventory(
        inventory: Inventory,
        sessionId: UUID,
        keepFirst: Boolean,
    ): Int {
        var kept = !keepFirst
        var removed = 0
        for (slot in 0 until inventory.size) {
            val item = inventory.getItem(slot) ?: continue
            val (updated, slotRemoved, nowKept) = stripFromItem(item, sessionId, kept)
            kept = nowKept
            if (slotRemoved > 0) {
                inventory.setItem(slot, updated)
                removed += slotRemoved
            }
        }
        return removed
    }

    private fun stripFromItem(
        item: ItemStack?,
        sessionId: UUID,
        alreadyKept: Boolean,
    ): Triple<ItemStack?, Int, Boolean> {
        if (item == null || item.type == Material.AIR) return Triple(item, 0, alreadyKept)
        val directId = extractSessionId(item)
        if (directId == sessionId) {
            return if (!alreadyKept) {
                if (item.amount > 1) {
                    val single = item.clone().apply { amount = 1 }
                    Triple(single, item.amount - 1, true)
                } else {
                    Triple(item, 0, true)
                }
            } else {
                Triple(null, item.amount.coerceAtLeast(1), true)
            }
        }

        if (!item.hasItemMeta()) return Triple(item, 0, alreadyKept)
        val cloned = item.clone()
        val meta = cloned.itemMeta
        var kept = alreadyKept
        var removed = 0

        if (meta is BlockStateMeta) {
            val state = meta.blockState
            if (state is ShulkerBox) {
                val subInv = state.inventory
                var changed = false
                for (slot in 0 until subInv.size) {
                    val subItem = subInv.getItem(slot) ?: continue
                    val (updatedSub, subRemoved, nowKept) = stripFromItem(subItem, sessionId, kept)
                    kept = nowKept
                    if (subRemoved > 0) {
                        subInv.setItem(slot, updatedSub)
                        removed += subRemoved
                        changed = true
                    }
                }
                if (changed) {
                    meta.blockState = state
                    cloned.itemMeta = meta
                }
            }
        } else if (meta is BundleMeta) {
            val newItems = mutableListOf<ItemStack>()
            var changed = false
            for (bundled in meta.items) {
                val (updatedSub, subRemoved, nowKept) = stripFromItem(bundled, sessionId, kept)
                kept = nowKept
                if (subRemoved > 0) {
                    removed += subRemoved
                    changed = true
                }
                if (updatedSub != null && updatedSub.type != Material.AIR) {
                    newItems.add(updatedSub)
                }
            }
            if (changed) {
                meta.setItems(newItems)
                cloned.itemMeta = meta
            }
        }

        return Triple(cloned, removed, kept)
    }
}
