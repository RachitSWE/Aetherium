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
import org.lwjgl.vulkan.VkBufferDeviceAddressInfo;
import org.lwjgl.vulkan.VkDevice;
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
 * Layer 2 device-local sub-allocation pool in the Three-Layer Buffer Hierarchy.
 * Allocates with VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT and caches the 64-bit GPU virtual address.
 * Employs a best-fit segment list with bidirectional coalescing to minimize VRAM fragmentation.
 */
public final class AreaBuffer {

    private static final Logger LOGGER = LoggerFactory.getLogger(AreaBuffer.class);
    public static final long DEFAULT_AREA_CAPACITY = 64L * 1024L * 1024L; // 64 MB

    private final long capacity;
    private final int graphicsQueueFamilyIndex;
    private final int transferQueueFamilyIndex;

    private long vkBuffer = VK_NULL_HANDLE;
    private long vmaAllocation = VK_NULL_HANDLE;
    private long baseDeviceAddress = 0L;

    private final List<BufferSegment> segments = new ArrayList<>();
    private long allocatedBytes = 0L;

    public AreaBuffer() {
        this(DEFAULT_AREA_CAPACITY, -1, -1);
    }

    public AreaBuffer(long capacity) {
        this(capacity, -1, -1);
    }

    public AreaBuffer(long capacity, int graphicsQueueFamilyIndex, int transferQueueFamilyIndex) {
        this(capacity, 0L, graphicsQueueFamilyIndex, transferQueueFamilyIndex);
    }

    /**
     * Testing constructor allowing injection of a simulated or off-heap base GPU device address.
     */
    public AreaBuffer(long capacity, long baseDeviceAddress) {
        this(capacity, baseDeviceAddress, -1, -1);
    }

    public AreaBuffer(long capacity, long baseDeviceAddress, int graphicsQueueFamilyIndex, int transferQueueFamilyIndex) {
        if (capacity <= 0L || (capacity & 15L) != 0L) {
            throw new IllegalArgumentException("AreaBuffer capacity must be positive and 16-byte aligned: " + capacity);
        }
        if (baseDeviceAddress < 0L) {
            throw new IllegalArgumentException("baseDeviceAddress cannot be negative: " + baseDeviceAddress);
        }
        this.capacity = capacity;
        this.baseDeviceAddress = baseDeviceAddress;
        this.graphicsQueueFamilyIndex = graphicsQueueFamilyIndex;
        this.transferQueueFamilyIndex = transferQueueFamilyIndex;

        // Initialize free list with a single whole-buffer segment
        this.segments.add(new BufferSegment(0L, capacity, false));
    }

    /**
     * Initializes the device-local AreaBuffer via VMA with BDA and concurrent queue sharing.
     */
    public void init(VkDevice device, long vmaAllocator) {
        Objects.requireNonNull(device, "VkDevice cannot be null");
        if (vmaAllocator == VK_NULL_HANDLE) {
            throw new IllegalArgumentException("vmaAllocator cannot be VK_NULL_HANDLE");
        }
        if (this.vkBuffer != VK_NULL_HANDLE) {
            LOGGER.warn("AreaBuffer is already initialized.");
            return;
        }

        LOGGER.info("Creating AreaBuffer (capacity={} bytes, graphicsFamily={}, transferFamily={})...",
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
            VulkanUtils.checkVk(result, "vmaCreateBuffer (AreaBuffer)");

            this.vkBuffer = pBuffer.get(0);
            this.vmaAllocation = pAllocation.get(0);

            // Query and cache 64-bit Buffer Device Address (BDA)
            VkBufferDeviceAddressInfo addrInfo = VkBufferDeviceAddressInfo.calloc(stack)
                    .sType(VK12.VK_STRUCTURE_TYPE_BUFFER_DEVICE_ADDRESS_INFO)
                    .buffer(this.vkBuffer);

            this.baseDeviceAddress = VK12.vkGetBufferDeviceAddress(device, addrInfo);
            if (this.baseDeviceAddress == 0L) {
                LOGGER.warn("vkGetBufferDeviceAddress returned 0 for AreaBuffer [0x{}]", Long.toHexString(this.vkBuffer));
            } else {
                LOGGER.info("AreaBuffer created [buffer=0x{}, alloc=0x{}, BDA=0x{}]",
                        Long.toHexString(this.vkBuffer), Long.toHexString(this.vmaAllocation), Long.toHexString(this.baseDeviceAddress));
            }
        }
    }

    /**
     * Allocates a contiguous slice of memory using best-fit free-list sub-allocation.
     *
     * @param requestedSize Requested size in bytes.
     * @return Layer 3 AreaAllocation handle with 64-bit GPU virtual address.
     */
    public synchronized AreaAllocation allocate(long requestedSize) {
        if (requestedSize <= 0L) {
            throw new IllegalArgumentException("requestedSize must be positive: " + requestedSize);
        }

        long alignedSize = VmaManager.alignToCacheLine(requestedSize);
        if (alignedSize > (this.capacity - this.allocatedBytes)) {
            throw new IllegalStateException(String.format(
                    "Insufficient memory in AreaBuffer! Requested: %d bytes, Available: %d bytes",
                    alignedSize, (this.capacity - this.allocatedBytes)));
        }

        int bestIndex = -1;
        long bestSize = Long.MAX_VALUE;

        // Best-fit search: find smallest free segment that can accommodate alignedSize
        for (int i = 0; i < this.segments.size(); i++) {
            BufferSegment s = this.segments.get(i);
            if (!s.occupied() && s.size() >= alignedSize && s.size() < bestSize) {
                bestIndex = i;
                bestSize = s.size();
                if (s.size() == alignedSize) {
                    break; // Exact fit
                }
            }
        }

        if (bestIndex == -1) {
            throw new IllegalStateException(String.format(
                    "AreaBuffer memory fragmented! Requested: %d bytes (aligned), Total free: %d bytes",
                    alignedSize, (this.capacity - this.allocatedBytes)));
        }

        BufferSegment candidate = this.segments.get(bestIndex);
        long offset = candidate.offset();

        if (candidate.size() == alignedSize) {
            BufferSegment allocated = candidate.withOccupied(true);
            this.segments.set(bestIndex, allocated);
            this.allocatedBytes += alignedSize;
        } else {
            BufferSegment allocated = new BufferSegment(offset, alignedSize, true);
            BufferSegment remainder = new BufferSegment(offset + alignedSize, candidate.size() - alignedSize, false);
            this.segments.set(bestIndex, allocated);
            this.segments.add(bestIndex + 1, remainder);
            this.allocatedBytes += alignedSize;
        }

        long gpuAddress = this.baseDeviceAddress != 0L ? (this.baseDeviceAddress + offset) : 0L;
        return new AreaAllocation(this, offset, alignedSize, gpuAddress);
    }

    /**
     * Releases an allocated segment and merges adjacent free segments immediately.
     *
     * @param allocation The AreaAllocation handle to release.
     */
    public synchronized void free(AreaAllocation allocation) {
        Objects.requireNonNull(allocation, "allocation cannot be null");
        if (allocation.parent() != this) {
            throw new IllegalArgumentException("Allocation does not belong to this AreaBuffer: " + allocation);
        }

        int index = -1;
        for (int i = 0; i < this.segments.size(); i++) {
            BufferSegment s = this.segments.get(i);
            if (s.offset() == allocation.bufferOffset() && s.size() == allocation.size() && s.occupied()) {
                index = i;
                break;
            }
        }

        if (index == -1) {
            throw new IllegalArgumentException("Segment not found or already freed: " + allocation);
        }

        BufferSegment freed = new BufferSegment(allocation.bufferOffset(), allocation.size(), false);
        this.segments.set(index, freed);
        this.allocatedBytes -= allocation.size();

        // Coalesce with succeeding segment if free
        if (index + 1 < this.segments.size() && !this.segments.get(index + 1).occupied()) {
            BufferSegment next = this.segments.remove(index + 1);
            freed = new BufferSegment(freed.offset(), freed.size() + next.size(), false);
            this.segments.set(index, freed);
        }

        // Coalesce with preceding segment if free
        if (index - 1 >= 0 && !this.segments.get(index - 1).occupied()) {
            BufferSegment prev = this.segments.remove(index - 1);
            freed = new BufferSegment(prev.offset(), prev.size() + freed.size(), false);
            this.segments.set(index - 1, freed);
        }
    }

    /**
     * Calculates the memory fragmentation ratio in range [0.0, 1.0].
     */
    public synchronized double getFragmentationRatio() {
        long totalFree = this.capacity - this.allocatedBytes;
        if (totalFree == 0L) {
            return 0.0;
        }

        long largestFree = 0L;
        for (BufferSegment s : this.segments) {
            if (!s.occupied() && s.size() > largestFree) {
                largestFree = s.size();
            }
        }

        return 1.0 - ((double) largestFree / (double) totalFree);
    }

    /**
     * Destroys the AreaBuffer and releases VMA resources.
     */
    public void destroy(long vmaAllocator) {
        if (this.vkBuffer != VK_NULL_HANDLE && vmaAllocator != VK_NULL_HANDLE) {
            LOGGER.info("Destroying AreaBuffer [0x{}]...", Long.toHexString(this.vkBuffer));
            Vma.vmaDestroyBuffer(vmaAllocator, this.vkBuffer, this.vmaAllocation);
            this.vkBuffer = VK_NULL_HANDLE;
            this.vmaAllocation = VK_NULL_HANDLE;
            this.baseDeviceAddress = 0L;
            this.segments.clear();
            this.segments.add(new BufferSegment(0L, this.capacity, false));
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

    public synchronized int getSegmentCount() {
        return this.segments.size();
    }

    public synchronized List<BufferSegment> getSegmentsSnapshot() {
        return Collections.unmodifiableList(new ArrayList<>(this.segments));
    }

    public long getVkBuffer() {
        return this.vkBuffer;
    }

    public long getVmaAllocation() {
        return this.vmaAllocation;
    }

    public long getBaseDeviceAddress() {
        return this.baseDeviceAddress;
    }

    public int getGraphicsQueueFamilyIndex() {
        return this.graphicsQueueFamilyIndex;
    }

    public int getTransferQueueFamilyIndex() {
        return this.transferQueueFamilyIndex;
    }
}
