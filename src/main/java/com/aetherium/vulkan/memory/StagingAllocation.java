package com.aetherium.vulkan.memory;

/**
 * Immutable token representing a reserved contiguous slice of host-visible staging memory.
 *
 * @param bufferOffset       Offset in bytes from the start of the staging ring buffer.
 * @param hostAddress        Direct native off-heap pointer to write payload data.
 * @param size               Allocated payload byte count.
 * @param batchTimelineValue Timeline semaphore target value tracking GPU copy completion.
 */
public record StagingAllocation(long bufferOffset, long hostAddress, long size, long batchTimelineValue) {

    public StagingAllocation {
        if (bufferOffset < 0) {
            throw new IllegalArgumentException("bufferOffset cannot be negative: " + bufferOffset);
        }
        if (hostAddress == 0L) {
            throw new IllegalArgumentException("hostAddress cannot be null/zero");
        }
        if (size <= 0) {
            throw new IllegalArgumentException("size must be strictly positive: " + size);
        }
        if (batchTimelineValue < 0) {
            throw new IllegalArgumentException("batchTimelineValue cannot be negative: " + batchTimelineValue);
        }
    }
}
