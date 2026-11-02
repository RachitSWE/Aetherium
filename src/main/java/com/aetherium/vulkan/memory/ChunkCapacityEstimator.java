package com.aetherium.vulkan.memory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Two-formula chunk capacity estimator predicting optimal VRAM allocation sizes.
 * Differentiates sparse chunks (< 16 sections) from dense chunks (>= 16 sections) to reduce
 * VRAM consumption by > 20% while enforcing strict 4-vertex alignment for hardware rasterizers.
 */
public final class ChunkCapacityEstimator {

    private static final Logger LOGGER = LoggerFactory.getLogger(ChunkCapacityEstimator.class);

    public static final int SPARSE_SECTION_THRESHOLD = 16;
    public static final int VERTEX_STRIDE_BYTES = 16; // 16-byte compact chunk vertex stride
    public static final int INDICES_PER_QUAD = 6;     // 2 triangles per quad
    public static final int INDEX_STRIDE_BYTES = 4;    // 32-bit unsigned int index

    // Quads per chunk section estimations
    public static final int SPARSE_QUADS_PER_SECTION = 128;
    public static final int DENSE_QUADS_PER_SECTION = 512;
    public static final int MIN_SPARSE_QUADS = 16;
    public static final int MIN_DENSE_QUADS = 256;

    private ChunkCapacityEstimator() {
    }

    /**
     * Determines whether a chunk is classified as sparse based on its non-empty section count.
     *
     * @param nonEmptySections Number of 16x16x16 sections containing renderable blocks.
     * @return True if sparse (< 16 sections), false if dense.
     */
    public static boolean isSparse(int nonEmptySections) {
        if (nonEmptySections < 0) {
            throw new IllegalArgumentException("nonEmptySections cannot be negative: " + nonEmptySections);
        }
        return nonEmptySections < SPARSE_SECTION_THRESHOLD;
    }

    /**
     * Aligns a vertex count up to the nearest multiple of 4.
     *
     * @param vertexCount Raw vertex count.
     * @return Aligned vertex count complying with hardware quad rendering rules.
     */
    public static long alignTo4Vertices(long vertexCount) {
        if (vertexCount <= 0L) {
            return 0L;
        }
        return (vertexCount + 3L) & ~3L;
    }

    /**
     * Estimates the vertex count for a chunk, applying sparse vs dense formulas.
     *
     * @param nonEmptySections Number of renderable sections.
     * @return 4-vertex aligned estimated vertex count.
     */
    public static long estimateVertexCount(int nonEmptySections) {
        if (nonEmptySections <= 0) {
            return 0L;
        }

        long quads;
        if (isSparse(nonEmptySections)) {
            quads = Math.max(MIN_SPARSE_QUADS, (long) nonEmptySections * SPARSE_QUADS_PER_SECTION);
        } else {
            quads = Math.max(MIN_DENSE_QUADS, (long) nonEmptySections * DENSE_QUADS_PER_SECTION);
        }

        long rawVertices = quads * 4L;
        return alignTo4Vertices(rawVertices);
    }

    /**
     * Estimates required vertex buffer VRAM in bytes.
     */
    public static long estimateVertexBytes(int nonEmptySections) {
        return estimateVertexCount(nonEmptySections) * VERTEX_STRIDE_BYTES;
    }

    /**
     * Estimates required index buffer VRAM in bytes.
     */
    public static long estimateIndexBytes(int nonEmptySections) {
        long vertexCount = estimateVertexCount(nonEmptySections);
        long quadCount = vertexCount / 4L;
        return quadCount * INDICES_PER_QUAD * INDEX_STRIDE_BYTES;
    }

    /**
     * Estimates total VRAM required (vertex + index memory) for the chunk.
     */
    public static long estimateTotalVramBytes(int nonEmptySections) {
        long totalBytes = estimateVertexBytes(nonEmptySections) + estimateIndexBytes(nonEmptySections);
        LOGGER.debug("Chunk capacity estimate [sections={}, sparse={}, totalBytes={}]",
                nonEmptySections, isSparse(nonEmptySections), totalBytes);
        return totalBytes;
    }

    /**
     * Calculates the percentage of VRAM saved by using the sparse formula over the dense formula.
     *
     * @param nonEmptySections Sparse chunk non-empty section count (< 16).
     * @return Percentage of VRAM saved in range [0.0, 1.0].
     */
    public static double evaluateSparseVramSavings(int nonEmptySections) {
        if (nonEmptySections <= 0) {
            return 0.0;
        }
        if (!isSparse(nonEmptySections)) {
            return 0.0; // Not sparse
        }

        long denseQuads = Math.max(MIN_DENSE_QUADS, (long) nonEmptySections * DENSE_QUADS_PER_SECTION);
        long denseBytes = (denseQuads * 4L * VERTEX_STRIDE_BYTES) + (denseQuads * INDICES_PER_QUAD * INDEX_STRIDE_BYTES);

        long sparseBytes = estimateTotalVramBytes(nonEmptySections);
        return 1.0 - ((double) sparseBytes / (double) denseBytes);
    }
}
