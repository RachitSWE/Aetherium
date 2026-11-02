package com.aetherium.vulkan.memory;

import org.lwjgl.util.vma.Vma;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;

import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;

/**
 * Bounded buffer reuse pool caching up to 8 freed device-local buffer handles across
 * standard size bins to eradicate driver allocation overhead during continuous chunk updates.
 */
public final class BufferReusePool {

    private static final Logger LOGGER = LoggerFactory.getLogger(BufferReusePool.class);
    public static final int MAX_POOL_CAPACITY = 8;

    private final int maxCapacity;
    private final Map<BufferSizeBin, Queue<PooledBuffer>> bins = new EnumMap<>(BufferSizeBin.class);
    private int currentSize = 0;

    public BufferReusePool() {
        this(MAX_POOL_CAPACITY);
    }

    public BufferReusePool(int maxCapacity) {
        if (maxCapacity <= 0) {
            throw new IllegalArgumentException("maxCapacity must be positive: " + maxCapacity);
        }
        this.maxCapacity = maxCapacity;
        for (BufferSizeBin bin : BufferSizeBin.values()) {
            this.bins.put(bin, new ArrayDeque<>());
        }
    }

    /**
     * Attempts to acquire a cached buffer matching the requested size bin.
     *
     * @param bin The desired BufferSizeBin.
     * @return Optional containing a reused PooledBuffer, or empty if no matching buffer is cached.
     */
    public synchronized Optional<PooledBuffer> acquire(BufferSizeBin bin) {
        Objects.requireNonNull(bin, "bin cannot be null");
        Queue<PooledBuffer> queue = this.bins.get(bin);
        if (queue != null && !queue.isEmpty()) {
            PooledBuffer buffer = queue.poll();
            this.currentSize--;
            LOGGER.debug("Reused cached buffer from pool [bin={}, buffer=0x{}, remainingPoolSize={}]",
                    bin.getDisplayName(), Long.toHexString(buffer.vkBuffer()), this.currentSize);
            return Optional.of(buffer);
        }
        return Optional.empty();
    }

    /**
     * Releases a freed buffer back to the reuse pool, or immediately destroys it if pool is full.
     *
     * @param buffer PooledBuffer token.
     * @param vmaAllocator Native handle to VmaAllocator for immediate destruction if rejected.
     */
    public synchronized void release(PooledBuffer buffer, long vmaAllocator) {
        Objects.requireNonNull(buffer, "buffer cannot be null");

        if (this.currentSize < this.maxCapacity) {
            Queue<PooledBuffer> queue = this.bins.get(buffer.bin());
            queue.add(buffer);
            this.currentSize++;
            LOGGER.debug("Returned buffer to reuse pool [bin={}, buffer=0x{}, poolSize={}/{}]",
                    buffer.bin().getDisplayName(), Long.toHexString(buffer.vkBuffer()), this.currentSize, this.maxCapacity);
        } else {
            LOGGER.debug("Reuse pool full ({}/{}), immediately destroying buffer [0x{}]...",
                    this.currentSize, this.maxCapacity, Long.toHexString(buffer.vkBuffer()));
            if (buffer.vkBuffer() != VK_NULL_HANDLE && vmaAllocator != VK_NULL_HANDLE) {
                Vma.vmaDestroyBuffer(vmaAllocator, buffer.vkBuffer(), buffer.vmaAllocation());
            }
        }
    }

    /**
     * Destroys all currently cached buffers via VMA and empties the reuse pool.
     * Called during context teardown or under critical VRAM memory pressure.
     */
    public synchronized int evictAll(long vmaAllocator) {
        int destroyedCount = 0;
        for (Map.Entry<BufferSizeBin, Queue<PooledBuffer>> entry : this.bins.entrySet()) {
            Queue<PooledBuffer> queue = entry.getValue();
            while (!queue.isEmpty()) {
                PooledBuffer buf = queue.poll();
                if (buf.vkBuffer() != VK_NULL_HANDLE && vmaAllocator != VK_NULL_HANDLE) {
                    Vma.vmaDestroyBuffer(vmaAllocator, buf.vkBuffer(), buf.vmaAllocation());
                    destroyedCount++;
                }
            }
        }
        this.currentSize = 0;
        LOGGER.info("Evicted and destroyed {} cached buffers from reuse pool", destroyedCount);
        return destroyedCount;
    }

    public synchronized int size() {
        return this.currentSize;
    }

    public int getMaxCapacity() {
        return this.maxCapacity;
    }

    public synchronized boolean isEmpty() {
        return this.currentSize == 0;
    }

    public synchronized int getBinCount(BufferSizeBin bin) {
        Objects.requireNonNull(bin, "bin cannot be null");
        Queue<PooledBuffer> q = this.bins.get(bin);
        return q != null ? q.size() : 0;
    }
}
