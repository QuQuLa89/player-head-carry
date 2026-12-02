package com.ququla89.playerheadcarry.manager

import com.ququla89.playerheadcarry.model.ChunkKey
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.plugin.Plugin
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChunkTicketManagerTest {
    @Test
    fun `multiple sessions share single chunk ticket until last session unpins`() {
        val plugin = mock(Plugin::class.java)
        val server = mock(Server::class.java)
        `when`(plugin.server).thenReturn(server)

        val worldUuid = UUID.randomUUID()
        val world = mock(World::class.java)
        `when`(world.uid).thenReturn(worldUuid)
        `when`(server.getWorld(worldUuid)).thenReturn(world)

        val manager = ChunkTicketManager(plugin)
        val s1 = UUID.randomUUID()
        val s2 = UUID.randomUUID()

        manager.pin(s1, world, 3, -5)
        manager.pin(s2, world, 3, -5)

        verify(world, times(1)).addPluginChunkTicket(3, -5, plugin)
        assertEquals(1, manager.pinnedChunkCount())
        assertEquals(ChunkKey(worldUuid, 3, -5), manager.pinnedChunkFor(s1))

        manager.unpin(s1)
        verify(world, never()).removePluginChunkTicket(3, -5, plugin)
        assertEquals(1, manager.pinnedChunkCount())
        assertNull(manager.pinnedChunkFor(s1))

        manager.unpin(s2)
        verify(world, times(1)).removePluginChunkTicket(3, -5, plugin)
        assertEquals(0, manager.pinnedChunkCount())
    }

    @Test
    fun `moving session to another chunk releases old ticket and pins new chunk`() {
        val plugin = mock(Plugin::class.java)
        val server = mock(Server::class.java)
        `when`(plugin.server).thenReturn(server)

        val worldUuid = UUID.randomUUID()
        val world = mock(World::class.java)
        `when`(world.uid).thenReturn(worldUuid)
        `when`(server.getWorld(worldUuid)).thenReturn(world)

        val manager = ChunkTicketManager(plugin)
        val s1 = UUID.randomUUID()

        manager.pin(s1, world, 1, 1)
        manager.pin(s1, world, 2, 1)

        verify(world, times(1)).addPluginChunkTicket(1, 1, plugin)
        verify(world, times(1)).removePluginChunkTicket(1, 1, plugin)
        verify(world, times(1)).addPluginChunkTicket(2, 1, plugin)
        assertEquals(ChunkKey(worldUuid, 2, 1), manager.pinnedChunkFor(s1))

        manager.unpinAll()
        verify(world, times(1)).removePluginChunkTicket(2, 1, plugin)
        assertEquals(0, manager.pinnedChunkCount())
    }
}
