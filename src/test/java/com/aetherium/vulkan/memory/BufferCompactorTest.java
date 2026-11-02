package com.aetherium.vulkan.memory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("BufferCompactor Asynchronous Defragmentation Test Suite")
class BufferCompactorTest {

    private static final long MOCK_BDA_BASE = 0x80000000L;

    @Test
    @DisplayName("shouldCompact detects fragmentation threshold accurately")
    void testShouldCompact() {
        AreaBuffer buffer = new AreaBuffer(1024L, MOCK_BDA_BASE);
        // Empty buffer has 0 allocated bytes -> should not compact
        assertFalse(BufferCompactor.shouldCompact(buffer, 0.40));

        // Allocate whole buffer
        AreaAllocation a1 = buffer.allocate(256L);
        AreaAllocation a2 = buffer.allocate(256L);
        AreaAllocation a3 = buffer.allocate(256L);
        AreaAllocation a4 = buffer.allocate(256L);
        // 0 free bytes -> should not compact
        assertFalse(BufferCompactor.shouldCompact(buffer, 0.40));

        // Free a1 and a3: fragmentation ratio = 0.50
        buffer.free(a1);
        buffer.free(a3);
        assertEquals(0.50, buffer.getFragmentationRatio(), 1e-6);

        // Threshold 0.40: 0.50 >= 0.40 -> should compact!
        assertTrue(BufferCompactor.shouldCompact(buffer, 0.40));

        // Threshold 0.60: 0.50 < 0.60 -> should not compact
        assertFalse(BufferCompactor.shouldCompact(buffer, 0.60));
    }

    @Test
    @DisplayName("planCompaction sorts active segments and packs them contiguously from offset 0")
    void testPlanCompaction() {
        AreaBuffer buffer = new AreaBuffer(1024L, MOCK_BDA_BASE);

        AreaAllocation a1 = buffer.allocate(128L); // 0..128
        AreaAllocation a2 = buffer.allocate(128L); // 128..256
        AreaAllocation a3 = buffer.allocate(128L); // 256..384
        AreaAllocation a4 = buffer.allocate(128L); // 384..512

        // Free a1 and a3
        buffer.free(a1);
        buffer.free(a3);

        // Active allocations are a2 (offset 128) and a4 (offset 384)
        List<CompactionMove> moves = BufferCompactor.planCompaction(List.of(a4, a2)); // pass in unsorted order

        assertEquals(2, moves.size());

        // First move must be a2 relocated to offset 0
        CompactionMove move1 = moves.get(0);
        assertEquals(a2, move1.sourceAllocation());
        assertEquals(0L, move1.newBufferOffset());
        assertEquals(128L, move1.size());

        // Second move must be a4 relocated to offset 128
        CompactionMove move2 = moves.get(1);
        assertEquals(a4, move2.sourceAllocation());
        assertEquals(128L, move2.newBufferOffset());
        assertEquals(128L, move2.size());
    }

    @Test
    @DisplayName("applyCompaction allocates contiguous segments in destination AreaBuffer")
    void testApplyCompaction() {
        AreaBuffer srcBuffer = new AreaBuffer(1024L, MOCK_BDA_BASE);
        AreaAllocation a1 = srcBuffer.allocate(128L);
        AreaAllocation a2 = srcBuffer.allocate(128L);

        List<CompactionMove> moves = BufferCompactor.planCompaction(List.of(a1, a2));

        AreaBuffer dstBuffer = new AreaBuffer(1024L, 0x90000000L);
        List<AreaAllocation> newAllocs = BufferCompactor.applyCompaction(dstBuffer, moves);

        assertEquals(2, newAllocs.size());
        assertEquals(0L, newAllocs.get(0).bufferOffset());
        assertEquals(128L, newAllocs.get(0).size());
        assertEquals(0x90000000L, newAllocs.get(0).gpuDeviceAddress());

        assertEquals(128L, newAllocs.get(1).bufferOffset());
        assertEquals(128L, newAllocs.get(1).size());
        assertEquals(0x90000000L + 128L, newAllocs.get(1).gpuDeviceAddress());
    }

    @Test
    @DisplayName("Compactor validates arguments strictly")
    void testValidation() {
        assertThrows(NullPointerException.class, () -> BufferCompactor.shouldCompact(null, 0.4));
        assertThrows(NullPointerException.class, () -> BufferCompactor.planCompaction(null));
        assertThrows(NullPointerException.class, () -> BufferCompactor.recordCompactionCopies(null, 1L, 2L, List.of()));
        assertThrows(IllegalArgumentException.class, () ->
                BufferCompactor.recordCompactionCopies(null, 0L, 2L, List.of()));
    }
}
