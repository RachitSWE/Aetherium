package com.aetherium.vulkan.memory;

/**
 * Immutable value record representing VRAM heap capacity, utilization, and saturation.
 * Queried via {@code VK_EXT_memory_budget} or calculated through fallback properties.
 *
 * @param heapIndex       Index of the memory heap reported by the physical device.
 * @param budgetBytes     Total available VRAM budget for this heap in bytes.
 * @param usageBytes      Current VRAM allocation consumption in bytes.
 * @param saturationRatio Ratio of usage to budget (0.0 to 1.0+).
 */
public record VramHeapBudget(int heapIndex, long budgetBytes, long usageBytes, double saturationRatio) {

    public VramHeapBudget {
        if (heapIndex < 0) {
            throw new IllegalArgumentException("heapIndex cannot be negative: " + heapIndex);
        }
        if (budgetBytes < 0) {
            throw new IllegalArgumentException("budgetBytes cannot be negative: " + budgetBytes);
        }
        if (usageBytes < 0) {
            throw new IllegalArgumentException("usageBytes cannot be negative: " + usageBytes);
        }
    }

    /**
     * Determines whether this heap exceeds the designated memory pressure threshold.
     *
     * @param threshold Saturation threshold (e.g. 0.80 for 80% capacity).
     * @return True if the saturation ratio meets or exceeds the threshold.
     */
    public boolean isPressured(double threshold) {
        return this.saturationRatio >= threshold;
    }
}
