package com.ququla89.playerheadcarry.manager

import com.destroystokyo.paper.profile.PlayerProfile
import com.ququla89.playerheadcarry.item.HeadItemFactory
import com.ququla89.playerheadcarry.listener.SessionLifecycleListener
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
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.plugin.Plugin
import org.mockito.Mockito
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuditMediumFixesTest {
    private data class Harness(
        val plugin: Plugin,
        val server: Server,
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

    private fun createHarness(pvp: Boolean = true): Harness {
        val plugin = mock(Plugin::class.java)
        val server = mock(Server::class.java)
        val worldUuid = UUID.randomUUID()
        val world = mock(World::class.java)
        `when`(plugin.server).thenReturn(server)
        `when`(world.uid).thenReturn(worldUuid)
        `when`(world.pvp).thenReturn(pvp)
        `when`(server.getWorld(worldUuid)).thenReturn(world)
        `when`(server.worlds).thenReturn(listOf(world))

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
                scheduleLater = { _, task -> task.run() },
                onCaptureSound = { _, _ -> },
                onReleaseSound = { _, _ -> },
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
        )
    }

    private fun mockPlayer(
        uuid: UUID,
        name: String,
        world: World,
        sneaking: Boolean = true,
        hasUsePerm: Boolean = true,
        exempt: Boolean = false,
        invulnerable: Boolean = false,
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
        `when`(player.hasPermission("playerheadcarry.exempt")).thenReturn(exempt)
        `when`(player.isInvulnerable).thenReturn(invulnerable)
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
    fun `issue 1 - capturePlayer rejects creative, spectator, invulnerable, exempt, and non-pvp world`() {
        val h = createHarness(pvp = true)
        val carrier = mockPlayer(UUID.randomUUID(), "Carrier", h.world)

        val creativeVictim = mockPlayer(UUID.randomUUID(), "Creative", h.world, gameMode = GameMode.CREATIVE)
        assertIs<CaptureResult.Rejected>(h.carryManager.capturePlayer(carrier, creativeVictim))

        val spectatorVictim = mockPlayer(UUID.randomUUID(), "Spectator", h.world, gameMode = GameMode.SPECTATOR)
        assertIs<CaptureResult.Rejected>(h.carryManager.capturePlayer(carrier, spectatorVictim))

        val invulnerableVictim = mockPlayer(UUID.randomUUID(), "Invuln", h.world, invulnerable = true)
        assertIs<CaptureResult.Rejected>(h.carryManager.capturePlayer(carrier, invulnerableVictim))

        val exemptVictim = mockPlayer(UUID.randomUUID(), "Exempt", h.world, exempt = true)
        assertIs<CaptureResult.Rejected>(h.carryManager.capturePlayer(carrier, exemptVictim))

        val nonPvpHarness = createHarness(pvp = false)
        val nonPvpCarrier = mockPlayer(UUID.randomUUID(), "CarrierNoPvp", nonPvpHarness.world)
        val nonPvpVictim = mockPlayer(UUID.randomUUID(), "VictimNoPvp", nonPvpHarness.world)
        assertIs<CaptureResult.Rejected>(nonPvpHarness.carryManager.capturePlayer(nonPvpCarrier, nonPvpVictim))

        // plugin.yml defines playerheadcarry.exempt
        val pluginYml =
            AuditMediumFixesTest::class.java.classLoader
                .getResourceAsStream("plugin.yml")
                ?.bufferedReader()
                ?.use { it.readText() }
        assertNotNull(pluginYml)
        assertTrue(pluginYml.contains("playerheadcarry.exempt:"))
    }

    @Test
    fun `issue 2 - external victim death releases session, restores mode, and prevents re-lock or double death`() {
        val h = createHarness()
        val listener = SessionLifecycleListener(h.carryManager)

        val deathMethod =
            SessionLifecycleListener::class.java.getMethod("onPlayerDeath", PlayerDeathEvent::class.java)
        val ann = deathMethod.getAnnotation(EventHandler::class.java)
        assertNotNull(ann)
        assertEquals(EventPriority.MONITOR, ann.priority)
        assertTrue(ann.ignoreCancelled)

        val carrier = mockPlayer(UUID.randomUUID(), "Carrier", h.world)
        val victim = mockPlayer(UUID.randomUUID(), "Victim", h.world, gameMode = GameMode.ADVENTURE)
        val headItem = mock(ItemStack::class.java)
        val session = captureHelper(h, carrier, victim, headItem)
        `when`(victim.spectatorTarget).thenReturn(carrier)

        // Placed head block + anchor + chunk ticket cleanup on external death
        val placedPos = BlockPos(h.world.uid, 16, 64, 32)
        val placedBlock = mock(Block::class.java)
        `when`(placedBlock.type).thenReturn(Material.PLAYER_HEAD)
        `when`(h.world.getBlockAt(16, 64, 32)).thenReturn(placedBlock)
        h.carryManager.updateLocation(session.sessionId, HeadLocationState.PlacedBlock(placedPos, 0f))

        val deathEvent = mock(PlayerDeathEvent::class.java)
        `when`(deathEvent.player).thenReturn(victim)
        listener.onPlayerDeath(deathEvent)

        assertNull(h.carryManager.getSession(session.sessionId))
        assertNull(h.carryManager.getSessionByVictim(victim.uniqueId))
        assertNull(h.carryManager.getSessionByPlacedBlock(placedPos))
        verify(placedBlock).type = Material.AIR
        verify(victim).spectatorTarget = null
        verify(victim).gameMode = GameMode.ADVENTURE
        verify(victim, never()).health = 0.0

        // Subsequent tickSync must not re-lock victim and killVictim must not double-kill
        h.carryManager.tickSync()
        assertFalse(h.carryManager.killVictim(session.sessionId, "late despawn"))
        verify(victim, never()).health = 0.0
    }

    @Test
    fun `issue 2 - internal transition death is ignored by onPlayerDeath and carrier death keeps victim session`() {
        val h = createHarness()
        val listener = SessionLifecycleListener(h.carryManager)
        val carrier = mockPlayer(UUID.randomUUID(), "Carrier", h.world)
        val victim = mockPlayer(UUID.randomUUID(), "Victim", h.world, gameMode = GameMode.SURVIVAL)
        val headItem = mock(ItemStack::class.java)
        val session = captureHelper(h, carrier, victim, headItem)

        // Carrier dying must NOT cancel the victim's carry session
        val carrierDeathEvent = mock(PlayerDeathEvent::class.java)
        `when`(carrierDeathEvent.player).thenReturn(carrier)
        listener.onPlayerDeath(carrierDeathEvent)
        assertNotNull(h.carryManager.getSession(session.sessionId))

        // During killVictim -> applyDeathToOnlinePlayer (health = 0.0), PlayerDeathEvent fires synchronously
        // while isInternalTransition(victim) is true; handleVictimDeath must ignore it.
        var handleReturnedDuringInternal: Boolean? = null
        doAnswer {
            handleReturnedDuringInternal = h.carryManager.handleVictimDeath(victim)
            null
        }.`when`(victim).health = 0.0

        assertTrue(h.carryManager.killVictim(session.sessionId, "溶岩で消滅"))
        assertEquals(false, handleReturnedDuringInternal)
        assertNull(h.carryManager.getSession(session.sessionId))
    }
}
