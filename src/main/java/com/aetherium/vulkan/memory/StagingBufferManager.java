package com.aetherium.vulkan.memory;

import com.aetherium.utils.VulkanUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.LongBuffer;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;

/**
 * Manages a persistently-mapped 64MB circular staging ring buffer for asynchronous
 * host-to-device geometry and texture transfers.
 */
public final class StagingBufferManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(StagingBufferManager.class);
    public static final long DEFAULT_STAGING_CAPACITY = 64L * 1024L * 1024L; // 64 MB

    private final long capacity;
    private long vkBuffer = VK_NULL_HANDLE;
    private long vmaAllocation = VK_NULL_HANDLE;
    private long mappedAddress = 0L;

    private final AtomicLong head = new AtomicLong(0L);
    private final AtomicLong tail = new AtomicLong(0L);
    private final Queue<StagingAllocation> inFlightAllocations = new ConcurrentLinkedQueue<>();

    public StagingBufferManager() {
        this(DEFAULT_STAGING_CAPACITY);
    }

    public StagingBufferManager(long capacity) {
        if (capacity <= 0L || (capacity & 15L) != 0L) {
            throw new IllegalArgumentException("Staging capacity must be positive and 16-byte aligned: " + capacity);
        }
        this.capacity = capacity;
    }

    /**
     * Testing constructor allowing injection of a simulated or off-heap mapped pointer.
     */
    public StagingBufferManager(long capacity, long mappedAddress) {
        this(capacity);
        if (mappedAddress == 0L) {
            throw new IllegalArgumentException("mappedAddress cannot be zero/null");
        }
        this.mappedAddress = mappedAddress;
    }

    /**
     * Initializes the persistently-mapped staging buffer via VMA.
     *
     * @param vmaAllocator Native handle to VmaAllocator.
     */
    public void init(long vmaAllocator) {
        if (this.vkBuffer != VK_NULL_HANDLE) {
            LOGGER.warn("StagingBufferManager is already initialized.");
            return;
        }

        LOGGER.info("Creating 64MB persistent staging ring buffer (capacity={} bytes)...", this.capacity);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkBufferCreateInfo bufferInfo = VkBufferCreateInfo.calloc(stack)
                    .sType(VK10.VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                    .size(this.capacity)
                    .usage(VK10.VK_BUFFER_USAGE_TRANSFER_SRC_BIT)
                    .sharingMode(VK10.VK_SHARING_MODE_EXCLUSIVE);

            VmaAllocationCreateInfo allocInfo = VmaAllocationCreateInfo.calloc(stack)
                    .usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_HOST)
                    .flags(Vma.VMA_ALLOCATION_CREATE_MAPPED_BIT | Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT);

            LongBuffer pBuffer = stack.mallocLong(1);
            PointerBuffer pAllocation = stack.mallocPointer(1);
            VmaAllocationInfo allocationInfo = VmaAllocationInfo.calloc(stack);

            int result = Vma.vmaCreateBuffer(vmaAllocator, bufferInfo, allocInfo, pBuffer, pAllocation, allocationInfo);
            VulkanUtils.checkVk(result, "vmaCreateBuffer (StagingBufferRing)");

            this.vkBuffer = pBuffer.get(0);
            this.vmaAllocation = pAllocation.get(0);
            this.mappedAddress = allocationInfo.pMappedData();

            if (this.mappedAddress == 0L) {
                throw new IllegalStateException("VMA persistently-mapped pointer is null for staging buffer.");
            }

            LOGGER.info("Staging ring buffer created [buffer=0x{}, alloc=0x{}, mappedPtr=0x{}]",
                    Long.toHexString(this.vkBuffer), Long.toHexString(this.vmaAllocation), Long.toHexString(this.mappedAddress));
        }
    }

    /**
     * Reserves a contiguous slice of staging memory for host data upload.
     *
     * @param requestedSize      Size of payload to write.
     * @param batchTimelineValue Timeline semaphore counter target for the copy batch.
     * @return Immutable staging allocation token with memory pointers.
     */
    public synchronized StagingAllocation reserve(long requestedSize, long batchTimelineValue) {
        if (this.mappedAddress == 0L) {
            throw new IllegalStateException("Staging buffer memory is not mapped (init must be called before reserve).");
        }
        if (requestedSize <= 0) {
            throw new IllegalArgumentException("requestedSize must be positive: " + requestedSize);
        }
        if (requestedSize > this.capacity) {
            throw new IllegalArgumentException("Requested size " + requestedSize + " exceeds entire staging capacity " + this.capacity);
        }

        // If the ring buffer is completely drained of in-flight work, reset head and tail to offset 0
        if (this.inFlightAllocations.isEmpty()) {
            this.head.set(0L);
            this.tail.set(0L);
        }

        long alignedSize = VmaManager.alignToCacheLine(requestedSize);
        long currentHead = this.head.get();
        long currentTail = this.tail.get();
        long allocOffset;

        if (currentHead >= currentTail) {
            if (currentHead + alignedSize <= this.capacity) {
                allocOffset = currentHead;
                this.head.set(currentHead + alignedSize);
            } else {
                // Must wrap around to offset 0
                if (alignedSize < currentTail) {
                    allocOffset = 0L;
                    this.head.set(alignedSize);
                    LOGGER.debug("Staging ring wrapped around to offset 0 (alignedSize={}, tail={})", alignedSize, currentTail);
                } else {
                    throw new IllegalStateException(String.format(
                            "Staging buffer overflow on wrap-around! Required: %d bytes, Available: %d bytes (tail=%d, head=%d)",
                            alignedSize, currentTail, currentTail, currentHead));
                }
            }
        } else {
            // Head has wrapped around and is behind tail: available space is (tail - head)
            long available = currentTail - currentHead;
            if (alignedSize < available) {
                allocOffset = currentHead;
                this.head.set(currentHead + alignedSize);
            } else {
                throw new IllegalStateException(String.format(
                        "Staging buffer overflow! Required: %d bytes, Available: %d bytes (head=%d, tail=%d)",
                        alignedSize, available, currentHead, currentTail));
            }
        }

        long hostPointer = this.mappedAddress + allocOffset;
        StagingAllocation alloc = new StagingAllocation(allocOffset, hostPointer, alignedSize, batchTimelineValue);
        this.inFlightAllocations.add(alloc);
        return alloc;
    }

    /**
     * Asynchronously advances the ring buffer tail pointer when GPU copy operations complete.
     *
     * @param completedTimelineValue The highest timeline semaphore value reported as complete.
     */
    public synchronized void advanceTail(long completedTimelineValue) {
        while (!this.inFlightAllocations.isEmpty()) {
            StagingAllocation peek = this.inFlightAllocations.peek();
            if (peek.batchTimelineValue() <= completedTimelineValue) {
                StagingAllocation completed = this.inFlightAllocations.poll();
                long newTail = (completed.bufferOffset() + completed.size()) % this.capacity;
                this.tail.set(newTail);
                LOGGER.trace("Staging tail advanced to {} (completed timeline={})", newTail, completed.batchTimelineValue());
            } else {
                break;
            }
        }

        // Reset to offset 0 when all in-flight work has completed to prevent idle fragmentation
        if (this.inFlightAllocations.isEmpty()) {
            this.head.set(0L);
            this.tail.set(0L);
        }
    }

    /**
     * Flushes mapped host memory if the staging buffer is allocated on non-coherent host memory.
     */
    public void flushAllocation(long vmaAllocator, long offset, long size) {
        if (this.vmaAllocation != VK_NULL_HANDLE && vmaAllocator != VK_NULL_HANDLE) {
            Vma.vmaFlushAllocation(vmaAllocator, this.vmaAllocation, offset, size);
        }
    }

    /**
     * Records a buffer copy command transfer from the staging ring to device-local memory.
     */
    public void recordCopy(VkCommandBuffer cmd, long srcOffset, long dstBuffer, long dstOffset, long size) {
        Objects.requireNonNull(cmd, "VkCommandBuffer cannot be null");
        if (this.vkBuffer == VK_NULL_HANDLE) {
            throw new IllegalStateException("Staging buffer has not been initialized!");
        }
        if (dstBuffer == VK_NULL_HANDLE) {
            throw new IllegalArgumentException("dstBuffer handle cannot be null/zero");
        }
        if (size <= 0L) {
            throw new IllegalArgumentException("size must be positive: " + size);
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkBufferCopy.Buffer copyRegion = VkBufferCopy.calloc(1, stack)
                    .srcOffset(srcOffset)
                    .dstOffset(dstOffset)
                    .size(size);

            VK10.vkCmdCopyBuffer(cmd, this.vkBuffer, dstBuffer, copyRegion);
        }
    }

    /**
     * Destroys the persistent staging buffer and releases VMA resources.
     */
    public void destroy(long vmaAllocator) {
        if (this.vkBuffer != VK_NULL_HANDLE && vmaAllocator != VK_NULL_HANDLE) {
            LOGGER.info("Destroying staging ring buffer [0x{}]...", Long.toHexString(this.vkBuffer));
            Vma.vmaDestroyBuffer(vmaAllocator, this.vkBuffer, this.vmaAllocation);
            this.vkBuffer = VK_NULL_HANDLE;
            this.vmaAllocation = VK_NULL_HANDLE;
            this.mappedAddress = 0L;
            this.head.set(0L);
            this.tail.set(0L);
            this.inFlightAllocations.clear();
        }
    }

    public long getCapacity() {
        return this.capacity;
    }

    public long getVkBuffer() {
        return this.vkBuffer;
    }

    public long getVmaAllocation() {
        return this.vmaAllocation;
    }

    public long getMappedAddress() {
        return this.mappedAddress;
    }

    public long getHead() {
        return this.head.get();
    }

    public long getTail() {
        return this.tail.get();
    }
}
