package com.aetherium.vulkan.memory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("StagingBufferManager Circular Ring & StagingAllocation Test Suite")
class StagingBufferManagerTest {

    private static final long MOCK_MAPPED_ADDRESS = 0x10000L;

    @Test
    @DisplayName("StagingAllocation validates parameters strictly")
    void testStagingAllocationValidation() {
        StagingAllocation alloc = new StagingAllocation(0L, 0x1000L, 256L, 1L);
        assertEquals(0L, alloc.bufferOffset());
        assertEquals(0x1000L, alloc.hostAddress());
        assertEquals(256L, alloc.size());
        assertEquals(1L, alloc.batchTimelineValue());

        assertThrows(IllegalArgumentException.class, () -> new StagingAllocation(-1L, 0x1000L, 256L, 1L));
        assertThrows(IllegalArgumentException.class, () -> new StagingAllocation(0L, 0L, 256L, 1L));
        assertThrows(IllegalArgumentException.class, () -> new StagingAllocation(0L, 0x1000L, 0L, 1L));
        assertThrows(IllegalArgumentException.class, () -> new StagingAllocation(0L, 0x1000L, 256L, -1L));
    }

    @Test
    @DisplayName("StagingBufferManager constructor enforces positive 16-byte aligned capacity")
    void testConstructorValidation() {
        StagingBufferManager manager = new StagingBufferManager(1024L, MOCK_MAPPED_ADDRESS);
        assertEquals(1024L, manager.getCapacity());

        assertThrows(IllegalArgumentException.class, () -> new StagingBufferManager(0L, MOCK_MAPPED_ADDRESS));
        assertThrows(IllegalArgumentException.class, () -> new StagingBufferManager(-1024L, MOCK_MAPPED_ADDRESS));
        assertThrows(IllegalArgumentException.class, () -> new StagingBufferManager(1000L, MOCK_MAPPED_ADDRESS)); // not 16-byte aligned
        assertThrows(IllegalArgumentException.class, () -> new StagingBufferManager(1024L, 0L));
    }

    @Test
    @DisplayName("reserve throws IllegalStateException when buffer memory is unmapped")
    void testReserveThrowsWhenUnmapped() {
        StagingBufferManager unmappedManager = new StagingBufferManager(1024L);
        assertThrows(IllegalStateException.class, () -> unmappedManager.reserve(100L, 1L));
    }

    @Test
    @DisplayName("Sequential reservations advance head pointer with 16-byte alignment")
    void testSequentialReservations() {
        StagingBufferManager manager = new StagingBufferManager(1024L, MOCK_MAPPED_ADDRESS);

        StagingAllocation alloc1 = manager.reserve(100L, 1L);
        assertEquals(0L, alloc1.bufferOffset());
        assertEquals(MOCK_MAPPED_ADDRESS, alloc1.hostAddress());
        assertEquals(112L, alloc1.size()); // 100 aligned up to 16 = 112
        assertEquals(112L, manager.getHead());

        StagingAllocation alloc2 = manager.reserve(200L, 1L);
        assertEquals(112L, alloc2.bufferOffset());
        assertEquals(MOCK_MAPPED_ADDRESS + 112L, alloc2.hostAddress());
        assertEquals(208L, alloc2.size()); // 200 aligned up to 16 = 208
        assertEquals(320L, manager.getHead());
    }

    @Test
    @DisplayName("advanceTail reclaims memory up to completed timeline semaphore value")
    void testAdvanceTailReclamation() {
        StagingBufferManager manager = new StagingBufferManager(1024L, MOCK_MAPPED_ADDRESS);

        manager.reserve(100L, 1L); // 112 bytes
        manager.reserve(100L, 2L); // 112 bytes
        manager.reserve(100L, 3L); // 112 bytes
        assertEquals(0L, manager.getTail());

        manager.advanceTail(1L);
        assertEquals(112L, manager.getTail());

        manager.advanceTail(2L);
        assertEquals(224L, manager.getTail());
    }

    @Test
    @DisplayName("Circular wrap-around handles contiguous reservation at buffer boundary while previous batch in-flight")
    void testCircularWrapAround() {
        StagingBufferManager manager = new StagingBufferManager(512L, MOCK_MAPPED_ADDRESS);

        // Reserve batch 1: 200 bytes (aligned to 208)
        manager.reserve(200L, 1L);
        // Reserve batch 2: 200 bytes (aligned to 208)
        manager.reserve(200L, 2L);
        assertEquals(416L, manager.getHead());

        // GPU completes batch 1, advancing tail to 208. Batch 2 remains in-flight!
        manager.advanceTail(1L);
        assertEquals(208L, manager.getTail());
        assertEquals(416L, manager.getHead());

        // Request 100 bytes (aligned to 112): 416 + 112 = 528 > 512, does not fit at end.
        // It wraps to offset 0 since alignedSize (112) < tail (208).
        StagingAllocation wrappedAlloc = manager.reserve(100L, 3L);
        assertEquals(0L, wrappedAlloc.bufferOffset());
        assertEquals(MOCK_MAPPED_ADDRESS, wrappedAlloc.hostAddress());
        assertEquals(112L, wrappedAlloc.size());
        assertEquals(112L, manager.getHead());
        assertEquals(208L, manager.getTail());
    }

    @Test
    @DisplayName("Draining in-flight allocations resets head and tail to offset 0 preventing deadlock")
    void testFullBufferDrainAndReset() {
        StagingBufferManager manager = new StagingBufferManager(512L, MOCK_MAPPED_ADDRESS);

        // Allocate up to capacity
        manager.reserve(256L, 1L);
        manager.reserve(256L, 1L);
        assertEquals(512L, manager.getHead());

        // Advance tail completing all work
        manager.advanceTail(1L);
        assertEquals(0L, manager.getHead());
        assertEquals(0L, manager.getTail());

        // Verify that subsequent reservations succeed from offset 0
        StagingAllocation freshAlloc = manager.reserve(256L, 2L);
        assertEquals(0L, freshAlloc.bufferOffset());
        assertEquals(256L, manager.getHead());
    }

    @Test
    @DisplayName("Overflow guard throws IllegalStateException when head overtakes tail")
    void testOverflowGuard() {
        StagingBufferManager manager = new StagingBufferManager(256L, MOCK_MAPPED_ADDRESS);

        manager.reserve(200L, 1L); // 208 bytes reserved, 48 bytes remaining
        // Attempting to reserve 100 bytes without advancing tail exceeds capacity and available space
        assertThrows(IllegalStateException.class, () -> manager.reserve(100L, 2L));
    }

    @Test
    @DisplayName("recordCopy validates arguments strictly")
    void testRecordCopyValidation() {
        StagingBufferManager manager = new StagingBufferManager(1024L, MOCK_MAPPED_ADDRESS);
        assertThrows(NullPointerException.class, () -> manager.recordCopy(null, 0L, 1L, 0L, 100L));
        // Uninitialized vkBuffer throws IllegalStateException
        // (vkBuffer is VK_NULL_HANDLE = 0)
    }
}
