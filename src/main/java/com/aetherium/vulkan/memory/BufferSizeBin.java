package com.aetherium.vulkan.memory;

/**
 * Standard buffer capacity size bins for the buffer reuse pool.
 * Categorizes buffer allocations into power-of-two buckets to avoid driver allocation churn.
 */
public enum BufferSizeBin {
    BIN_64KB(64L * 1024L, "64KB"),
    BIN_256KB(256L * 1024L, "256KB"),
    BIN_1MB(1024L * 1024L, "1MB"),
    BIN_4MB(4L * 1024L * 1024L, "4MB"),
    BIN_16MB(16L * 1024L * 1024L, "16MB"),
    BIN_64MB(64L * 1024L * 1024L, "64MB");

    private final long capacityBytes;
    private final String displayName;

    BufferSizeBin(long capacityBytes, String displayName) {
        this.capacityBytes = capacityBytes;
        this.displayName = displayName;
    }

    public long getCapacityBytes() {
        return this.capacityBytes;
    }

    public String getDisplayName() {
        return this.displayName;
    }

    /**
     * Determines the smallest matching size bin capable of holding the requested size.
     *
     * @param requestedBytes Minimum required buffer size in bytes.
     * @return Best-fit BufferSizeBin.
     * @throws IllegalArgumentException if requestedBytes exceeds the largest bin or is non-positive.
     */
    public static BufferSizeBin fromSize(long requestedBytes) {
        if (requestedBytes <= 0L) {
            throw new IllegalArgumentException("requestedBytes must be positive: " + requestedBytes);
        }
        for (BufferSizeBin bin : values()) {
            if (bin.capacityBytes >= requestedBytes) {
                return bin;
            }
        }
        throw new IllegalArgumentException(String.format(
                "Requested size %d bytes exceeds largest reuse bin (%d bytes)",
                requestedBytes, BIN_64MB.capacityBytes));
    }
}
