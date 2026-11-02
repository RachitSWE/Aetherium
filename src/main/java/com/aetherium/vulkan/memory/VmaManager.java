package com.aetherium.vulkan.memory;

import com.aetherium.utils.VulkanUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.util.vma.VmaAllocatorCreateInfo;
import org.lwjgl.util.vma.VmaPoolCreateInfo;
import org.lwjgl.util.vma.VmaVulkanFunctions;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.IntBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;

/**
 * Manages the Vulkan Memory Allocator (VMA) lifecycle, dedicated memory pools,
 * and global hardware alignment constraints.
 */
public final class VmaManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(VmaManager.class);

    public static final long VERTEX_CACHE_ALIGNMENT = 16L;
    public static final long PAGE_ALIGNMENT = 4096L;

    private long vmaAllocator = VK_NULL_HANDLE;
    private long deviceLocalPool = VK_NULL_HANDLE;
    private long hostVisiblePool = VK_NULL_HANDLE;
    private boolean bufferDeviceAddressEnabled;
    private boolean budgetEnabled;

    /**
     * Initializes the native VMA allocator and custom sub-allocation pools.
     *
     * @param instance       Active Vulkan instance.
     * @param physicalDevice Target physical GPU handle.
     * @param device         Logical device connection.
     * @param enableBda      Whether Buffer Device Address (BDA) is enabled on the logical device.
     * @param enableBudget   Whether VK_EXT_memory_budget extension is supported.
     */
    public void init(VkInstance instance, VkPhysicalDevice physicalDevice, VkDevice device, boolean enableBda, boolean enableBudget) {
        if (this.vmaAllocator != VK_NULL_HANDLE) {
            LOGGER.warn("VmaManager is already initialized; skipping duplicate initialization.");
            return;
        }

        LOGGER.info("Initializing Vulkan Memory Allocator (BDA={}, MemoryBudget={})...", enableBda, enableBudget);
        this.bufferDeviceAddressEnabled = enableBda;
        this.budgetEnabled = enableBudget;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VmaVulkanFunctions vulkanFunctions = VmaVulkanFunctions.calloc(stack);
            vulkanFunctions.set(instance, device);

            int flags = 0;
            if (enableBda) {
                flags |= Vma.VMA_ALLOCATOR_CREATE_BUFFER_DEVICE_ADDRESS_BIT;
            }
            if (enableBudget) {
                flags |= Vma.VMA_ALLOCATOR_CREATE_EXT_MEMORY_BUDGET_BIT;
            }

            VmaAllocatorCreateInfo allocatorCreateInfo = VmaAllocatorCreateInfo.calloc(stack)
                    .flags(flags)
                    .physicalDevice(physicalDevice)
                    .device(device)
                    .instance(instance)
                    .pVulkanFunctions(vulkanFunctions);

            PointerBuffer pAllocator = stack.mallocPointer(1);
            int result = Vma.vmaCreateAllocator(allocatorCreateInfo, pAllocator);
            VulkanUtils.checkVk(result, "vmaCreateAllocator");
            this.vmaAllocator = pAllocator.get(0);
            LOGGER.info("VMA Allocator initialized successfully [handle=0x{}]", Long.toHexString(this.vmaAllocator));

            createCustomPools(stack);
        }
    }

    private void createCustomPools(MemoryStack stack) {
        this.deviceLocalPool = createMemoryPool(stack, VK10.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, 256L * 1024L * 1024L, "DeviceLocalPool");
        this.hostVisiblePool = createMemoryPool(stack, VK10.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK10.VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, 64L * 1024L * 1024L, "HostVisiblePool");
    }

    private long createMemoryPool(MemoryStack stack, int memoryPropertyFlags, long blockSize, String poolName) {
        VmaAllocationCreateInfo allocInfo = VmaAllocationCreateInfo.calloc(stack)
                .requiredFlags(memoryPropertyFlags);

        IntBuffer pTypeIndex = stack.mallocInt(1);
        int res = Vma.vmaFindMemoryTypeIndex(this.vmaAllocator, ~0, allocInfo, pTypeIndex);
        if (res != VK10.VK_SUCCESS) {
            LOGGER.warn("Could not find matching memory type index for pool {}; pool creation skipped", poolName);
            return VK_NULL_HANDLE;
        }

        int memoryTypeIndex = pTypeIndex.get(0);
        VmaPoolCreateInfo poolInfo = VmaPoolCreateInfo.calloc(stack)
                .memoryTypeIndex(memoryTypeIndex)
                .blockSize(blockSize)
                .minBlockCount(0)
                .maxBlockCount(0); // 0 = unlimited

        PointerBuffer pPool = stack.mallocPointer(1);
        int poolRes = Vma.vmaCreatePool(this.vmaAllocator, poolInfo, pPool);
        if (poolRes == VK10.VK_SUCCESS) {
            long handle = pPool.get(0);
            LOGGER.info("Created custom VMA memory pool {} [handle=0x{}, typeIndex={}]", poolName, Long.toHexString(handle), memoryTypeIndex);
            return handle;
        } else {
            LOGGER.warn("Failed to create custom VMA pool {} (error={}); falling back to default pools", poolName, poolRes);
            return VK_NULL_HANDLE;
        }
    }

    /**
     * Cleans up all custom memory pools and destroys the VMA allocator instance.
     */
    public void destroy() {
        if (this.vmaAllocator == VK_NULL_HANDLE) {
            return;
        }

        LOGGER.info("Tearing down VMA memory pools and allocator...");
        if (this.deviceLocalPool != VK_NULL_HANDLE) {
            Vma.vmaDestroyPool(this.vmaAllocator, this.deviceLocalPool);
            this.deviceLocalPool = VK_NULL_HANDLE;
        }
        if (this.hostVisiblePool != VK_NULL_HANDLE) {
            Vma.vmaDestroyPool(this.vmaAllocator, this.hostVisiblePool);
            this.hostVisiblePool = VK_NULL_HANDLE;
        }

        Vma.vmaDestroyAllocator(this.vmaAllocator);
        this.vmaAllocator = VK_NULL_HANDLE;
        LOGGER.info("VMA Allocator destroyed cleanly.");
    }

    /**
     * Aligns a byte size up to 16 bytes for GPU vertex and cache-line boundaries.
     */
    public static long alignToCacheLine(long size) {
        return align(size, VERTEX_CACHE_ALIGNMENT);
    }

    /**
     * Aligns a byte size up to 4096-byte page boundaries for large data buffers.
     */
    public static long alignToPage(long size) {
        return align(size, PAGE_ALIGNMENT);
    }

    /**
     * Aligns a size or offset up to the specified power-of-two alignment boundary.
     *
     * @param size      The raw size or offset in bytes.
     * @param alignment Power-of-two alignment value (e.g. 16, 64, 4096).
     * @return Aligned byte offset.
     */
    public static long align(long size, long alignment) {
        if (alignment <= 0 || (alignment & (alignment - 1)) != 0) {
            throw new IllegalArgumentException("Alignment must be a positive power of two: " + alignment);
        }
        return (size + alignment - 1) & ~(alignment - 1);
    }

    /**
     * Asserts whether a given offset or size is aligned to the designated boundary.
     */
    public static boolean isAligned(long offset, long alignment) {
        if (alignment <= 0 || (alignment & (alignment - 1)) != 0) {
            throw new IllegalArgumentException("Alignment must be a positive power of two: " + alignment);
        }
        return (offset & (alignment - 1)) == 0;
    }

    public long getVmaAllocator() {
        return this.vmaAllocator;
    }

    public long getDeviceLocalPool() {
        return this.deviceLocalPool;
    }

    public long getHostVisiblePool() {
        return this.hostVisiblePool;
    }

    public boolean isBufferDeviceAddressEnabled() {
        return this.bufferDeviceAddressEnabled;
    }

    public boolean isBudgetEnabled() {
        return this.budgetEnabled;
    }
}
