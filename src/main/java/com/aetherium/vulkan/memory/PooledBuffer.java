package com.aetherium.vulkan.memory;

import java.util.Objects;

/**
 * Immutable token representing a cached VkBuffer and VmaAllocation pair in the BufferReusePool.
 */
public record PooledBuffer(long vkBuffer, long vmaAllocation, BufferSizeBin bin, long capacity) {

    public PooledBuffer {
        Objects.requireNonNull(bin, "bin cannot be null");
        if (capacity <= 0L) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
    }
}
