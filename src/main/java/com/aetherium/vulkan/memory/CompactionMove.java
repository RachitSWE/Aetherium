package com.aetherium.vulkan.memory;

import java.util.Objects;

/**
 * Immutable descriptor for an active segment relocation move during asynchronous buffer compaction.
 */
public record CompactionMove(AreaAllocation sourceAllocation, long newBufferOffset, long size) {

    public CompactionMove {
        Objects.requireNonNull(sourceAllocation, "sourceAllocation cannot be null");
        if (newBufferOffset < 0L) {
            throw new IllegalArgumentException("newBufferOffset cannot be negative: " + newBufferOffset);
        }
        if (size <= 0L) {
            throw new IllegalArgumentException("size must be positive: " + size);
        }
    }
}
