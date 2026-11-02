package com.aetherium.vulkan.memory;

/**
 * Immutable token representing a native resource queued for deferred retirement
 * when its associated timeline semaphore counter value has been signaled by the GPU.
 */
public record PendingDeletionEntry(
        long vkBuffer,
        long vmaAllocation,
        AreaAllocation allocation,
        Runnable customAction,
        long retireTimelineValue
) {

    public PendingDeletionEntry {
        if (retireTimelineValue < 0L) {
            throw new IllegalArgumentException("retireTimelineValue cannot be negative: " + retireTimelineValue);
        }
    }

    /**
     * Factory for deferred VkBuffer / VmaAllocation destruction.
     */
    public static PendingDeletionEntry forBuffer(long vkBuffer, long vmaAllocation, long timelineValue) {
        return new PendingDeletionEntry(vkBuffer, vmaAllocation, null, null, timelineValue);
    }

    /**
     * Factory for deferred AreaAllocation release.
     */
    public static PendingDeletionEntry forAllocation(AreaAllocation allocation, long timelineValue) {
        return new PendingDeletionEntry(0L, 0L, allocation, null, timelineValue);
    }

    /**
     * Factory for arbitrary custom teardown callbacks.
     */
    public static PendingDeletionEntry forAction(Runnable action, long timelineValue) {
        return new PendingDeletionEntry(0L, 0L, null, action, timelineValue);
    }
}
