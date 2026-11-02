package com.aetherium.vulkan.memory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("AreaBuffer Layer 2 Sub-Allocation & AreaAllocation Test Suite")
class AreaBufferTest {

    private static final long MOCK_BDA_BASE = 0x80000000L;

    @Test
    @DisplayName("BufferSegment validates parameters and computes endOffset accurately")
    void testBufferSegmentValidation() {
        BufferSegment segment = new BufferSegment(64L, 128L, true);
        assertEquals(64L, segment.offset());
        assertEquals(128L, segment.size());
        assertTrue(segment.occupied());
        assertEquals(192L, segment.endOffset());

        BufferSegment freed = segment.withOccupied(false);
        assertFalse(freed.occupied());
        assertEquals(64L, freed.offset());
        assertEquals(128L, freed.size());

        assertThrows(IllegalArgumentException.class, () -> new BufferSegment(-1L, 128L, true));
        assertThrows(IllegalArgumentException.class, () -> new BufferSegment(0L, 0L, true));
        assertThrows(IllegalArgumentException.class, () -> new BufferSegment(0L, -10L, true));
    }

    @Test
    @DisplayName("AreaAllocation validates parameters strictly")
    void testAreaAllocationValidation() {
        AreaBuffer buffer = new AreaBuffer(1024L, MOCK_BDA_BASE);
        AreaAllocation alloc = new AreaAllocation(buffer, 64L, 128L, MOCK_BDA_BASE + 64L);

        assertEquals(buffer, alloc.parent());
        assertEquals(64L, alloc.bufferOffset());
        assertEquals(128L, alloc.size());
        assertEquals(MOCK_BDA_BASE + 64L, alloc.gpuDeviceAddress());
        assertEquals(192L, alloc.endOffset());

        assertThrows(NullPointerException.class, () -> new AreaAllocation(null, 0L, 128L, 0L));
        assertThrows(IllegalArgumentException.class, () -> new AreaAllocation(buffer, -1L, 128L, 0L));
        assertThrows(IllegalArgumentException.class, () -> new AreaAllocation(buffer, 0L, 0L, 0L));
        assertThrows(IllegalArgumentException.class, () -> new AreaAllocation(buffer, 0L, 128L, -1L));
    }

    @Test
    @DisplayName("AreaBuffer constructor enforces 16-byte aligned positive capacity")
    void testConstructorValidation() {
        AreaBuffer buffer = new AreaBuffer(1024L, MOCK_BDA_BASE);
        assertEquals(1024L, buffer.getCapacity());
        assertEquals(1024L, buffer.getFreeBytes());
        assertEquals(0L, buffer.getAllocatedBytes());
        assertEquals(1, buffer.getSegmentCount());
        assertEquals(0.0, buffer.getFragmentationRatio(), 1e-6);
        assertEquals(MOCK_BDA_BASE, buffer.getBaseDeviceAddress());

        assertThrows(IllegalArgumentException.class, () -> new AreaBuffer(0L, MOCK_BDA_BASE));
        assertThrows(IllegalArgumentException.class, () -> new AreaBuffer(-1024L, MOCK_BDA_BASE));
        assertThrows(IllegalArgumentException.class, () -> new AreaBuffer(1000L, MOCK_BDA_BASE)); // not 16-byte aligned
        assertThrows(IllegalArgumentException.class, () -> new AreaBuffer(1024L, -1L));
    }

    @Test
    @DisplayName("Sequential allocations compute 64-bit BDA addresses and 16-byte cache-line alignments")
    void testSequentialAllocationsAndBda() {
        AreaBuffer buffer = new AreaBuffer(1024L, MOCK_BDA_BASE);

        AreaAllocation a1 = buffer.allocate(100L); // 100 aligned up to 16 = 112
        assertEquals(0L, a1.bufferOffset());
        assertEquals(112L, a1.size());
        assertEquals(MOCK_BDA_BASE, a1.gpuDeviceAddress());
        assertEquals(112L, buffer.getAllocatedBytes());
        assertEquals(2, buffer.getSegmentCount());

        AreaAllocation a2 = buffer.allocate(200L); // 200 aligned up to 16 = 208
        assertEquals(112L, a2.bufferOffset());
        assertEquals(208L, a2.size());
        assertEquals(MOCK_BDA_BASE + 112L, a2.gpuDeviceAddress());
        assertEquals(320L, buffer.getAllocatedBytes());
        assertEquals(3, buffer.getSegmentCount());
    }

    @Test
    @DisplayName("Best-fit allocation selects smallest available fitting gap")
    void testBestFitAllocation() {
        AreaBuffer buffer = new AreaBuffer(1024L, MOCK_BDA_BASE);

        // Fill entire buffer so tail remainder does not merge
        AreaAllocation a1 = buffer.allocate(112L); // 0..112
        AreaAllocation a2 = buffer.allocate(256L); // 112..368
        AreaAllocation a3 = buffer.allocate(112L); // 368..480
        AreaAllocation a4 = buffer.allocate(128L); // 480..608
        AreaAllocation a5 = buffer.allocate(416L); // 608..1024

        // Free a2 (size 256 at offset 112) and a4 (size 128 at offset 480)
        buffer.free(a2);
        buffer.free(a4);

        // Best fit for 128 bytes should pick the exact fit at offset 480 (128 < 256)
        AreaAllocation aNew = buffer.allocate(128L);
        assertEquals(480L, aNew.bufferOffset());
        assertEquals(128L, aNew.size());
        assertEquals(MOCK_BDA_BASE + 480L, aNew.gpuDeviceAddress());
    }

    @Test
    @DisplayName("Freeing segments coalesces adjacent forward and backward segments")
    void testSegmentCoalescing() {
        AreaBuffer buffer = new AreaBuffer(1024L, MOCK_BDA_BASE);

        AreaAllocation a1 = buffer.allocate(128L);
        AreaAllocation a2 = buffer.allocate(128L);
        AreaAllocation a3 = buffer.allocate(128L);

        assertEquals(384L, buffer.getAllocatedBytes());

        // Free middle segment a2
        buffer.free(a2);
        assertEquals(256L, buffer.getAllocatedBytes());

        // Free preceding segment a1 -> merges a1 and a2 (0..256)
        buffer.free(a1);
        assertEquals(128L, buffer.getAllocatedBytes());

        // Free succeeding segment a3 -> merges a1+a2 with a3 and tail remainder (0..1024)
        buffer.free(a3);
        assertEquals(0L, buffer.getAllocatedBytes());
        assertEquals(1024L, buffer.getFreeBytes());
        assertEquals(1, buffer.getSegmentCount());
        assertEquals(0.0, buffer.getFragmentationRatio(), 1e-6);
    }

    @Test
    @DisplayName("Fragmentation ratio tracks non-contiguous memory gaps accurately")
    void testFragmentationRatio() {
        AreaBuffer buffer = new AreaBuffer(1024L, MOCK_BDA_BASE);

        AreaAllocation a1 = buffer.allocate(256L);
        AreaAllocation a2 = buffer.allocate(256L);
        AreaAllocation a3 = buffer.allocate(256L);
        AreaAllocation a4 = buffer.allocate(256L);

        assertEquals(0.0, buffer.getFragmentationRatio(), 1e-6);

        // Free a1 (offset 0, size 256) and a3 (offset 512, size 256)
        buffer.free(a1);
        buffer.free(a3);

        // total free = 512, largest free = 256 -> ratio = 1 - (256/512) = 0.5
        assertEquals(0.5, buffer.getFragmentationRatio(), 1e-6);
    }

    @Test
    @DisplayName("Allocation rejects invalid sizes and out-of-memory states")
    void testAllocationGuards() {
        AreaBuffer buffer = new AreaBuffer(256L, MOCK_BDA_BASE);

        assertThrows(IllegalArgumentException.class, () -> buffer.allocate(0L));
        assertThrows(IllegalArgumentException.class, () -> buffer.allocate(-16L));
        assertThrows(IllegalStateException.class, () -> buffer.allocate(512L));

        buffer.allocate(256L);
        assertThrows(IllegalStateException.class, () -> buffer.allocate(16L));
    }

    @Test
    @DisplayName("Free rejects null or foreign allocations strictly")
    void testFreeValidation() {
        AreaBuffer buffer = new AreaBuffer(512L, MOCK_BDA_BASE);
        AreaAllocation a1 = buffer.allocate(128L);

        assertThrows(NullPointerException.class, () -> buffer.free(null));

        buffer.free(a1);
        // Freeing already freed allocation throws IllegalArgumentException
        assertThrows(IllegalArgumentException.class, () -> buffer.free(a1));

        // Foreign allocation belonging to another buffer
        AreaBuffer foreignBuffer = new AreaBuffer(512L, MOCK_BDA_BASE);
        AreaAllocation foreign = new AreaAllocation(foreignBuffer, 0L, 128L, MOCK_BDA_BASE);
        assertThrows(IllegalArgumentException.class, () -> buffer.free(foreign));
    }
}
