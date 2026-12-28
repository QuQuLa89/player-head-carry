package com.ququla89.playerheadcarry.manager

import com.ququla89.playerheadcarry.item.HeadItemFactory
import com.ququla89.playerheadcarry.listener.CaptureAndPlaceListener
import com.ququla89.playerheadcarry.listener.ItemLifecycleListener
import io.papermc.paper.block.TileStateInventoryHolder
import io.papermc.paper.event.entity.EntityEquipmentChangedEvent
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Shelf
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.inventory.ShelfInventory
import org.bukkit.plugin.Plugin
import org.bukkit.scheduler.BukkitScheduler
import org.bukkit.scheduler.BukkitTask
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.util.UUID
import kotlin.test.Test

class AuditLowFixesTest {
    @Test
    fun `ItemLifecycleListener skips unloaded chunks before calling getBlockAt and state`() {
        val plugin = mock(Plugin::class.java)
        val server = mock(Server::class.java)
        val scheduler = mock(BukkitScheduler::class.java)
        `when`(plugin.server).thenReturn(server)
        `when`(server.scheduler).thenReturn(scheduler)
        `when`(scheduler.runTask(Mockito.eq(plugin), any(Runnable::class.java))).thenAnswer { invocation ->
            invocation.getArgument<Runnable>(1).run()
            mock(BukkitTask::class.java)
        }

        val carryManager = mock(CarryManager::class.java)
        val headItemFactory = mock(HeadItemFactory::class.java)
        val world = mock(World::class.java)

        // Entity stands at x=15, z=15 (chunk 0,0).
        // Surrounding -4..4 spans chunks (0,0), (1,0), (0,1), (1,1).
        // Mark only chunk (0,0) as loaded; chunks with cx=1 or cz=1 are unloaded.
        `when`(world.isChunkLoaded(anyInt(), anyInt())).thenAnswer { invocation ->
            val cx = invocation.getArgument<Int>(0)
            val cz = invocation.getArgument<Int>(1)
            cx == 0 && cz == 0
        }

        val loadedHolder = mock(TileStateInventoryHolder::class.java)
        val holderInv = mock(Inventory::class.java)
        `when`(loadedHolder.inventory).thenReturn(holderInv)
        val loadedBlock = mock(Block::class.java)
        `when`(loadedBlock.state).thenReturn(loadedHolder)
        `when`(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(loadedBlock)

        val entity = mock(LivingEntity::class.java)
        `when`(entity.location).thenReturn(Location(world, 15.0, 64.0, 15.0))
        `when`(entity.uniqueId).thenReturn(UUID.randomUUID())

        val oldItem = mock(ItemStack::class.java)
        val newItem = mock(ItemStack::class.java)
        val sessionId = UUID.randomUUID()
        `when`(headItemFactory.findSessionIdsInItem(oldItem)).thenReturn(setOf(sessionId))
        `when`(headItemFactory.findSessionIdsInItem(newItem)).thenReturn(emptySet())

        val change = mock(EntityEquipmentChangedEvent.EquipmentChange::class.java)
        `when`(change.oldItem()).thenReturn(oldItem)
        `when`(change.newItem()).thenReturn(newItem)

        val event = mock(EntityEquipmentChangedEvent::class.java)
        `when`(event.entity).thenReturn(entity)
        `when`(event.equipmentChanges).thenReturn(mapOf(EquipmentSlot.HEAD to change))

        val listener = ItemLifecycleListener(plugin, carryManager, headItemFactory)
        listener.onEntityEquipmentChanged(event)

        // Unloaded chunk coordinates (x >= 16 or z >= 16) must never be queried via getBlockAt
        verify(world, never()).getBlockAt(16, 64, 15)
        verify(world, never()).getBlockAt(15, 64, 16)
        verify(world, never()).getBlockAt(19, 64, 19)

        // Loaded chunk coordinates (e.g., 15, 64, 15) are scanned
        verify(world).getBlockAt(15, 64, 15)
    }

    @Test
    fun `CaptureAndPlaceListener collectNearbyShelves skips unloaded chunks`() {
        val plugin = mock(Plugin::class.java)
        val server = mock(Server::class.java)
        val scheduler = mock(BukkitScheduler::class.java)
        `when`(plugin.server).thenReturn(server)
        `when`(server.scheduler).thenReturn(scheduler)

        val carryManager = mock(CarryManager::class.java)
        val headItemFactory = mock(HeadItemFactory::class.java)
        val world = mock(World::class.java)

        // Origin shelf at x=15, y=64, z=15 (chunk 0,0).
        // Range -2..2 touches x=16..17 (chunk 1,0) and z=16..17 (chunk 0,1) which are unloaded.
        `when`(world.isChunkLoaded(anyInt(), anyInt())).thenAnswer { invocation ->
            val cx = invocation.getArgument<Int>(0)
            val cz = invocation.getArgument<Int>(1)
            cx == 0 && cz == 0
        }

        val shelfState = mock(Shelf::class.java)
        val shelfInv = mock(ShelfInventory::class.java)
        `when`(shelfInv.contents).thenReturn(emptyArray())
        `when`(shelfState.inventory).thenReturn(shelfInv)
        val shelfBlock = mock(Block::class.java)
        `when`(shelfBlock.world).thenReturn(world)
        `when`(shelfBlock.x).thenReturn(15)
        `when`(shelfBlock.y).thenReturn(64)
        `when`(shelfBlock.z).thenReturn(15)
        `when`(shelfBlock.type).thenReturn(Material.OAK_SHELF)
        `when`(shelfBlock.state).thenReturn(shelfState)

        val otherBlock = mock(Block::class.java)
        `when`(otherBlock.state).thenReturn(mock(org.bukkit.block.BlockState::class.java))
        `when`(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(otherBlock)
        `when`(world.getBlockAt(15, 64, 15)).thenReturn(shelfBlock)

        val player = mock(Player::class.java)
        val playerInv = mock(PlayerInventory::class.java)
        val air = mock(ItemStack::class.java)
        `when`(player.inventory).thenReturn(playerInv)
        `when`(playerInv.itemInMainHand).thenReturn(air)
        `when`(playerInv.itemInOffHand).thenReturn(air)
        `when`(headItemFactory.findSessionIdsInItem(air)).thenReturn(emptySet())

        val event =
            PlayerInteractEvent(
                player,
                Action.RIGHT_CLICK_BLOCK,
                air,
                shelfBlock,
                BlockFace.UP,
                EquipmentSlot.HAND,
            )

        val listener = CaptureAndPlaceListener(plugin, carryManager, headItemFactory)
        listener.onInteractBlock(event)

        // Unloaded chunk coordinates must never be queried via getBlockAt
        verify(world, never()).getBlockAt(16, 64, 15)
        verify(world, never()).getBlockAt(15, 64, 16)
        verify(world, never()).getBlockAt(17, 64, 17)

        // Loaded chunk coordinate is queried
        verify(world).getBlockAt(15, 64, 15)
    }
}
