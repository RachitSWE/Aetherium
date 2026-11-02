package com.aetherium.vulkan.memory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("ChunkCapacityEstimator Sizing & 4-Vertex Alignment Test Suite")
class ChunkCapacityEstimatorTest {

    @Test
    @DisplayName("isSparse correctly classifies chunks based on 16-section threshold")
    void testIsSparseClassification() {
        assertTrue(ChunkCapacityEstimator.isSparse(0));
        assertTrue(ChunkCapacityEstimator.isSparse(1));
        assertTrue(ChunkCapacityEstimator.isSparse(15));

        assertFalse(ChunkCapacityEstimator.isSparse(16));
        assertFalse(ChunkCapacityEstimator.isSparse(24));
        assertFalse(ChunkCapacityEstimator.isSparse(32));

        assertThrows(IllegalArgumentException.class, () -> ChunkCapacityEstimator.isSparse(-1));
    }

    @Test
    @DisplayName("alignTo4Vertices enforces multiples of 4 for hardware rasterizer compliance")
    void test4VertexAlignment() {
        assertEquals(0L, ChunkCapacityEstimator.alignTo4Vertices(0L));
        assertEquals(4L, ChunkCapacityEstimator.alignTo4Vertices(1L));
        assertEquals(4L, ChunkCapacityEstimator.alignTo4Vertices(3L));
        assertEquals(4L, ChunkCapacityEstimator.alignTo4Vertices(4L));
        assertEquals(8L, ChunkCapacityEstimator.alignTo4Vertices(5L));
        assertEquals(8L, ChunkCapacityEstimator.alignTo4Vertices(7L));
        assertEquals(8L, ChunkCapacityEstimator.alignTo4Vertices(8L));
        assertEquals(16L, ChunkCapacityEstimator.alignTo4Vertices(13L));
    }

    @Test
    @DisplayName("Sparse chunk estimation produces 4-vertex aligned counts and minimal sizing")
    void testSparseEstimation() {
        // 1 section: max(16, 1 * 128) = 128 quads * 4 = 512 vertices
        long vertices = ChunkCapacityEstimator.estimateVertexCount(1);
        assertEquals(512L, vertices);
        assertEquals(0L, vertices % 4L);

        long vertexBytes = ChunkCapacityEstimator.estimateVertexBytes(1);
        assertEquals(512L * 16L, vertexBytes); // 8192 bytes

        long indexBytes = ChunkCapacityEstimator.estimateIndexBytes(1);
        assertEquals(128L * 6L * 4L, indexBytes); // 3072 bytes

        long totalBytes = ChunkCapacityEstimator.estimateTotalVramBytes(1);
        assertEquals(vertexBytes + indexBytes, totalBytes); // 11264 bytes
    }

    @Test
    @DisplayName("Dense chunk estimation provisions higher capacity preventing frequent resizing")
    void testDenseEstimation() {
        // 16 sections (dense): max(256, 16 * 512) = 8192 quads * 4 = 32768 vertices
        long vertices = ChunkCapacityEstimator.estimateVertexCount(16);
        assertEquals(32768L, vertices);
        assertEquals(0L, vertices % 4L);

        long totalBytes = ChunkCapacityEstimator.estimateTotalVramBytes(16);
        assertTrue(totalBytes > 0L);
    }

    @Test
    @DisplayName("Sparse formula saves more than 20% VRAM compared to dense formula")
    void testSparseVramSavingsExceedsThreshold() {
        // Evaluate savings across sparse counts (e.g. 1, 4, 8, 12, 15)
        for (int sections = 1; sections < 16; sections++) {
            double savings = ChunkCapacityEstimator.evaluateSparseVramSavings(sections);
            assertTrue(savings >= 0.20,
                    String.format("Expected >= 20%% VRAM savings for section count %d, got: %.2f%%",
                            sections, savings * 100.0));
        }

        // Dense chunks report 0.0 savings
        assertEquals(0.0, ChunkCapacityEstimator.evaluateSparseVramSavings(16), 1e-6);
        assertEquals(0.0, ChunkCapacityEstimator.evaluateSparseVramSavings(24), 1e-6);
    }
}
