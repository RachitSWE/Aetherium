package com.aetherium.vulkan.memory;

import com.aetherium.utils.VulkanUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;

/**
 * Manages a 512MB device-local MegaBuffer for chunk geometry vertex, index, and SSBO storage.
 * Implements a best-fit free-list sub-allocation engine with immediate adjacent coalescing.
 */
public final class DeviceLocalBufferManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(DeviceLocalBufferManager.class);
    public static final long DEFAULT_MEGABUFFER_CAPACITY = 512L * 1024L * 1024L; // 512 MB

    private final long capacity;
    private final int graphicsQueueFamilyIndex;
    private final int transferQueueFamilyIndex;

    private long vkBuffer = VK_NULL_HANDLE;
    private long vmaAllocation = VK_NULL_HANDLE;
    private long deviceAddress = 0L;

    private final List<MemoryBlock> blocks = new ArrayList<>();
    private long allocatedBytes = 0L;

    public DeviceLocalBufferManager() {
        this(DEFAULT_MEGABUFFER_CAPACITY, -1, -1);
    }

    public DeviceLocalBufferManager(long capacity) {
        this(capacity, -1, -1);
    }

    public DeviceLocalBufferManager(long capacity, int graphicsQueueFamilyIndex, int transferQueueFamilyIndex) {
        if (capacity <= 0L || (capacity & 15L) != 0L) {
            throw new IllegalArgumentException("MegaBuffer capacity must be positive and 16-byte aligned: " + capacity);
        }
        this.capacity = capacity;
        this.graphicsQueueFamilyIndex = graphicsQueueFamilyIndex;
        this.transferQueueFamilyIndex = transferQueueFamilyIndex;

        // Initialize free list with a single whole-buffer block
        this.blocks.add(new MemoryBlock(0L, capacity, false));
    }

    /**
     * Initializes the device-local buffer via VMA with optimal multi-queue sharing.
     *
     * @param vmaAllocator Native handle to VmaAllocator.
     */
    public void init(long vmaAllocator) {
        if (this.vkBuffer != VK_NULL_HANDLE) {
            LOGGER.warn("DeviceLocalBufferManager is already initialized.");
            return;
        }

        LOGGER.info("Creating 512MB device-local MegaBuffer (capacity={} bytes, graphicsFamily={}, transferFamily={})...",
                this.capacity, this.graphicsQueueFamilyIndex, this.transferQueueFamilyIndex);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            boolean isConcurrent = this.graphicsQueueFamilyIndex >= 0
                    && this.transferQueueFamilyIndex >= 0
                    && this.graphicsQueueFamilyIndex != this.transferQueueFamilyIndex;

            int usageFlags = VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT
                    | VK10.VK_BUFFER_USAGE_VERTEX_BUFFER_BIT
                    | VK10.VK_BUFFER_USAGE_INDEX_BUFFER_BIT
                    | VK10.VK_BUFFER_USAGE_TRANSFER_DST_BIT
                    | VK10.VK_BUFFER_USAGE_TRANSFER_SRC_BIT
                    | VK12.VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT;

            VkBufferCreateInfo bufferInfo = VkBufferCreateInfo.calloc(stack)
                    .sType(VK10.VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                    .size(this.capacity)
                    .usage(usageFlags);

            if (isConcurrent) {
                IntBuffer pQueueFamilies = stack.ints(this.graphicsQueueFamilyIndex, this.transferQueueFamilyIndex);
                bufferInfo.sharingMode(VK10.VK_SHARING_MODE_CONCURRENT)
                        .pQueueFamilyIndices(pQueueFamilies);
            } else {
                bufferInfo.sharingMode(VK10.VK_SHARING_MODE_EXCLUSIVE);
            }

            VmaAllocationCreateInfo allocInfo = VmaAllocationCreateInfo.calloc(stack)
                    .usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE);

            LongBuffer pBuffer = stack.mallocLong(1);
            PointerBuffer pAllocation = stack.mallocPointer(1);
            VmaAllocationInfo allocationInfo = VmaAllocationInfo.calloc(stack);

            int result = Vma.vmaCreateBuffer(vmaAllocator, bufferInfo, allocInfo, pBuffer, pAllocation, allocationInfo);
            VulkanUtils.checkVk(result, "vmaCreateBuffer (DeviceLocalMegaBuffer)");

            this.vkBuffer = pBuffer.get(0);
            this.vmaAllocation = pAllocation.get(0);

            LOGGER.info("Device-local MegaBuffer created [buffer=0x{}, alloc=0x{}]",
                    Long.toHexString(this.vkBuffer), Long.toHexString(this.vmaAllocation));
        }
    }

    /**
     * Allocates a contiguous sub-slice of device-local VRAM using best-fit free-list allocation.
     *
     * @param requestedSize Requested size in bytes.
     * @return Allocated MemoryBlock token tracking offset and size.
     */
    public synchronized MemoryBlock allocate(long requestedSize) {
        if (requestedSize <= 0L) {
            throw new IllegalArgumentException("requestedSize must be positive: " + requestedSize);
        }

        long alignedSize = VmaManager.alignToCacheLine(requestedSize);
        if (alignedSize > (this.capacity - this.allocatedBytes)) {
            throw new IllegalStateException(String.format(
                    "Insufficient device-local memory! Requested: %d bytes, Available: %d bytes",
                    alignedSize, (this.capacity - this.allocatedBytes)));
        }

        int bestIndex = -1;
        long bestSize = Long.MAX_VALUE;

        // Best-fit search: find smallest free block that can accommodate alignedSize
        for (int i = 0; i < this.blocks.size(); i++) {
            MemoryBlock b = this.blocks.get(i);
            if (!b.occupied() && b.size() >= alignedSize && b.size() < bestSize) {
                bestIndex = i;
                bestSize = b.size();
                if (b.size() == alignedSize) {
                    break; // Exact fit
                }
            }
        }

        if (bestIndex == -1) {
            throw new IllegalStateException(String.format(
                    "Device-local VRAM fragmented! Requested: %d bytes (aligned), Total free: %d bytes",
                    alignedSize, (this.capacity - this.allocatedBytes)));
        }

        MemoryBlock candidate = this.blocks.get(bestIndex);
        long offset = candidate.offset();

        if (candidate.size() == alignedSize) {
            MemoryBlock allocated = candidate.withOccupied(true);
            this.blocks.set(bestIndex, allocated);
            this.allocatedBytes += alignedSize;
            return allocated;
        } else {
            MemoryBlock allocated = new MemoryBlock(offset, alignedSize, true);
            MemoryBlock remainder = new MemoryBlock(offset + alignedSize, candidate.size() - alignedSize, false);
            this.blocks.set(bestIndex, allocated);
            this.blocks.add(bestIndex + 1, remainder);
            this.allocatedBytes += alignedSize;
            return allocated;
        }
    }

    /**
     * Releases an allocated block and merges adjacent free blocks immediately.
     *
     * @param block The block to free.
     */
    public synchronized void free(MemoryBlock block) {
        Objects.requireNonNull(block, "block cannot be null");
        if (!block.occupied()) {
            throw new IllegalArgumentException("Cannot free an unoccupied block: " + block);
        }

        int index = -1;
        for (int i = 0; i < this.blocks.size(); i++) {
            MemoryBlock b = this.blocks.get(i);
            if (b.offset() == block.offset() && b.size() == block.size() && b.occupied()) {
                index = i;
                break;
            }
        }

        if (index == -1) {
            throw new IllegalArgumentException("Block not found in allocation tracking: " + block);
        }

        // Mark block as free
        MemoryBlock freed = block.withOccupied(false);
        this.blocks.set(index, freed);
        this.allocatedBytes -= block.size();

        // Coalesce with next block if free
        if (index + 1 < this.blocks.size() && !this.blocks.get(index + 1).occupied()) {
            MemoryBlock next = this.blocks.remove(index + 1);
            freed = new MemoryBlock(freed.offset(), freed.size() + next.size(), false);
            this.blocks.set(index, freed);
        }

        // Coalesce with previous block if free
        if (index - 1 >= 0 && !this.blocks.get(index - 1).occupied()) {
            MemoryBlock prev = this.blocks.remove(index - 1);
            freed = new MemoryBlock(prev.offset(), prev.size() + freed.size(), false);
            this.blocks.set(index - 1, freed);
        }
    }

    /**
     * Computes the current memory fragmentation ratio in range [0.0, 1.0].
     * 0.0 indicates 0% fragmentation (single contiguous free space), 1.0 indicates severe fragmentation.
     */
    public synchronized double getFragmentationRatio() {
        long totalFree = this.capacity - this.allocatedBytes;
        if (totalFree == 0L) {
            return 0.0;
        }

        long largestFree = 0L;
        for (MemoryBlock b : this.blocks) {
            if (!b.occupied() && b.size() > largestFree) {
                largestFree = b.size();
            }
        }

        return 1.0 - ((double) largestFree / (double) totalFree);
    }

    /**
     * Destroys the device-local buffer and releases VMA resources.
     */
    public void destroy(long vmaAllocator) {
        if (this.vkBuffer != VK_NULL_HANDLE && vmaAllocator != VK_NULL_HANDLE) {
            LOGGER.info("Destroying device-local MegaBuffer [0x{}]...", Long.toHexString(this.vkBuffer));
            Vma.vmaDestroyBuffer(vmaAllocator, this.vkBuffer, this.vmaAllocation);
            this.vkBuffer = VK_NULL_HANDLE;
            this.vmaAllocation = VK_NULL_HANDLE;
            this.deviceAddress = 0L;
            this.blocks.clear();
            this.blocks.add(new MemoryBlock(0L, this.capacity, false));
            this.allocatedBytes = 0L;
        }
    }

    public long getCapacity() {
        return this.capacity;
    }

    public synchronized long getAllocatedBytes() {
        return this.allocatedBytes;
    }

    public synchronized long getFreeBytes() {
        return this.capacity - this.allocatedBytes;
    }

    public synchronized int getBlockCount() {
        return this.blocks.size();
    }

    public synchronized List<MemoryBlock> getBlocksSnapshot() {
        return Collections.unmodifiableList(new ArrayList<>(this.blocks));
    }

    public long getVkBuffer() {
        return this.vkBuffer;
    }

    public long getVmaAllocation() {
        return this.vmaAllocation;
    }

    public long getDeviceAddress() {
        return this.deviceAddress;
    }

    public void setDeviceAddress(long deviceAddress) {
        this.deviceAddress = deviceAddress;
    }

    public int getGraphicsQueueFamilyIndex() {
        return this.graphicsQueueFamilyIndex;
    }

    public int getTransferQueueFamilyIndex() {
        return this.transferQueueFamilyIndex;
    }
}
