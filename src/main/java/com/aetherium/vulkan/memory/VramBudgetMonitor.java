package com.aetherium.vulkan.memory;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.EXTMemoryBudget;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryBudgetPropertiesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties2;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Monitors GPU VRAM utilization and heap budgets to prevent out-of-memory crashes.
 * Utilizes {@code VK_EXT_memory_budget} when supported, falling back to static heap limits.
 */
public final class VramBudgetMonitor {

    private static final Logger LOGGER = LoggerFactory.getLogger(VramBudgetMonitor.class);
    public static final double DEFAULT_PRESSURE_THRESHOLD = 0.80;

    private final VkPhysicalDevice physicalDevice;
    private final boolean budgetExtensionSupported;
    private List<VramHeapBudget> cachedBudgets;

    public VramBudgetMonitor(VkPhysicalDevice physicalDevice, boolean budgetExtensionSupported) {
        if (physicalDevice == null) {
            throw new IllegalArgumentException("physicalDevice cannot be null");
        }
        this.physicalDevice = physicalDevice;
        this.budgetExtensionSupported = budgetExtensionSupported;
        this.cachedBudgets = Collections.emptyList();
    }

    /**
     * Queries physical device memory heaps and updates the cached budget statistics.
     *
     * @return Immutable list of heap budgets.
     */
    public List<VramHeapBudget> queryBudget() {
        if (this.budgetExtensionSupported) {
            try {
                this.cachedBudgets = queryWithExtension();
                return this.cachedBudgets;
            } catch (Exception e) {
                LOGGER.warn("Failed to query VK_EXT_memory_budget; falling back to static heap properties", e);
            }
        }
        this.cachedBudgets = queryFallback();
        return this.cachedBudgets;
    }

    private List<VramHeapBudget> queryWithExtension() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPhysicalDeviceMemoryBudgetPropertiesEXT budgetProps = VkPhysicalDeviceMemoryBudgetPropertiesEXT.calloc(stack)
                    .sType(EXTMemoryBudget.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_MEMORY_BUDGET_PROPERTIES_EXT);

            VkPhysicalDeviceMemoryProperties2 memProps2 = VkPhysicalDeviceMemoryProperties2.calloc(stack)
                    .sType(VK11.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_MEMORY_PROPERTIES_2)
                    .pNext(budgetProps.address());

            VK11.vkGetPhysicalDeviceMemoryProperties2(this.physicalDevice, memProps2);

            VkPhysicalDeviceMemoryProperties memProps = memProps2.memoryProperties();
            int heapCount = memProps.memoryHeapCount();
            List<VramHeapBudget> list = new ArrayList<>(heapCount);

            for (int i = 0; i < heapCount; i++) {
                long budgetBytes = budgetProps.heapBudget(i);
                long usageBytes = budgetProps.heapUsage(i);
                double saturation = budgetBytes > 0 ? (double) usageBytes / (double) budgetBytes : 0.0;
                list.add(new VramHeapBudget(i, budgetBytes, usageBytes, saturation));
            }
            return Collections.unmodifiableList(list);
        }
    }

    private List<VramHeapBudget> queryFallback() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPhysicalDeviceMemoryProperties memProps = VkPhysicalDeviceMemoryProperties.calloc(stack);
            VK10.vkGetPhysicalDeviceMemoryProperties(this.physicalDevice, memProps);

            int heapCount = memProps.memoryHeapCount();
            List<VramHeapBudget> list = new ArrayList<>(heapCount);

            for (int i = 0; i < heapCount; i++) {
                long sizeBytes = memProps.memoryHeaps(i).size();
                list.add(new VramHeapBudget(i, sizeBytes, 0L, 0.0));
            }
            return Collections.unmodifiableList(list);
        }
    }

    /**
     * Determines whether any memory heap exceeds the default 80% saturation pressure threshold.
     */
    public boolean isMemoryPressured() {
        return isMemoryPressured(DEFAULT_PRESSURE_THRESHOLD);
    }

    /**
     * Evaluates whether any memory heap exceeds the designated saturation threshold.
     *
     * @param threshold Pressure ratio threshold (e.g. 0.80).
     */
    public boolean isMemoryPressured(double threshold) {
        if (this.cachedBudgets.isEmpty()) {
            queryBudget();
        }
        for (VramHeapBudget budget : this.cachedBudgets) {
            if (budget.isPressured(threshold)) {
                return true;
            }
        }
        return false;
    }

    public List<VramHeapBudget> getCachedBudgets() {
        return this.cachedBudgets;
    }

    public boolean isBudgetExtensionSupported() {
        return this.budgetExtensionSupported;
    }
}
