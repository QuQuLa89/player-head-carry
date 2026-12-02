package com.ququla89.playerheadcarry.manager

import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Directional
import org.bukkit.block.data.Rotatable
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import kotlin.test.Test
import kotlin.test.assertEquals

class HeadOrientationTest {
    @Test
    fun `cardinal and diagonal faces map to expected yaw`() {
        assertEquals(0f, HeadOrientation.yawFromBlockFace(BlockFace.SOUTH))
        assertEquals(45f, HeadOrientation.yawFromBlockFace(BlockFace.SOUTH_WEST))
        assertEquals(90f, HeadOrientation.yawFromBlockFace(BlockFace.WEST))
        assertEquals(135f, HeadOrientation.yawFromBlockFace(BlockFace.NORTH_WEST))
        assertEquals(180f, HeadOrientation.yawFromBlockFace(BlockFace.NORTH))
        assertEquals(-135f, HeadOrientation.yawFromBlockFace(BlockFace.NORTH_EAST))
        assertEquals(-90f, HeadOrientation.yawFromBlockFace(BlockFace.EAST))
        assertEquals(-45f, HeadOrientation.yawFromBlockFace(BlockFace.SOUTH_EAST))
        assertEquals(22.5f, HeadOrientation.yawFromBlockFace(BlockFace.SOUTH_SOUTH_WEST))
        assertEquals(-157.5f, HeadOrientation.yawFromBlockFace(BlockFace.NORTH_NORTH_EAST))
    }

    @Test
    fun `yawFromBlock reads Rotatable and Directional block data`() {
        val floorBlock = mock(Block::class.java)
        val rotatable = mock(Rotatable::class.java)
        `when`(rotatable.rotation).thenReturn(BlockFace.WEST)
        `when`(floorBlock.blockData).thenReturn(rotatable)
        assertEquals(90f, HeadOrientation.yawFromBlock(floorBlock))

        val wallBlock = mock(Block::class.java)
        val directional = mock(Directional::class.java)
        `when`(directional.facing).thenReturn(BlockFace.EAST)
        `when`(wallBlock.blockData).thenReturn(directional)
        assertEquals(-90f, HeadOrientation.yawFromBlock(wallBlock))
    }
}
