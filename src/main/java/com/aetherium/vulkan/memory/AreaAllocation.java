package com.aetherium.vulkan.memory;

import java.util.Objects;

/**
 * Layer 3 GPU handle representing an allocated slice of an AreaBuffer.
 * Provides direct 64-bit GPU virtual device address (BDA) for descriptorless pointer arithmetic.
 */
public record AreaAllocation(AreaBuffer parent, long bufferOffset, long size, long gpuDeviceAddress) {

    public AreaAllocation {
        Objects.requireNonNull(parent, "parent AreaBuffer cannot be null");
        if (bufferOffset < 0L) {
            throw new IllegalArgumentException("bufferOffset cannot be negative: " + bufferOffset);
        }
        if (size <= 0L) {
            throw new IllegalArgumentException("size must be positive: " + size);
        }
        if (gpuDeviceAddress < 0L) {
            throw new IllegalArgumentException("gpuDeviceAddress cannot be negative: " + gpuDeviceAddress);
        }
    }

    /**
     * Calculates the exclusive upper bound byte offset within the parent AreaBuffer.
     */
    public long endOffset() {
        return this.bufferOffset + this.size;
    }
}
