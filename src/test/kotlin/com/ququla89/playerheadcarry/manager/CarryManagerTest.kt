package com.ququla89.playerheadcarry.manager

import com.destroystokyo.paper.profile.PlayerProfile
import com.ququla89.playerheadcarry.item.HeadItemFactory
import com.ququla89.playerheadcarry.listener.CaptureAndPlaceListener
import com.ququla89.playerheadcarry.listener.InventoryTrackListener
import com.ququla89.playerheadcarry.model.BlockPos
import com.ququla89.playerheadcarry.model.HeadLocationState
import com.ququla89.playerheadcarry.storage.SessionStore
import io.papermc.paper.event.player.PlayerPickBlockEvent
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.Allay
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.PrepareItemCraftEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.CraftingInventory
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.plugin.Plugin
import org.mockito.Mockito
import org.mockito.Mockito.inOrder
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

class CarryManagerTest {
    private data class Harness(
        val plugin: Plugin,
        val server: Server,
        val world: World,
        val headItemFactory: HeadItemFactory,
        val chunkTicketManager: ChunkTicketManager,
        val cameraAnchorManager: CameraAnchorManager,
        val sessionStore: SessionStore,
        val carryManager: CarryManager,
        val soundCounter: SoundCounter,
    )

    private class SoundCounter(var captureCalls: Int = 0, var releaseCalls: Int = 0)

    private fun <T> eqNonNull(value: T): T {
        Mockito.eq(value)
        return value
    }

    private fun anyUuid(): UUID {
        Mockito.any(UUID::class.java)
        return UUID(0L, 0L)
    }

    private fun anyStringVal(): String {
        Mockito.any(String::class.java)
        return ""
    }

    private fun anyProfile(fallback: PlayerProfile): PlayerProfile {
        Mockito.any(PlayerProfile::class.java)
        return fallback
    }

    private fun createHarness(): Harness {
        val plugin = mock(Plugin::class.java)
        val server = mock(Server::class.java)
        val worldUuid = UUID.randomUUID()
        val world = mock(World::class.java)
        `when`(plugin.server).thenReturn(server)
        `when`(world.uid).thenReturn(worldUuid)
        `when`(world.pvp).thenReturn(true)
        `when`(server.getWorld(worldUuid)).thenReturn(world)

        val headItemFactory = mock(HeadItemFactory::class.java)
        val chunkTicketManager = ChunkTicketManager(plugin)
        val cameraAnchorManager = mock(CameraAnchorManager::class.java)
        val sessionStore = mock(SessionStore::class.java)
        val soundCounter = SoundCounter()

        val carryManager =
            CarryManager(
                plugin = plugin,
                server = server,
                headItemFactory = headItemFactory,
                chunkTicketManager = chunkTicketManager,
                cameraAnchorManager = cameraAnchorManager,
                sessionStore = sessionStore,
                scheduleLater = { _, task -> task.run() },
                onCaptureSound = { _, _ -> soundCounter.captureCalls++ },
                onReleaseSound = { _, _ -> soundCounter.releaseCalls++ },
            )
        return Harness(
            plugin = plugin,
            server = server,
            world = world,
            headItemFactory = headItemFactory,
            chunkTicketManager = chunkTicketManager,
            cameraAnchorManager = cameraAnchorManager,
            sessionStore = sessionStore,
            carryManager = carryManager,
            soundCounter = soundCounter,
        )
    }

    private fun mockPlayer(
        uuid: UUID,
        name: String,
        world: World,
        sneaking: Boolean = true,
        mainHandAir: Boolean = true,
        offHandAir: Boolean = true,
        hasUsePerm: Boolean = true,
        gameMode: GameMode = GameMode.SURVIVAL,
    ): Player {
        val player = mock(Player::class.java)
        val inv = mock(PlayerInventory::class.java)
        val mainItem = mock(ItemStack::class.java)
        val offItem = mock(ItemStack::class.java)
        val mainType = if (mainHandAir) Material.AIR else Material.STONE
        val offType = if (offHandAir) Material.AIR else Material.SHIELD
        val profile = mock(PlayerProfile::class.java)

        `when`(mainItem.type).thenReturn(mainType)
        `when`(offItem.type).thenReturn(offType)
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

    @Test
    fun `capture guards reject invalid states and accept sneak empty hands`() {
        val h = createHarness()
        val carrierId = UUID.randomUUID()
        val victimId = UUID.randomUUID()

        val carrierNotSneaking = mockPlayer(carrierId, "Carrier", h.world, sneaking = false)
        val victim = mockPlayer(victimId, "Victim", h.world)
        `when`(h.server.getPlayer(carrierId)).thenReturn(carrierNotSneaking)
        `when`(h.server.getPlayer(victimId)).thenReturn(victim)

        // 自己捕獲不可
        assertIs<CaptureResult.Ignored>(h.carryManager.capturePlayer(victim, victim))
        // 非スニーク不可
        assertIs<CaptureResult.Ignored>(h.carryManager.capturePlayer(carrierNotSneaking, victim))
        // メインハンド非空不可
        val carrierMainFull = mockPlayer(carrierId, "Carrier", h.world, sneaking = true, mainHandAir = false)
        assertIs<CaptureResult.Ignored>(h.carryManager.capturePlayer(carrierMainFull, victim))
        // オフハンド非空不可
        val carrierOffFull = mockPlayer(carrierId, "Carrier", h.world, sneaking = true, offHandAir = false)
        assertIs<CaptureResult.Ignored>(h.carryManager.capturePlayer(carrierOffFull, victim))
        // 権限なし拒否
        val carrierNoPerm = mockPlayer(carrierId, "Carrier", h.world, sneaking = true, hasUsePerm = false)
        assertIs<CaptureResult.Rejected>(h.carryManager.capturePlayer(carrierNoPerm, victim))

        // 正常捕獲
        val carrier = mockPlayer(carrierId, "Carrier", h.world, sneaking = true)
        val createdHead = mock(ItemStack::class.java)
        val victimProfile = victim.playerProfile
        `when`(
            h.headItemFactory.createHeadItem(
                eqNonNull(victimProfile),
                eqNonNull(victimId),
                eqNonNull("Victim"),
                anyUuid(),
            ),
        ).thenReturn(createdHead)
        `when`(h.server.getPlayer(carrierId)).thenReturn(carrier)

        val result = h.carryManager.capturePlayer(carrier, victim)
        assertIs<CaptureResult.Success>(result)
        verify(carrier.inventory).setItemInMainHand(createdHead)
        verify(victim).gameMode = GameMode.SPECTATOR
        verify(victim).spectatorTarget = carrier
    }

    @Test
    fun `ender chest click and drag with tracked head are cancelled`() {
        val h = createHarness()
        val topInv = mock(Inventory::class.java)
        val bottomInv = mock(PlayerInventory::class.java)
        val listener =
            InventoryTrackListener(
                plugin = h.plugin,
                carryManager = h.carryManager,
                headItemFactory = h.headItemFactory,
                isEnderChest = { it === topInv },
            )
        val trackedId = UUID.randomUUID()

        val view = mock(InventoryView::class.java)
        `when`(topInv.size).thenReturn(27)
        `when`(view.topInventory).thenReturn(topInv)
        `when`(view.bottomInventory).thenReturn(bottomInv)

        val player = mockPlayer(UUID.randomUUID(), "Carrier", h.world)
        val headItem = mock(ItemStack::class.java)
        `when`(h.headItemFactory.findSessionIdsInItem(headItem)).thenReturn(setOf(trackedId))

        // Shift-click bottom -> ender chest
        val clickEvent = mock(InventoryClickEvent::class.java)
        `when`(clickEvent.view).thenReturn(view)
        `when`(clickEvent.whoClicked).thenReturn(player)
        `when`(clickEvent.clickedInventory).thenReturn(bottomInv)
        `when`(clickEvent.isShiftClick).thenReturn(true)
        `when`(clickEvent.currentItem).thenReturn(headItem)
        `when`(clickEvent.click).thenReturn(ClickType.SHIFT_LEFT)
        listener.onInventoryClick(clickEvent)
        verify(clickEvent).isCancelled = true

        // Drag into ender chest top slots
        val dragEvent = mock(InventoryDragEvent::class.java)
        `when`(dragEvent.view).thenReturn(view)
        `when`(dragEvent.whoClicked).thenReturn(player)
        `when`(dragEvent.oldCursor).thenReturn(headItem)
        `when`(dragEvent.newItems).thenReturn(mapOf(2 to headItem))
        `when`(dragEvent.rawSlots).thenReturn(setOf(2))
        listener.onInventoryDrag(dragEvent)
        verify(dragEvent).isCancelled = true
    }

    @Test
    fun `carrier logout force drops tracked head and pins chunk ticket`() {
        val h = createHarness()
        val carrierId = UUID.randomUUID()
        val victimId = UUID.randomUUID()
        val carrier = mockPlayer(carrierId, "Carrier", h.world)
        val victim = mockPlayer(victimId, "Victim", h.world)
        `when`(h.server.getPlayer(carrierId)).thenReturn(carrier)
        `when`(h.server.getPlayer(victimId)).thenReturn(victim)

        val createdHead = mock(ItemStack::class.java)
        val victimProfile = victim.playerProfile
        `when`(
            h.headItemFactory.createHeadItem(
                eqNonNull(victimProfile),
                eqNonNull(victimId),
                eqNonNull("Victim"),
                anyUuid(),
            ),
        ).thenReturn(createdHead)

        val capture = h.carryManager.capturePlayer(carrier, victim) as CaptureResult.Success
        val sessionId = capture.session.sessionId

        val droppedEntityId = UUID.randomUUID()
        val droppedItemEntity = mock(Item::class.java)
        val dropLoc = Location(h.world, 33.0, 64.0, -17.0)
        `when`(droppedItemEntity.uniqueId).thenReturn(droppedEntityId)
        `when`(droppedItemEntity.location).thenReturn(dropLoc)
        `when`(droppedItemEntity.world).thenReturn(h.world)
        `when`(droppedItemEntity.isValid).thenReturn(true)
        `when`(droppedItemEntity.isDead).thenReturn(false)

        val carrierInv = carrier.inventory
        val carrierLoc = carrier.location
        `when`(
            h.headItemFactory.extractAndRemoveHeadsFromInventory(carrierInv, setOf(sessionId)),
        ).thenReturn(listOf(sessionId to createdHead))
        `when`(h.world.dropItemNaturally(carrierLoc, createdHead)).thenReturn(droppedItemEntity)
        `when`(h.server.getEntity(droppedEntityId)).thenReturn(droppedItemEntity)

        val droppedCount = h.carryManager.forceDropFromPlayer(carrier)
        assertEquals(1, droppedCount)

        val session = h.carryManager.getSession(sessionId)
        assertNotNull(session)
        assertIs<HeadLocationState.Dropped>(session.locationState)
        assertEquals(1, h.chunkTicketManager.pinnedChunkCount())
        verify(h.world).addPluginChunkTicket(2, -2, h.plugin)
    }

    @Test
    fun `online victim death restores previous gamemode before killing`() {
        val h = createHarness()
        val carrierId = UUID.randomUUID()
        val victimId = UUID.randomUUID()
        val carrier = mockPlayer(carrierId, "Carrier", h.world)
        val victim = mockPlayer(victimId, "Victim", h.world, gameMode = GameMode.ADVENTURE)
        `when`(h.server.getPlayer(carrierId)).thenReturn(carrier)
        `when`(h.server.getPlayer(victimId)).thenReturn(victim)

        val headItem = mock(ItemStack::class.java)
        val victimProfile = victim.playerProfile
        `when`(
            h.headItemFactory.createHeadItem(
                eqNonNull(victimProfile),
                eqNonNull(victimId),
                eqNonNull("Victim"),
                anyUuid(),
            ),
        ).thenReturn(headItem)

        val capture = h.carryManager.capturePlayer(carrier, victim) as CaptureResult.Success
        val sessionId = capture.session.sessionId
        `when`(victim.spectatorTarget).thenReturn(carrier)

        h.carryManager.killVictim(sessionId, "溶岩で消滅")

        val order = inOrder(victim)
        order.verify(victim).spectatorTarget = null
        order.verify(victim).gameMode = GameMode.ADVENTURE
        order.verify(victim).health = 0.0
        assertNull(h.carryManager.getSession(sessionId))
    }

    @Test
    fun `offline victim death and release execute on rejoin`() {
        val h = createHarness()
        val carrierId = UUID.randomUUID()
        val victim1Id = UUID.randomUUID()
        val victim2Id = UUID.randomUUID()
        val carrier = mockPlayer(carrierId, "Carrier", h.world)
        val victim1 = mockPlayer(victim1Id, "Victim1", h.world, gameMode = GameMode.SURVIVAL)
        val victim2 = mockPlayer(victim2Id, "Victim2", h.world, gameMode = GameMode.ADVENTURE)
        `when`(h.server.getPlayer(carrierId)).thenReturn(carrier)
        `when`(h.server.getPlayer(victim1Id)).thenReturn(victim1)
        `when`(h.server.getPlayer(victim2Id)).thenReturn(victim2)

        val headItem = mock(ItemStack::class.java)
        val fallbackProfile = victim1.playerProfile
        `when`(
            h.headItemFactory.createHeadItem(
                anyProfile(fallbackProfile),
                anyUuid(),
                anyStringVal(),
                anyUuid(),
            ),
        ).thenReturn(headItem)

        val s1 = (h.carryManager.capturePlayer(carrier, victim1) as CaptureResult.Success).session
        val s2 = (h.carryManager.capturePlayer(carrier, victim2) as CaptureResult.Success).session

        // 両方オフラインになった状態で死亡と解放を発生させる
        `when`(h.server.getPlayer(victim1Id)).thenReturn(null)
        `when`(h.server.getPlayer(victim2Id)).thenReturn(null)

        h.carryManager.killVictim(s1.sessionId, "ロスト")
        val releaseLoc = Location(h.world, 100.5, 70.0, 200.5)
        h.carryManager.releasePlayer(s2.sessionId, releaseLoc)

        assertTrue(s1.pendingDeath)
        assertNotNull(s2.pendingReleaseLocation)
        verify(victim1, never()).health = 0.0

        // 再ログイン
        `when`(h.server.getPlayer(victim1Id)).thenReturn(victim1)
        `when`(h.server.getPlayer(victim2Id)).thenReturn(victim2)

        h.carryManager.handlePlayerJoin(victim1)
        verify(victim1).gameMode = GameMode.SURVIVAL
        verify(victim1).health = 0.0
        assertNull(h.carryManager.getSession(s1.sessionId))

        h.carryManager.handlePlayerJoin(victim2)
        verify(victim2).gameMode = GameMode.ADVENTURE
        verify(victim2).teleport(releaseLoc)
        assertNull(h.carryManager.getSession(s2.sessionId))
    }

    @Test
    fun `blockPos camera location sits one block above placed head while container stays centered`() {
        val h = createHarness()
        val pos = BlockPos(h.world.uid, 10, 64, -5)

        val headCam = pos.toHeadCameraLocation(h.world, 90f)
        assertEquals(10.5, headCam.x)
        assertEquals(65.35, headCam.y)
        assertEquals(-4.5, headCam.z)
        assertEquals(90f, headCam.yaw)

        val containerCam = pos.toCenterLocation(h.world)
        assertEquals(10.5, containerCam.x)
        assertEquals(64.5, containerCam.y)
        assertEquals(-4.5, containerCam.z)
    }

    @Test
    fun `capture leaves vehicle wakes sleeping victim and plays capture and release sounds`() {
        val h = createHarness()
        val carrierId = UUID.randomUUID()
        val victimId = UUID.randomUUID()
        val carrier = mockPlayer(carrierId, "Carrier", h.world)
        val victim = mockPlayer(victimId, "Victim", h.world)
        `when`(victim.isInsideVehicle).thenReturn(true)
        `when`(victim.isSleeping).thenReturn(true)
        `when`(h.server.getPlayer(carrierId)).thenReturn(carrier)
        `when`(h.server.getPlayer(victimId)).thenReturn(victim)

        val headItem = mock(ItemStack::class.java)
        val profile = victim.playerProfile
        `when`(
            h.headItemFactory.createHeadItem(eqNonNull(profile), eqNonNull(victimId), eqNonNull("Victim"), anyUuid()),
        ).thenReturn(headItem)

        val result = h.carryManager.capturePlayer(carrier, victim) as CaptureResult.Success
        verify(victim).leaveVehicle()
        verify(victim).wakeup(false)
        assertEquals(1, h.soundCounter.captureCalls)
        assertEquals(0, h.soundCounter.releaseCalls)

        val releaseLoc = Location(h.world, 12.5, 64.0, 12.5)
        h.carryManager.releasePlayer(result.session.sessionId, releaseLoc)
        assertEquals(1, h.soundCounter.releaseCalls)
    }

    @Test
    fun `verifyHeldItemPresence kills victim after two consecutive missing checks and resets when present`() {
        val h = createHarness()
        val carrierId = UUID.randomUUID()
        val victimId = UUID.randomUUID()
        val carrier = mockPlayer(carrierId, "Carrier", h.world)
        val victim = mockPlayer(victimId, "Victim", h.world)
        `when`(h.server.getPlayer(carrierId)).thenReturn(carrier)
        `when`(h.server.getPlayer(victimId)).thenReturn(victim)

        val headItem = mock(ItemStack::class.java)
        val profile = victim.playerProfile
        `when`(
            h.headItemFactory.createHeadItem(eqNonNull(profile), eqNonNull(victimId), eqNonNull("Victim"), anyUuid()),
        ).thenReturn(headItem)

        val session = (h.carryManager.capturePlayer(carrier, victim) as CaptureResult.Success).session
        val carrierInv = carrier.inventory

        // 1回目: 不在だがまだ死亡しない
        `when`(h.headItemFactory.containsSessionInInventory(carrierInv, null, session.sessionId)).thenReturn(false)
        assertTrue(h.carryManager.verifyHeldItemPresence(session, 1))
        assertEquals(1, session.missingInventoryTicks)
        verify(victim, never()).health = 0.0

        // 見つかったらリセットされる
        `when`(h.headItemFactory.containsSessionInInventory(carrierInv, null, session.sessionId)).thenReturn(true)
        assertTrue(h.carryManager.verifyHeldItemPresence(session, 1))
        assertEquals(0, session.missingInventoryTicks)

        // 2回連続不在で死亡扱いになる
        `when`(h.headItemFactory.containsSessionInInventory(carrierInv, null, session.sessionId)).thenReturn(false)
        assertTrue(h.carryManager.verifyHeldItemPresence(session, 1))
        val aliveAfterSecond = h.carryManager.verifyHeldItemPresence(session, 1)
        assertTrue(!aliveAfterSecond)
        verify(victim).health = 0.0
        assertNull(h.carryManager.getSession(session.sessionId))
    }

    @Test
    fun `allay interaction is cancelled when holding tracked head`() {
        val h = createHarness()
        val listener = CaptureAndPlaceListener(h.plugin, h.carryManager, h.headItemFactory)
        val player = mockPlayer(UUID.randomUUID(), "Carrier", h.world)
        val mainHand = player.inventory.itemInMainHand
        `when`(h.headItemFactory.findSessionIdsInItem(mainHand)).thenReturn(setOf(UUID.randomUUID()))

        val allay = mock(Allay::class.java)
        val event = mock(PlayerInteractEntityEvent::class.java)
        `when`(event.hand).thenReturn(EquipmentSlot.HAND)
        `when`(event.rightClicked).thenReturn(allay)
        `when`(event.player).thenReturn(player)

        listener.onInteractEntity(event)
        verify(event).isCancelled = true
    }

    @Test
    fun `crafting and pick block with tracked head are blocked`() {
        val h = createHarness()
        val listener = InventoryTrackListener(h.plugin, h.carryManager, h.headItemFactory)
        val trackedId = UUID.randomUUID()

        val headItem = mock(ItemStack::class.java)
        `when`(h.headItemFactory.extractSessionId(headItem)).thenReturn(trackedId)

        val craftInv = mock(CraftingInventory::class.java)
        `when`(craftInv.matrix).thenReturn(arrayOf(headItem, null))
        val craftEvent = mock(PrepareItemCraftEvent::class.java)
        `when`(craftEvent.inventory).thenReturn(craftInv)
        listener.onPrepareItemCraft(craftEvent)
        verify(craftInv).result = null

        val carrierId = UUID.randomUUID()
        val victimId = UUID.randomUUID()
        val carrier = mockPlayer(carrierId, "Carrier", h.world)
        val victim = mockPlayer(victimId, "Victim", h.world)
        `when`(h.server.getPlayer(carrierId)).thenReturn(carrier)
        `when`(h.server.getPlayer(victimId)).thenReturn(victim)
        val profile = victim.playerProfile
        `when`(
            h.headItemFactory.createHeadItem(eqNonNull(profile), eqNonNull(victimId), eqNonNull("Victim"), anyUuid()),
        ).thenReturn(headItem)
        val session = (h.carryManager.capturePlayer(carrier, victim) as CaptureResult.Success).session

        val blockLoc = Location(h.world, 20.0, 64.0, 20.0)
        val block = mock(Block::class.java)
        `when`(block.location).thenReturn(blockLoc)
        h.carryManager.updateLocation(session.sessionId, HeadLocationState.PlacedBlock(BlockPos.from(blockLoc), 0f))

        val pickEvent = mock(PlayerPickBlockEvent::class.java)
        `when`(pickEvent.block).thenReturn(block)
        listener.onPickBlock(pickEvent)
        verify(pickEvent).isCancelled = true
    }
}
