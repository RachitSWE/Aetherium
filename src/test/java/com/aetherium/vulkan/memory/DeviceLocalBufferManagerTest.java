package com.aetherium.vulkan.memory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("DeviceLocalBufferManager MegaBuffer & MemoryBlock Test Suite")
class DeviceLocalBufferManagerTest {

    @Test
    @DisplayName("MemoryBlock validates parameters and computes endOffset accurately")
    void testMemoryBlockValidation() {
        MemoryBlock block = new MemoryBlock(64L, 128L, true);
        assertEquals(64L, block.offset());
        assertEquals(128L, block.size());
        assertTrue(block.occupied());
        assertEquals(192L, block.endOffset());

        MemoryBlock freed = block.withOccupied(false);
        assertFalse(freed.occupied());
        assertEquals(64L, freed.offset());
        assertEquals(128L, freed.size());

        assertThrows(IllegalArgumentException.class, () -> new MemoryBlock(-1L, 128L, true));
        assertThrows(IllegalArgumentException.class, () -> new MemoryBlock(0L, 0L, true));
        assertThrows(IllegalArgumentException.class, () -> new MemoryBlock(0L, -10L, true));
    }

    @Test
    @DisplayName("DeviceLocalBufferManager constructor enforces positive 16-byte aligned capacity")
    void testConstructorValidation() {
        DeviceLocalBufferManager manager = new DeviceLocalBufferManager(1024L);
        assertEquals(1024L, manager.getCapacity());
        assertEquals(1024L, manager.getFreeBytes());
        assertEquals(0L, manager.getAllocatedBytes());
        assertEquals(1, manager.getBlockCount());
        assertEquals(0.0, manager.getFragmentationRatio(), 1e-6);

        assertThrows(IllegalArgumentException.class, () -> new DeviceLocalBufferManager(0L));
        assertThrows(IllegalArgumentException.class, () -> new DeviceLocalBufferManager(-1024L));
        assertThrows(IllegalArgumentException.class, () -> new DeviceLocalBufferManager(1000L)); // not 16-byte aligned
    }

    @Test
    @DisplayName("Sequential allocations align to cache lines and split free blocks")
    void testSequentialAllocations() {
        DeviceLocalBufferManager manager = new DeviceLocalBufferManager(1024L);

        MemoryBlock b1 = manager.allocate(100L); // 100 aligned up to 16 = 112
        assertEquals(0L, b1.offset());
        assertEquals(112L, b1.size());
        assertTrue(b1.occupied());
        assertEquals(112L, manager.getAllocatedBytes());
        assertEquals(2, manager.getBlockCount()); // 1 allocated + 1 free remainder

        MemoryBlock b2 = manager.allocate(200L); // 200 aligned up to 16 = 208
        assertEquals(112L, b2.offset());
        assertEquals(208L, b2.size());
        assertEquals(320L, manager.getAllocatedBytes());
        assertEquals(3, manager.getBlockCount());
    }

    @Test
    @DisplayName("Best-fit allocation picks the closest matching free block")
    void testBestFitAllocation() {
        DeviceLocalBufferManager manager = new DeviceLocalBufferManager(1024L);

        // Allocate blocks filling the buffer so no tail coalescence occurs
        MemoryBlock b1 = manager.allocate(112L); // 0..112
        MemoryBlock b2 = manager.allocate(256L); // 112..368
        MemoryBlock b3 = manager.allocate(112L); // 368..480
        MemoryBlock b4 = manager.allocate(128L); // 480..608
        MemoryBlock b5 = manager.allocate(416L); // 608..1024 (sentinel tail)

        // Free b2 (size 256 at offset 112) and b4 (size 128 at offset 480)
        manager.free(b2);
        manager.free(b4);

        // Now we have two bounded free gaps: offset 112 (size 256) and offset 480 (size 128)
        // Request 128 bytes: best-fit picks the exact fit at offset 480 (128 < 256)!
        MemoryBlock bNew = manager.allocate(128L);
        assertEquals(480L, bNew.offset());
        assertEquals(128L, bNew.size());
    }

    @Test
    @DisplayName("Freeing blocks coalesces adjacent forward and backward free blocks")
    void testAdjacentBlockCoalescing() {
        DeviceLocalBufferManager manager = new DeviceLocalBufferManager(1024L);

        MemoryBlock b1 = manager.allocate(128L);
        MemoryBlock b2 = manager.allocate(128L);
        MemoryBlock b3 = manager.allocate(128L);

        assertEquals(384L, manager.getAllocatedBytes());

        // Free middle block b2
        manager.free(b2);
        assertEquals(256L, manager.getAllocatedBytes());

        // Free b1 -> merges b1 and b2 into free block of size 256 at offset 0
        manager.free(b1);
        assertEquals(128L, manager.getAllocatedBytes());

        // Free b3 -> merges b1+b2 with b3 and the tail remainder into a single 1024-byte block
        manager.free(b3);
        assertEquals(0L, manager.getAllocatedBytes());
        assertEquals(1024L, manager.getFreeBytes());
        assertEquals(1, manager.getBlockCount());
        assertEquals(0.0, manager.getFragmentationRatio(), 1e-6);
    }

    @Test
    @DisplayName("Fragmentation ratio reflects non-contiguous free spaces accurately")
    void testFragmentationRatio() {
        DeviceLocalBufferManager manager = new DeviceLocalBufferManager(1024L);

        MemoryBlock b1 = manager.allocate(256L);
        MemoryBlock b2 = manager.allocate(256L);
        MemoryBlock b3 = manager.allocate(256L);
        MemoryBlock b4 = manager.allocate(256L); // buffer 100% full

        assertEquals(0.0, manager.getFragmentationRatio(), 1e-6);

        // Free b1 (256 at 0) and b3 (256 at 512): total free = 512, largest free = 256
        manager.free(b1);
        manager.free(b3);

        // fragmentation = 1.0 - (256 / 512) = 0.5 (50% fragmented)
        assertEquals(0.5, manager.getFragmentationRatio(), 1e-6);
    }

    @Test
    @DisplayName("Allocation rejects negative sizes and out of memory requests")
    void testAllocationGuards() {
        DeviceLocalBufferManager manager = new DeviceLocalBufferManager(256L);

        assertThrows(IllegalArgumentException.class, () -> manager.allocate(0L));
        assertThrows(IllegalArgumentException.class, () -> manager.allocate(-50L));

        // Allocating more than capacity throws IllegalStateException
        assertThrows(IllegalStateException.class, () -> manager.allocate(512L));

        // Allocate whole buffer
        manager.allocate(256L);
        assertThrows(IllegalStateException.class, () -> manager.allocate(16L));
    }

    @Test
    @DisplayName("Free rejects null, already freed, or foreign blocks")
    void testFreeValidation() {
        DeviceLocalBufferManager manager = new DeviceLocalBufferManager(512L);
        MemoryBlock b1 = manager.allocate(128L);

        assertThrows(NullPointerException.class, () -> manager.free(null));

        manager.free(b1);
        // Freeing already freed block throws IllegalArgumentException
        assertThrows(IllegalArgumentException.class, () -> manager.free(b1.withOccupied(false)));

        // Foreign block not in tracking
        MemoryBlock foreign = new MemoryBlock(999L, 16L, true);
        assertThrows(IllegalArgumentException.class, () -> manager.free(foreign));
    }

    @Test
    @DisplayName("TextureMemoryManager mipmap level calculator computes correct chains down to 1x1")
    void testTextureMemoryManagerMipLevels() {
        assertEquals(1, TextureMemoryManager.calculateMipLevels(1, 1));
        assertEquals(5, TextureMemoryManager.calculateMipLevels(16, 16));   // 16, 8, 4, 2, 1
        assertEquals(6, TextureMemoryManager.calculateMipLevels(32, 32));   // 32, 16, 8, 4, 2, 1
        assertEquals(10, TextureMemoryManager.calculateMipLevels(512, 512));
        assertEquals(11, TextureMemoryManager.calculateMipLevels(1024, 512));

        assertThrows(IllegalArgumentException.class, () -> TextureMemoryManager.calculateMipLevels(0, 16));
        assertThrows(IllegalArgumentException.class, () -> TextureMemoryManager.calculateMipLevels(16, -1));
    }

    @Test
    @DisplayName("TextureMemoryManager helper methods reject invalid handles strictly")
    void testTextureMemoryManagerHandleValidation() {
        assertThrows(NullPointerException.class, () ->
                TextureMemoryManager.transitionImageLayout(null, 1L, 0, 1, 0, 1));
        assertThrows(IllegalArgumentException.class, () ->
                TextureMemoryManager.transitionImageLayout(null, 0L, 0, 1, 0, 1));
        assertThrows(NullPointerException.class, () ->
                TextureMemoryManager.createAnisotropicSampler(null, 16.0f));
    }
}
