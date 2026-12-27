package com.ququla89.playerheadcarry.manager

import com.ququla89.playerheadcarry.item.HeadItemFactory
import com.ququla89.playerheadcarry.model.BlockPos
import com.ququla89.playerheadcarry.model.CarrySession
import com.ququla89.playerheadcarry.model.HeadLocationState
import com.ququla89.playerheadcarry.model.StoredLocation
import com.ququla89.playerheadcarry.storage.SessionStore
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Server
import org.bukkit.Sound
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.block.DoubleChest
import org.bukkit.block.Skull
import org.bukkit.entity.Entity
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import org.bukkit.plugin.Plugin
import java.util.UUID

sealed interface CaptureResult {
    data class Success(val session: CarrySession) : CaptureResult

    data object Ignored : CaptureResult

    data class Rejected(val message: String) : CaptureResult
}

class CarryManager(
    private val plugin: Plugin,
    private val server: Server,
    private val headItemFactory: HeadItemFactory,
    private val chunkTicketManager: ChunkTicketManager,
    private val cameraAnchorManager: CameraAnchorManager,
    private val sessionStore: SessionStore,
    private val missingTargetTimeoutChecks: Int = 20,
    private val scheduleLater: (Long, Runnable) -> Unit = { delay, task ->
        plugin.server.scheduler.runTaskLater(plugin, task, delay)
    },
    private val onCaptureSound: (Player, Player) -> Unit = { carrier, victim ->
        carrier.world.playSound(carrier.location, Sound.ITEM_BUNDLE_INSERT, 1.0f, 1.2f)
        carrier.world.playSound(carrier.location, Sound.ENTITY_ITEM_PICKUP, 0.8f, 0.9f)
        if (victim.world.uid != carrier.world.uid ||
            victim.location.distanceSquared(carrier.location) > 256.0
        ) {
            victim.playSound(victim.location, Sound.ITEM_BUNDLE_INSERT, 1.0f, 1.2f)
        }
    },
    private val onReleaseSound: (Player, Location) -> Unit = { _, releaseLocation ->
        val world = releaseLocation.world
        if (world != null) {
            world.playSound(releaseLocation, Sound.ITEM_BUNDLE_DROP_CONTENTS, 1.0f, 1.0f)
            world.playSound(releaseLocation, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0f, 1.2f)
            world.playSound(releaseLocation, Sound.ENTITY_ENDERMAN_TELEPORT, 0.5f, 1.3f)
        }
    },
) {
    private val bySessionId = linkedMapOf<UUID, CarrySession>()
    private val byVictimUuid = linkedMapOf<UUID, CarrySession>()
    private val byPlacedBlock = linkedMapOf<BlockPos, CarrySession>()
    private val internalTransitionVictims = mutableSetOf<UUID>()
    private val pendingTransferChecks = mutableMapOf<UUID, MutableList<() -> Unit>>()

    fun loadPersistedSessions() {
        cameraAnchorManager.cleanupOrphanAnchors(server.worlds)
        for (session in sessionStore.load()) {
            registerSession(session)
            val state = session.locationState
            if (state is HeadLocationState.Dropped) {
                val world = server.getWorld(state.lastPos.worldUuid)
                if (world != null) {
                    chunkTicketManager.pin(
                        session.sessionId,
                        world,
                        state.lastPos.x shr 4,
                        state.lastPos.z shr 4,
                    )
                }
            }
        }
    }

    fun allSessions(): Collection<CarrySession> = bySessionId.values.toList()

    fun getSession(sessionId: UUID): CarrySession? = bySessionId[sessionId]

    fun getSessionByVictim(victimUuid: UUID): CarrySession? = byVictimUuid[victimUuid]

    fun getSessionByPlacedBlock(pos: BlockPos): CarrySession? = byPlacedBlock[pos]

    fun findSessionsTrackedInEntity(entityUuid: UUID): List<CarrySession> = bySessionId.values.filter { session ->
        when (val state = session.locationState) {
            is HeadLocationState.InEntityInventory -> state.entityUuid == entityUuid
            is HeadLocationState.InItemFrame -> state.frameUuid == entityUuid
            else -> false
        }
    }

    fun registerPendingTransferCheck(playerUuid: UUID, check: () -> Unit) {
        pendingTransferChecks.getOrPut(playerUuid) { mutableListOf() }.add(check)
    }

    fun unregisterPendingTransferCheck(playerUuid: UUID, check: () -> Unit) {
        val list = pendingTransferChecks[playerUuid] ?: return
        list.remove(check)
        if (list.isEmpty()) {
            pendingTransferChecks.remove(playerUuid)
        }
    }

    fun isVictimLocked(victimUuid: UUID): Boolean {
        val session = byVictimUuid[victimUuid] ?: return false
        return !session.pendingDeath && session.pendingReleaseLocation == null
    }

    fun isInternalTransition(victimUuid: UUID): Boolean = victimUuid in internalTransitionVictims

    fun capturePlayer(carrier: Player, victim: Player): CaptureResult {
        if (carrier.uniqueId == victim.uniqueId) return CaptureResult.Ignored
        if (!carrier.isSneaking) return CaptureResult.Ignored
        if (carrier.inventory.itemInMainHand.type != Material.AIR ||
            carrier.inventory.itemInOffHand.type != Material.AIR
        ) {
            return CaptureResult.Ignored
        }
        if (!carrier.hasPermission("playerheadcarry.use")) {
            return CaptureResult.Rejected("この操作を行う権限がありません。")
        }
        if (victim.hasMetadata("NPC")) return CaptureResult.Ignored
        if (victim.isDead) return CaptureResult.Ignored
        if (victim.gameMode == GameMode.CREATIVE || victim.gameMode == GameMode.SPECTATOR) {
            return CaptureResult.Rejected("${victim.name} は現在のゲームモードのため頭ブロック化できません。")
        }
        if (victim.isInvulnerable) {
            return CaptureResult.Rejected("${victim.name} は無敵状態のため頭ブロック化できません。")
        }
        if (victim.hasPermission("playerheadcarry.exempt")) {
            return CaptureResult.Rejected("${victim.name} は頭ブロック化の免除対象のため持ち運べません。")
        }
        if (!victim.world.pvp) {
            return CaptureResult.Rejected("このワールドでは PvP が無効のため頭ブロック化できません。")
        }
        if (byVictimUuid.containsKey(victim.uniqueId)) {
            return CaptureResult.Rejected("${victim.name} はすでに持ち運ばれています。")
        }

        if (victim.isInsideVehicle) {
            victim.leaveVehicle()
        }
        if (victim.isSleeping) {
            victim.wakeup(false)
        }

        val sessionId = UUID.randomUUID()
        val previousMode = if (victim.gameMode == GameMode.SPECTATOR) GameMode.SURVIVAL else victim.gameMode
        val headItem =
            headItemFactory.createHeadItem(
                victimProfile = victim.playerProfile,
                victimUuid = victim.uniqueId,
                victimName = victim.name,
                sessionId = sessionId,
            )

        val session =
            CarrySession(
                sessionId = sessionId,
                victimUuid = victim.uniqueId,
                victimName = victim.name,
                previousGameMode = previousMode,
                locationState = HeadLocationState.HeldByPlayer(carrier.uniqueId),
            )

        registerSession(session)
        carrier.inventory.setItemInMainHand(headItem)
        syncSpectatorView(session)
        onCaptureSound(carrier, victim)
        saveSessions()

        carrier.sendMessage(
            Component.text("${victim.name} を頭ブロック化して持ち運びました。", NamedTextColor.GOLD),
        )
        victim.sendMessage(
            Component.text("${carrier.name} に頭ブロック化されました。解放されるまで視点が固定されます。", NamedTextColor.YELLOW),
        )
        return CaptureResult.Success(session)
    }

    fun updateLocation(sessionId: UUID, newState: HeadLocationState) {
        val session = bySessionId[sessionId] ?: return
        if (session.pendingDeath || session.pendingReleaseLocation != null) return

        val oldState = session.locationState
        if (oldState is HeadLocationState.PlacedBlock && oldState != newState) {
            byPlacedBlock.remove(oldState.pos)
        }
        if (oldState is HeadLocationState.Dropped && newState !is HeadLocationState.Dropped) {
            chunkTicketManager.unpin(sessionId)
        }

        val needsAnchor = newState is HeadLocationState.InContainer || newState is HeadLocationState.PlacedBlock
        if (!needsAnchor && session.cameraAnchorUuid != null) {
            cameraAnchorManager.removeAnchor(session.cameraAnchorUuid)
            session.cameraAnchorUuid = null
        }

        session.locationState = newState
        session.missingInventoryTicks = 0
        session.missingTargetTicks = 0
        if (newState is HeadLocationState.PlacedBlock) {
            byPlacedBlock[newState.pos] = session
        } else if (newState is HeadLocationState.Dropped) {
            val world = server.getWorld(newState.lastPos.worldUuid)
            if (world != null) {
                chunkTicketManager.pin(
                    sessionId,
                    world,
                    newState.lastPos.x shr 4,
                    newState.lastPos.z shr 4,
                )
            }
        }

        syncSpectatorView(session)
        saveSessions()
    }

    fun placeHeadBlock(sessionId: UUID, block: Block): Boolean {
        val session = bySessionId[sessionId] ?: return false
        if (session.pendingDeath || session.pendingReleaseLocation != null) return false

        val state = block.state
        if (state is Skull) {
            headItemFactory.writeSessionToPdc(state.persistentDataContainer, session.sessionId, session.victimUuid)
            state.update(true, false)
        }

        val pos = BlockPos.from(block.location)
        val yaw = HeadOrientation.yawFromBlock(block)
        updateLocation(sessionId, HeadLocationState.PlacedBlock(pos, yaw))
        return true
    }

    fun releasePlayer(
        sessionId: UUID,
        releaseLocation: Location,
        removePlacedBlock: Boolean = false,
        notifyReason: String? = null,
    ): Boolean {
        val session = bySessionId[sessionId] ?: return false

        val currentState = session.locationState
        if (removePlacedBlock && currentState is HeadLocationState.PlacedBlock) {
            val world = server.getWorld(currentState.pos.worldUuid)
            val block = world?.getBlockAt(currentState.pos.x, currentState.pos.y, currentState.pos.z)
            if (block != null && (block.type == Material.PLAYER_HEAD || block.type == Material.PLAYER_WALL_HEAD)) {
                block.type = Material.AIR
            }
            byPlacedBlock.remove(currentState.pos)
        }

        chunkTicketManager.unpin(sessionId)
        cameraAnchorManager.removeAnchor(session.cameraAnchorUuid)
        session.cameraAnchorUuid = null

        val victim = server.getPlayer(session.victimUuid)
        if (victim != null) {
            applyReleaseToOnlinePlayer(victim, session, releaseLocation, notifyReason)
            unregisterSession(session)
        } else {
            session.locationState = HeadLocationState.PendingResolution
            session.pendingReleaseLocation = StoredLocation.from(releaseLocation)
        }
        saveSessions()
        return true
    }

    fun killVictim(sessionId: UUID, reason: String): Boolean {
        val session = bySessionId[sessionId] ?: return false
        if (session.pendingDeath) return true

        val currentState = session.locationState
        if (currentState is HeadLocationState.PlacedBlock) {
            byPlacedBlock.remove(currentState.pos)
        }
        chunkTicketManager.unpin(sessionId)
        cameraAnchorManager.removeAnchor(session.cameraAnchorUuid)
        session.cameraAnchorUuid = null

        val victim = server.getPlayer(session.victimUuid)
        if (victim != null) {
            applyDeathToOnlinePlayer(victim, session, reason)
            unregisterSession(session)
        } else {
            session.locationState = HeadLocationState.PendingResolution
            session.pendingDeath = true
            session.pendingDeathReason = reason
        }
        saveSessions()
        return true
    }

    fun handleVictimDeath(victim: Player): Boolean {
        if (isInternalTransition(victim.uniqueId)) return false
        val session = byVictimUuid[victim.uniqueId] ?: return false

        val currentState = session.locationState
        if (currentState is HeadLocationState.PlacedBlock) {
            val world = server.getWorld(currentState.pos.worldUuid)
            val block = world?.getBlockAt(currentState.pos.x, currentState.pos.y, currentState.pos.z)
            if (block != null && (block.type == Material.PLAYER_HEAD || block.type == Material.PLAYER_WALL_HEAD)) {
                block.type = Material.AIR
            }
            byPlacedBlock.remove(currentState.pos)
        } else if (currentState is HeadLocationState.HeldByPlayer) {
            val holder = server.getPlayer(currentState.holderUuid)
            if (holder != null && holder.isOnline) {
                headItemFactory.stripExtraDuplicatesFromInventory(
                    holder.inventory,
                    session.sessionId,
                    keepFirst = false,
                )
            }
        }

        chunkTicketManager.unpin(session.sessionId)
        cameraAnchorManager.removeAnchor(session.cameraAnchorUuid)
        session.cameraAnchorUuid = null

        internalTransition(victim.uniqueId) {
            if (victim.spectatorTarget != null) {
                victim.spectatorTarget = null
            }
            victim.gameMode = session.previousGameMode
        }

        unregisterSession(session)
        saveSessions()
        return true
    }

    fun forceDropFromPlayer(carrier: Player): Int {
        // 同一 tick の移動予約チェックを同期的に消化し、移動済みセッションの誤再生成を防ぐ
        pendingTransferChecks.remove(carrier.uniqueId)?.forEach { check ->
            check()
        }

        // 現在開いているコンテナ等も同期的に走査して移動済みセッションの位置を確定させる
        val openTopInventory = runCatching { carrier.openInventory.topInventory }.getOrNull()
        if (openTopInventory != null && openTopInventory !== carrier.inventory) {
            syncInventorySessionLocations(openTopInventory)
        }

        val heldIds =
            bySessionId.values
                .filter {
                    !it.pendingDeath &&
                        it.pendingReleaseLocation == null &&
                        (it.locationState as? HeadLocationState.HeldByPlayer)?.holderUuid == carrier.uniqueId
                }.map { it.sessionId }
                .toSet()

        if (heldIds.isEmpty()) return 0

        val extracted = headItemFactory.extractAndRemoveHeadsFromInventory(carrier.inventory, heldIds)
        var droppedCount = 0
        for ((sessionId, headItem) in extracted) {
            val droppedEntity = carrier.world.dropItemNaturally(carrier.location, headItem)
            updateLocation(
                sessionId,
                HeadLocationState.Dropped(droppedEntity.uniqueId, BlockPos.from(droppedEntity.location)),
            )
            droppedCount++
        }

        // 万一インベントリ内で見つけられなかった残余セッションもフォールバックで頭再生成してドロップ
        val droppedIds = extracted.map { it.first }.toSet()
        for (missingId in heldIds - droppedIds) {
            val session = bySessionId[missingId] ?: continue
            val replacement = headItemFactory.createReplacementHead(session, server)
            val droppedEntity = carrier.world.dropItemNaturally(carrier.location, replacement)
            updateLocation(
                missingId,
                HeadLocationState.Dropped(droppedEntity.uniqueId, BlockPos.from(droppedEntity.location)),
            )
            droppedCount++
        }
        return droppedCount
    }

    fun handlePlayerJoin(player: Player) {
        val session = byVictimUuid[player.uniqueId] ?: return
        session.victimName = player.name
        scheduleLater(
            1L,
            Runnable {
                if (!player.isOnline) return@Runnable
                val current = bySessionId[session.sessionId] ?: return@Runnable
                when {
                    current.pendingDeath -> {
                        val reason = current.pendingDeathReason ?: "持ち運び中の頭が消滅しました。"
                        applyDeathToOnlinePlayer(player, current, reason)
                        unregisterSession(current)
                        saveSessions()
                    }

                    current.pendingReleaseLocation != null -> {
                        val stored = current.pendingReleaseLocation!!
                        val world = server.getWorld(stored.worldUuid) ?: player.world
                        applyReleaseToOnlinePlayer(
                            player,
                            current,
                            stored.toLocation(world),
                            "頭ブロックから解放されました。",
                        )
                        unregisterSession(current)
                        saveSessions()
                    }

                    else -> {
                        syncSpectatorView(current)
                    }
                }
            },
        )
    }

    fun isPlacedElsewhere(sessionId: UUID, targetPos: BlockPos): Boolean {
        val session = bySessionId[sessionId] ?: return false
        val placed = session.locationState as? HeadLocationState.PlacedBlock ?: return false
        return placed.pos != targetPos
    }

    fun syncSessionsHeldBy(holderUuid: UUID) {
        for (session in bySessionId.values.toList()) {
            if (session.pendingDeath || session.pendingReleaseLocation != null) continue
            val held = session.locationState as? HeadLocationState.HeldByPlayer ?: continue
            if (held.holderUuid == holderUuid) {
                syncSpectatorView(session)
            }
        }
    }

    fun verifyHeldItemPresence(session: CarrySession, increment: Int = 1): Boolean {
        if (session.pendingDeath || session.pendingReleaseLocation != null) return true
        val state = session.locationState as? HeadLocationState.HeldByPlayer ?: return true
        val holder = server.getPlayer(state.holderUuid) ?: return true
        if (!holder.isOnline || holder.isDead) return true

        val present =
            headItemFactory.containsSessionInInventory(
                holder.inventory,
                holder.itemOnCursor,
                session.sessionId,
            )
        if (present) {
            session.missingInventoryTicks = 0
            return true
        }
        session.missingInventoryTicks += increment
        if (session.missingInventoryTicks >= 2) {
            killVictim(session.sessionId, "頭ブロックが消去されたため死亡しました。")
            return false
        }
        return true
    }

    fun tickSync() {
        for (session in bySessionId.values.toList()) {
            if (session.pendingDeath || session.pendingReleaseLocation != null) continue
            when (val state = session.locationState) {
                is HeadLocationState.HeldByPlayer -> {
                    if (!verifyHeldItemPresence(session, 1)) {
                        continue
                    }
                }

                is HeadLocationState.PlacedBlock -> {
                    val world = server.getWorld(state.pos.worldUuid)
                    if (world != null && world.isChunkLoaded(state.pos.x shr 4, state.pos.z shr 4)) {
                        val block = world.getBlockAt(state.pos.x, state.pos.y, state.pos.z)
                        if (block.type != Material.PLAYER_HEAD && block.type != Material.PLAYER_WALL_HEAD) {
                            releasePlayer(
                                sessionId = session.sessionId,
                                releaseLocation = state.pos.toCenterLocation(world),
                                removePlacedBlock = false,
                                notifyReason = "設置されていた頭ブロックが消失したため解放されました。",
                            )
                            continue
                        }
                        session.missingTargetTicks = 0
                    }
                }

                is HeadLocationState.Dropped -> {
                    val itemEntity = server.getEntity(state.itemEntityUuid) as? Item
                    if (itemEntity != null && itemEntity.isValid && !itemEntity.isDead) {
                        session.missingTargetTicks = 0
                        val newPos = BlockPos.from(itemEntity.location)
                        if (newPos != state.lastPos) {
                            session.locationState = HeadLocationState.Dropped(state.itemEntityUuid, newPos)
                        }
                        chunkTicketManager.pin(
                            session.sessionId,
                            itemEntity.world,
                            itemEntity.location.blockX shr 4,
                            itemEntity.location.blockZ shr 4,
                        )
                    } else {
                        session.missingTargetTicks++
                        if (session.missingTargetTicks >= missingTargetTimeoutChecks) {
                            releaseUnreachableSession(
                                session = session,
                                fallbackPos = state.lastPos,
                                reason = "ドロップされた頭ブロックが見失われたため解放されました。",
                            )
                            continue
                        }
                    }
                }

                is HeadLocationState.InEntityInventory -> {
                    val entity = server.getEntity(state.entityUuid)
                    if (entity != null && entity.isValid && !entity.isDead) {
                        session.missingTargetTicks = 0
                    } else {
                        session.missingTargetTicks++
                        if (session.missingTargetTicks >= missingTargetTimeoutChecks) {
                            releaseUnreachableSession(
                                session = session,
                                fallbackPos = null,
                                reason = "頭ブロックを保持していたエンティティが見失われたため解放されました。",
                            )
                            continue
                        }
                    }
                }

                is HeadLocationState.InItemFrame -> {
                    val frame = server.getEntity(state.frameUuid)
                    if (frame != null && frame.isValid && !frame.isDead) {
                        session.missingTargetTicks = 0
                    } else {
                        session.missingTargetTicks++
                        if (session.missingTargetTicks >= missingTargetTimeoutChecks) {
                            releaseUnreachableSession(
                                session = session,
                                fallbackPos = null,
                                reason = "頭ブロックを保持していた額縁が見失われたため解放されました。",
                            )
                            continue
                        }
                    }
                }

                is HeadLocationState.InContainer,
                is HeadLocationState.PendingResolution,
                -> Unit
            }
            syncSpectatorView(session)
        }
    }

    private fun releaseUnreachableSession(session: CarrySession, fallbackPos: BlockPos?, reason: String) {
        val releaseLocation =
            fallbackPos?.let { pos -> server.getWorld(pos.worldUuid)?.let { pos.toCenterLocation(it) } }
                ?: server.getPlayer(session.victimUuid)?.location
                ?: server.worlds.firstOrNull()?.spawnLocation
        if (releaseLocation != null) {
            releasePlayer(
                sessionId = session.sessionId,
                releaseLocation = releaseLocation,
                removePlacedBlock = false,
                notifyReason = reason,
            )
            return
        }
        chunkTicketManager.unpin(session.sessionId)
        cameraAnchorManager.removeAnchor(session.cameraAnchorUuid)
        session.cameraAnchorUuid = null
        unregisterSession(session)
        saveSessions()
    }

    fun syncSpectatorView(session: CarrySession) {
        if (session.pendingDeath || session.pendingReleaseLocation != null) return
        val victim = server.getPlayer(session.victimUuid) ?: return
        if (!victim.isOnline || victim.isDead) return

        val target = resolveTargetEntity(session) ?: return
        if (!target.isValid || target.isDead) return

        if (victim.gameMode != GameMode.SPECTATOR) {
            internalTransition(victim.uniqueId) {
                victim.gameMode = GameMode.SPECTATOR
            }
        }

        val sameWorld = victim.world.uid == target.world.uid
        val farAway = !sameWorld || victim.location.distanceSquared(target.location) > 1024.0
        if (farAway) {
            internalTransition(victim.uniqueId) {
                victim.spectatorTarget = null
                victim.teleport(target.location)
            }
        }

        if (victim.spectatorTarget?.uniqueId != target.uniqueId) {
            internalTransition(victim.uniqueId) {
                victim.spectatorTarget = target
            }
        }
    }

    fun resolveLocationStateFromInventory(inventory: Inventory): HeadLocationState? {
        val holder = inventory.holder
        return when (holder) {
            is Player -> HeadLocationState.HeldByPlayer(holder.uniqueId)
            is BlockState -> HeadLocationState.InContainer(BlockPos.from(holder.block.location))
            is DoubleChest -> HeadLocationState.InContainer(BlockPos.from(holder.location))
            is Entity -> HeadLocationState.InEntityInventory(holder.uniqueId)
            else -> inventory.location?.let { HeadLocationState.InContainer(BlockPos.from(it)) }
        }
    }

    fun syncInventorySessionLocations(inventory: Inventory) {
        val state = resolveLocationStateFromInventory(inventory) ?: return
        for (slot in 0 until inventory.size) {
            val item = inventory.getItem(slot) ?: continue
            for (sessionId in headItemFactory.findSessionIdsInItem(item)) {
                val session = bySessionId[sessionId] ?: continue
                if (session.locationState != state) {
                    updateLocation(sessionId, state)
                }
            }
        }
    }

    fun shutdown() {
        pendingTransferChecks.clear()
        for (session in bySessionId.values) {
            cameraAnchorManager.removeAnchor(session.cameraAnchorUuid)
            session.cameraAnchorUuid = null
        }
        chunkTicketManager.unpinAll()
        saveSessions()
    }

    fun saveSessions() {
        sessionStore.save(bySessionId.values)
    }

    private fun resolveTargetEntity(session: CarrySession): Entity? {
        return when (val state = session.locationState) {
            is HeadLocationState.HeldByPlayer -> {
                server.getPlayer(state.holderUuid)
            }

            is HeadLocationState.InContainer -> {
                val world = server.getWorld(state.pos.worldUuid) ?: return null
                val anchor =
                    cameraAnchorManager.ensureAnchor(
                        state.pos.toCenterLocation(world),
                        session.sessionId,
                        session.cameraAnchorUuid,
                    )
                session.cameraAnchorUuid = anchor?.uniqueId
                anchor
            }

            is HeadLocationState.InEntityInventory -> {
                server.getEntity(state.entityUuid)
            }

            is HeadLocationState.InItemFrame -> {
                server.getEntity(state.frameUuid)
            }

            is HeadLocationState.Dropped -> {
                val itemEntity = server.getEntity(state.itemEntityUuid)
                if (itemEntity is Item && itemEntity.isValid && !itemEntity.isDead) {
                    if (session.cameraAnchorUuid != null) {
                        cameraAnchorManager.removeAnchor(session.cameraAnchorUuid)
                        session.cameraAnchorUuid = null
                    }
                    itemEntity
                } else {
                    val world = server.getWorld(state.lastPos.worldUuid) ?: return null
                    val anchor =
                        cameraAnchorManager.ensureAnchor(
                            state.lastPos.toCenterLocation(world),
                            session.sessionId,
                            session.cameraAnchorUuid,
                        )
                    session.cameraAnchorUuid = anchor?.uniqueId
                    anchor
                }
            }

            is HeadLocationState.PlacedBlock -> {
                val world = server.getWorld(state.pos.worldUuid) ?: return null
                val anchor =
                    cameraAnchorManager.ensureAnchor(
                        state.pos.toHeadCameraLocation(world, state.yaw),
                        session.sessionId,
                        session.cameraAnchorUuid,
                    )
                session.cameraAnchorUuid = anchor?.uniqueId
                anchor
            }

            is HeadLocationState.PendingResolution -> null
        }
    }

    private fun applyReleaseToOnlinePlayer(
        victim: Player,
        session: CarrySession,
        releaseLocation: Location,
        notifyReason: String?,
    ) {
        internalTransition(victim.uniqueId) {
            if (victim.spectatorTarget != null) {
                victim.spectatorTarget = null
            }
            victim.gameMode = session.previousGameMode
            victim.teleport(releaseLocation)
        }
        val msg = notifyReason ?: "頭ブロックから解放されました。"
        victim.sendMessage(Component.text(msg, NamedTextColor.GREEN))
        onReleaseSound(victim, releaseLocation)
    }

    private fun applyDeathToOnlinePlayer(victim: Player, session: CarrySession, reason: String) {
        victim.sendMessage(Component.text(reason, NamedTextColor.RED))
        internalTransition(victim.uniqueId) {
            if (victim.spectatorTarget != null) {
                victim.spectatorTarget = null
            }
            victim.gameMode = session.previousGameMode
            victim.health = 0.0
        }
    }

    private inline fun internalTransition(victimUuid: UUID, block: () -> Unit) {
        internalTransitionVictims.add(victimUuid)
        try {
            block()
        } finally {
            internalTransitionVictims.remove(victimUuid)
        }
    }

    private fun registerSession(session: CarrySession) {
        bySessionId[session.sessionId] = session
        byVictimUuid[session.victimUuid] = session
        val state = session.locationState
        if (state is HeadLocationState.PlacedBlock) {
            byPlacedBlock[state.pos] = session
        }
    }

    private fun unregisterSession(session: CarrySession) {
        bySessionId.remove(session.sessionId)
        byVictimUuid.remove(session.victimUuid)
        val state = session.locationState
        if (state is HeadLocationState.PlacedBlock) {
            byPlacedBlock.remove(state.pos)
        }
    }
}
