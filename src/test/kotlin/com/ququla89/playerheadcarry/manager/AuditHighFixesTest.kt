package com.ququla89.playerheadcarry.manager

import com.destroystokyo.paper.profile.PlayerProfile
import com.ququla89.playerheadcarry.item.HeadItemFactory
import com.ququla89.playerheadcarry.listener.CaptureAndPlaceListener
import com.ququla89.playerheadcarry.listener.InventoryTrackListener
import com.ququla89.playerheadcarry.listener.ItemLifecycleListener
import com.ququla89.playerheadcarry.model.BlockPos
import com.ququla89.playerheadcarry.model.CarrySession
import com.ququla89.playerheadcarry.model.HeadLocationState
import com.ququla89.playerheadcarry.storage.SessionStore
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.block.Chest
import org.bukkit.block.data.BlockData
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Item
import org.bukkit.entity.ItemFrame
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityRemoveEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EntityEquipment
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.plugin.Plugin
import org.bukkit.scheduler.BukkitScheduler
import org.mockito.Mockito
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuditHighFixesTest {
    private data class Harness(
        val plugin: Plugin,
        val server: Server,
        val scheduler: BukkitScheduler,
        val world: World,
        val headItemFactory: HeadItemFactory,
        val chunkTicketManager: ChunkTicketManager,
        val cameraAnchorManager: CameraAnchorManager,
        val sessionStore: SessionStore,
        val carryManager: CarryManager,
    )

    private fun <T> eqNonNull(value: T): T {
        Mockito.eq(value)
        return value
    }

    private fun anyUuid(): UUID {
        Mockito.any(UUID::class.java)
        return UUID(0L, 0L)
    }

    private fun createHarness(missingTargetTimeoutChecks: Int = 3): Harness {
        val plugin = mock(Plugin::class.java)
        val server = mock(Server::class.java)
        val scheduler = mock(BukkitScheduler::class.java)
        val worldUuid = UUID.randomUUID()
        val world = mock(World::class.java)
        `when`(plugin.server).thenReturn(server)
        `when`(server.scheduler).thenReturn(scheduler)
        `when`(world.uid).thenReturn(worldUuid)
        `when`(world.pvp).thenReturn(true)
        `when`(server.getWorld(worldUuid)).thenReturn(world)
        `when`(server.worlds).thenReturn(listOf(world))
        `when`(world.spawnLocation).thenReturn(Location(world, 0.0, 64.0, 0.0))

        val headItemFactory = mock(HeadItemFactory::class.java)
        val chunkTicketManager = ChunkTicketManager(plugin)
        val cameraAnchorManager = mock(CameraAnchorManager::class.java)
        val sessionStore = mock(SessionStore::class.java)

        val carryManager =
            CarryManager(
                plugin = plugin,
                server = server,
                headItemFactory = headItemFactory,
                chunkTicketManager = chunkTicketManager,
                cameraAnchorManager = cameraAnchorManager,
                sessionStore = sessionStore,
                missingTargetTimeoutChecks = missingTargetTimeoutChecks,
                scheduleLater = { _, task -> task.run() },
                onCaptureSound = { _, _ -> },
                onReleaseSound = { _, _ -> },
            )
        return Harness(
            plugin = plugin,
            server = server,
            scheduler = scheduler,
            world = world,
            headItemFactory = headItemFactory,
            chunkTicketManager = chunkTicketManager,
            cameraAnchorManager = cameraAnchorManager,
            sessionStore = sessionStore,
            carryManager = carryManager,
        )
    }

    private fun mockPlayer(
        uuid: UUID,
        name: String,
        world: World,
        sneaking: Boolean = true,
        hasUsePerm: Boolean = true,
        gameMode: GameMode = GameMode.SURVIVAL,
    ): Player {
        val player = mock(Player::class.java)
        val inv = mock(PlayerInventory::class.java)
        val mainItem = mock(ItemStack::class.java)
        val offItem = mock(ItemStack::class.java)
        val profile = mock(PlayerProfile::class.java)

        `when`(mainItem.type).thenReturn(Material.AIR)
        `when`(offItem.type).thenReturn(Material.AIR)
        `when`(inv.itemInMainHand).thenReturn(mainItem)
        `when`(inv.itemInOffHand).thenReturn(offItem)

        `when`(player.uniqueId).thenReturn(uuid)
        `when`(player.name).thenReturn(name)
        `when`(player.isSneaking).thenReturn(sneaking)
        `when`(player.inventory).thenReturn(inv)
        `when`(player.hasPermission("playerheadcarry.use")).thenReturn(hasUsePerm)
        `when`(player.gameMode).thenReturn(gameMode)
        `when`(player.world).thenReturn(world)
        `when`(player.location).thenReturn(Location(world, 10.0, 64.0, 10.0))
        `when`(player.playerProfile).thenReturn(profile)
        `when`(player.isOnline).thenReturn(true)
        `when`(player.isValid).thenReturn(true)
        `when`(player.isDead).thenReturn(false)
        return player
    }

    private fun captureHelper(h: Harness, carrier: Player, victim: Player, headItem: ItemStack): CarrySession {
        val carrierId = carrier.uniqueId
        val victimId = victim.uniqueId
        val victimName = victim.name
        val profile = victim.playerProfile
        `when`(h.server.getPlayer(carrierId)).thenReturn(carrier)
        `when`(h.server.getPlayer(victimId)).thenReturn(victim)
        `when`(
            h.headItemFactory.createHeadItem(
                eqNonNull(profile),
                eqNonNull(victimId),
                eqNonNull(victimName),
                anyUuid(),
            ),
        ).thenReturn(headItem)
        return (h.carryManager.capturePlayer(carrier, victim) as CaptureResult.Success).session
    }

    @Test
    fun `issue 1 - onBlockPlace at HIGH does not commit state before MONITOR so protection cancel keeps head`() {
        val h = createHarness()
        val listener = CaptureAndPlaceListener(h.plugin, h.carryManager, h.headItemFactory)
        val carrier = mockPlayer(UUID.randomUUID(), "Carrier", h.world, gameMode = GameMode.CREATIVE)
        val victim = mockPlayer(UUID.randomUUID(), "Victim", h.world)
        val headItem = mock(ItemStack::class.java)
        val session = captureHelper(h, carrier, victim, headItem)

        val highAnn =
            CaptureAndPlaceListener::class.java
                .getMethod("onBlockPlace", BlockPlaceEvent::class.java)
                .getAnnotation(EventHandler::class.java)
        val monitorAnn =
            CaptureAndPlaceListener::class.java
                .getMethod("onBlockPlaceMonitor", BlockPlaceEvent::class.java)
                .getAnnotation(EventHandler::class.java)
        assertEquals(EventPriority.HIGH, highAnn.priority)
        assertTrue(highAnn.ignoreCancelled)
        assertEquals(EventPriority.MONITOR, monitorAnn.priority)
        assertTrue(monitorAnn.ignoreCancelled)

        val placedBlock = mock(Block::class.java)
        val placedLoc = Location(h.world, 15.0, 64.0, 15.0)
        `when`(placedBlock.location).thenReturn(placedLoc)
        `when`(placedBlock.blockData).thenReturn(mock(BlockData::class.java))
        `when`(placedBlock.state).thenReturn(mock(BlockState::class.java))
        `when`(h.headItemFactory.extractSessionId(headItem)).thenReturn(session.sessionId)

        val event = mock(BlockPlaceEvent::class.java)
        `when`(event.itemInHand).thenReturn(headItem)
        `when`(event.player).thenReturn(carrier)
        `when`(event.blockPlaced).thenReturn(placedBlock)

        // HIGH only validates; it must not commit PlacedBlock or strip creative duplicates
        listener.onBlockPlace(event)
        verify(event, never()).isCancelled = true
        assertIs<HeadLocationState.HeldByPlayer>(session.locationState)
        assertNull(h.carryManager.getSessionByPlacedBlock(BlockPos.from(placedLoc)))
        verify(h.scheduler, never()).runTask(Mockito.any(Plugin::class.java), Mockito.any(Runnable::class.java))

        // Only when MONITOR runs (not cancelled by HIGHEST protection) does PlacedBlock commit
        listener.onBlockPlaceMonitor(event)
        assertIs<HeadLocationState.PlacedBlock>(session.locationState)
        assertNotNull(h.carryManager.getSessionByPlacedBlock(BlockPos.from(placedLoc)))
    }

    @Test
    fun `issue 2 - forceDropFromPlayer skips fallback regeneration when head already moved to open topInventory`() {
        val h = createHarness()
        val carrier = mockPlayer(UUID.randomUUID(), "Carrier", h.world)
        val victim = mockPlayer(UUID.randomUUID(), "Victim", h.world)
        val headItem = mock(ItemStack::class.java)
        val session = captureHelper(h, carrier, victim, headItem)

        val chestBlock = mock(Block::class.java)
        val chestLoc = Location(h.world, 20.0, 64.0, 20.0)
        `when`(chestBlock.location).thenReturn(chestLoc)
        val chestState = mock(Chest::class.java)
        `when`(chestState.block).thenReturn(chestBlock)

        val topInv = mock(Inventory::class.java)
        `when`(topInv.holder).thenReturn(chestState)
        `when`(topInv.size).thenReturn(27)
        `when`(topInv.getItem(0)).thenReturn(headItem)
        `when`(h.headItemFactory.findSessionIdsInItem(headItem)).thenReturn(setOf(session.sessionId))

        val openView = mock(InventoryView::class.java)
        `when`(openView.topInventory).thenReturn(topInv)
        `when`(carrier.openInventory).thenReturn(openView)

        val droppedCount = h.carryManager.forceDropFromPlayer(carrier)
        assertEquals(0, droppedCount)
        assertIs<HeadLocationState.InContainer>(session.locationState)
        verify(h.headItemFactory, never()).createReplacementHead(session, h.server)
    }

    @Test
    fun `issue 2 - same-tick inventory click or item frame transfer flushed on quit prevents duplication`() {
        val h = createHarness()
        val carrier = mockPlayer(UUID.randomUUID(), "Carrier", h.world)
        val victim = mockPlayer(UUID.randomUUID(), "Victim", h.world)
        val headItem = mock(ItemStack::class.java)
        val session = captureHelper(h, carrier, victim, headItem)

        // Simulate same-tick ItemFrame right-click followed immediately by quit before scheduled task runs
        val captureListener = CaptureAndPlaceListener(h.plugin, h.carryManager, h.headItemFactory)
        val frameId = UUID.randomUUID()
        val frame = mock(ItemFrame::class.java)
        `when`(frame.uniqueId).thenReturn(frameId)
        `when`(frame.isValid).thenReturn(true)
        `when`(frame.isDead).thenReturn(false)
        `when`(frame.item).thenReturn(headItem)
        val mainHand = carrier.inventory.itemInMainHand
        `when`(h.headItemFactory.findSessionIdsInItem(mainHand)).thenReturn(setOf(session.sessionId))
        `when`(h.headItemFactory.findSessionIdsInItem(headItem)).thenReturn(setOf(session.sessionId))

        val interactEvent = mock(PlayerInteractEntityEvent::class.java)
        `when`(interactEvent.hand).thenReturn(EquipmentSlot.HAND)
        `when`(interactEvent.rightClicked).thenReturn(frame)
        `when`(interactEvent.player).thenReturn(carrier)
        captureListener.onInteractEntity(interactEvent)

        // Quit on same tick before scheduler task executes
        val droppedCount = h.carryManager.forceDropFromPlayer(carrier)
        assertEquals(0, droppedCount)
        val state = assertIs<HeadLocationState.InItemFrame>(session.locationState)
        assertEquals(frameId, state.frameUuid)
        verify(h.headItemFactory, never()).createReplacementHead(session, h.server)

        // Also test InventoryTrackListener click pending check when openInventory is already null on quit
        val victim2 = mockPlayer(UUID.randomUUID(), "Victim2", h.world)
        val headItem2 = mock(ItemStack::class.java)
        val session2 = captureHelper(h, carrier, victim2, headItem2)

        val chestBlock = mock(Block::class.java)
        `when`(chestBlock.location).thenReturn(Location(h.world, 30.0, 64.0, 30.0))
        val chestState = mock(Chest::class.java)
        `when`(chestState.block).thenReturn(chestBlock)
        val topInv = mock(Inventory::class.java)
        `when`(topInv.holder).thenReturn(chestState)
        `when`(topInv.size).thenReturn(27)
        `when`(topInv.getItem(1)).thenReturn(headItem2)
        `when`(h.headItemFactory.findSessionIdsInItem(headItem2)).thenReturn(setOf(session2.sessionId))

        val carrierInv = carrier.inventory
        val view = mock(InventoryView::class.java)
        `when`(view.topInventory).thenReturn(topInv)
        `when`(view.bottomInventory).thenReturn(carrierInv)

        val clickEvent = mock(InventoryClickEvent::class.java)
        `when`(clickEvent.view).thenReturn(view)
        `when`(clickEvent.whoClicked).thenReturn(carrier)
        `when`(clickEvent.currentItem).thenReturn(headItem2)
        `when`(clickEvent.click).thenReturn(ClickType.SHIFT_LEFT)

        val invListener = InventoryTrackListener(h.plugin, h.carryManager, h.headItemFactory, isEnderChest = { false })
        invListener.onInventoryClick(clickEvent)

        val droppedCount2 = h.carryManager.forceDropFromPlayer(carrier)
        assertEquals(0, droppedCount2)
        assertIs<HeadLocationState.InContainer>(session2.locationState)
        verify(h.headItemFactory, never()).createReplacementHead(session2, h.server)
    }

    @Test
    fun `issue 3 - onEntityRemove releases victim for destroyed ArmorStand and ItemFrame but ignores UNLOAD`() {
        val h = createHarness()
        val lifecycleListener = ItemLifecycleListener(h.plugin, h.carryManager, h.headItemFactory)
        val carrier = mockPlayer(UUID.randomUUID(), "Carrier", h.world)
        val victim1 = mockPlayer(UUID.randomUUID(), "Victim1", h.world, gameMode = GameMode.ADVENTURE)
        val head1 = mock(ItemStack::class.java)
        val s1 = captureHelper(h, carrier, victim1, head1)

        val standId = UUID.randomUUID()
        val stand = mock(ArmorStand::class.java)
        val equip = mock(EntityEquipment::class.java)
        val airItem = mock(ItemStack::class.java)
        `when`(airItem.type).thenReturn(Material.AIR)
        `when`(stand.uniqueId).thenReturn(standId)
        `when`(stand.location).thenReturn(Location(h.world, 5.0, 64.0, 5.0))
        `when`(stand.equipment).thenReturn(equip)
        `when`(equip.helmet).thenReturn(head1)
        `when`(equip.itemInMainHand).thenReturn(airItem)
        `when`(equip.itemInOffHand).thenReturn(airItem)
        `when`(h.headItemFactory.findSessionIdsInItem(head1)).thenReturn(setOf(s1.sessionId))
        h.carryManager.updateLocation(s1.sessionId, HeadLocationState.InEntityInventory(standId))

        // UNLOAD must not release
        val unloadEvent = mock(EntityRemoveEvent::class.java)
        `when`(unloadEvent.entity).thenReturn(stand)
        `when`(unloadEvent.cause).thenReturn(EntityRemoveEvent.Cause.UNLOAD)
        lifecycleListener.onEntityRemove(unloadEvent)
        assertNotNull(h.carryManager.getSession(s1.sessionId))

        // DEATH must release safely
        val deathEvent = mock(EntityRemoveEvent::class.java)
        `when`(deathEvent.entity).thenReturn(stand)
        `when`(deathEvent.cause).thenReturn(EntityRemoveEvent.Cause.DEATH)
        lifecycleListener.onEntityRemove(deathEvent)
        assertNull(h.carryManager.getSession(s1.sessionId))
        verify(victim1).gameMode = GameMode.ADVENTURE

        // ItemFrame OUT_OF_WORLD must release safely
        val victim2 = mockPlayer(UUID.randomUUID(), "Victim2", h.world, gameMode = GameMode.SURVIVAL)
        val head2 = mock(ItemStack::class.java)
        val s2 = captureHelper(h, carrier, victim2, head2)
        val frameId = UUID.randomUUID()
        val frame = mock(ItemFrame::class.java)
        `when`(frame.uniqueId).thenReturn(frameId)
        `when`(frame.location).thenReturn(Location(h.world, 8.0, 64.0, 8.0))
        `when`(frame.item).thenReturn(head2)
        `when`(h.headItemFactory.findSessionIdsInItem(head2)).thenReturn(setOf(s2.sessionId))
        h.carryManager.updateLocation(s2.sessionId, HeadLocationState.InItemFrame(frameId))

        val voidEvent = mock(EntityRemoveEvent::class.java)
        `when`(voidEvent.entity).thenReturn(frame)
        `when`(voidEvent.cause).thenReturn(EntityRemoveEvent.Cause.OUT_OF_WORLD)
        lifecycleListener.onEntityRemove(voidEvent)
        assertNull(h.carryManager.getSession(s2.sessionId))
        verify(victim2).gameMode = GameMode.SURVIVAL
    }

    @Test
    fun `issue 3 - tickSync releases victim when placed block disappears or dropped item times out`() {
        val h = createHarness(missingTargetTimeoutChecks = 3)
        val carrier = mockPlayer(UUID.randomUUID(), "Carrier", h.world)
        val victim1 = mockPlayer(UUID.randomUUID(), "Victim1", h.world)
        val head1 = mock(ItemStack::class.java)
        val s1 = captureHelper(h, carrier, victim1, head1)

        // PlacedBlock whose chunk is loaded and block became AIR
        val pos = BlockPos(h.world.uid, 16, 64, 32)
        h.carryManager.updateLocation(s1.sessionId, HeadLocationState.PlacedBlock(pos, 0f))
        `when`(h.world.isChunkLoaded(1, 2)).thenReturn(true)
        val airBlock = mock(Block::class.java)
        `when`(airBlock.type).thenReturn(Material.AIR)
        `when`(h.world.getBlockAt(16, 64, 32)).thenReturn(airBlock)

        h.carryManager.tickSync()
        assertNull(h.carryManager.getSession(s1.sessionId))
        verify(victim1).gameMode = GameMode.SURVIVAL

        // Dropped item missing for missingTargetTimeoutChecks releases victim and unpins chunk ticket
        val victim2 = mockPlayer(UUID.randomUUID(), "Victim2", h.world)
        val head2 = mock(ItemStack::class.java)
        val s2 = captureHelper(h, carrier, victim2, head2)
        val missingItemId = UUID.randomUUID()
        val dropPos = BlockPos(h.world.uid, 32, 64, -16)
        h.carryManager.updateLocation(s2.sessionId, HeadLocationState.Dropped(missingItemId, dropPos))
        assertEquals(1, h.chunkTicketManager.pinnedChunkCount())
        `when`(h.server.getEntity(missingItemId)).thenReturn(null)

        h.carryManager.tickSync()
        h.carryManager.tickSync()
        assertNotNull(h.carryManager.getSession(s2.sessionId))

        h.carryManager.tickSync()
        assertNull(h.carryManager.getSession(s2.sessionId))
        assertEquals(0, h.chunkTicketManager.pinnedChunkCount())
        verify(h.world).removePluginChunkTicket(2, -1, h.plugin)
    }

    @Test
    fun `issue 4 - destructive handlers run at MONITOR and onInteractBlock requires use permission`() {
        val monitorMethods =
            listOf(
                "onInteractBlockRelease",
                "onBlockBreak",
                "onHangingBreakByEntity",
                "onCreativeEntityDamage",
                "onBlockDropItem",
                "onBlockFromTo",
                "onPistonExtend",
                "onPistonRetract",
                "onBlockExplode",
                "onEntityExplode",
            )
        for (methodName in monitorMethods) {
            val method =
                CaptureAndPlaceListener::class.java.declaredMethods.firstOrNull { it.name == methodName }
            assertNotNull(method, "Method $methodName should exist")
            val ann = method.getAnnotation(EventHandler::class.java)
            assertNotNull(ann, "Method $methodName should have @EventHandler")
            assertEquals(EventPriority.MONITOR, ann.priority, "$methodName must use MONITOR priority")
            assertTrue(ann.ignoreCancelled, "$methodName must set ignoreCancelled = true")
        }

        // Permission check on sneak + right-click placed head
        val h = createHarness()
        val listener = CaptureAndPlaceListener(h.plugin, h.carryManager, h.headItemFactory)
        val carrier = mockPlayer(UUID.randomUUID(), "Carrier", h.world)
        val victim = mockPlayer(UUID.randomUUID(), "Victim", h.world)
        val headItem = mock(ItemStack::class.java)
        val session = captureHelper(h, carrier, victim, headItem)

        val headLoc = Location(h.world, 12.0, 64.0, 12.0)
        val headBlock = mock(Block::class.java)
        `when`(headBlock.location).thenReturn(headLoc)
        `when`(headBlock.type).thenReturn(Material.PLAYER_HEAD)
        `when`(h.world.getBlockAt(12, 64, 12)).thenReturn(headBlock)
        h.carryManager.updateLocation(session.sessionId, HeadLocationState.PlacedBlock(BlockPos.from(headLoc), 0f))

        val noPermPlayer = mockPlayer(UUID.randomUUID(), "NoPerm", h.world, sneaking = true, hasUsePerm = false)
        val deniedEvent = mock(PlayerInteractEvent::class.java)
        `when`(deniedEvent.action).thenReturn(Action.RIGHT_CLICK_BLOCK)
        `when`(deniedEvent.hand).thenReturn(EquipmentSlot.HAND)
        `when`(deniedEvent.clickedBlock).thenReturn(headBlock)
        `when`(deniedEvent.player).thenReturn(noPermPlayer)

        listener.onInteractBlock(deniedEvent)
        verify(deniedEvent).isCancelled = true
        assertNotNull(h.carryManager.getSession(session.sessionId))
        verify(headBlock, never()).type = Material.AIR

        // Permitted player releases on MONITOR
        val allowedEvent = mock(PlayerInteractEvent::class.java)
        `when`(allowedEvent.action).thenReturn(Action.RIGHT_CLICK_BLOCK)
        `when`(allowedEvent.hand).thenReturn(EquipmentSlot.HAND)
        `when`(allowedEvent.clickedBlock).thenReturn(headBlock)
        `when`(allowedEvent.player).thenReturn(carrier)

        listener.onInteractBlock(allowedEvent)
        verify(allowedEvent, never()).isCancelled = true
        listener.onInteractBlockRelease(allowedEvent)
        assertNull(h.carryManager.getSession(session.sessionId))
        verify(headBlock).type = Material.AIR
    }
}
