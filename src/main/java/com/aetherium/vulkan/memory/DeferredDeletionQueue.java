package com.aetherium.vulkan.memory;

import org.lwjgl.util.vma.Vma;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Iterator;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;

/**
 * Centralized deferred deletion queue holding retired AreaBuffer segments and buffer handles
 * until timeline semaphores confirm all in-flight GPU frames have completed execution.
 * Enforces PRD Anti-Pattern 10 (zero memory leaks / JNI pointer safety).
 */
public final class DeferredDeletionQueue {

    private static final Logger LOGGER = LoggerFactory.getLogger(DeferredDeletionQueue.class);

    private final Queue<PendingDeletionEntry> pendingQueue = new ConcurrentLinkedQueue<>();

    public DeferredDeletionQueue() {
    }

    /**
     * Enqueues a VkBuffer and VmaAllocation pair for deferred destruction.
     */
    public void enqueueBuffer(long vkBuffer, long vmaAllocation, long retireTimelineValue) {
        if (vkBuffer != VK_NULL_HANDLE) {
            this.pendingQueue.add(PendingDeletionEntry.forBuffer(vkBuffer, vmaAllocation, retireTimelineValue));
            LOGGER.trace("Enqueued deferred buffer destruction [buffer=0x{}, retireTimeline={}]",
                    Long.toHexString(vkBuffer), retireTimelineValue);
        }
    }

    /**
     * Enqueues an AreaAllocation segment for deferred release to its parent pool.
     */
    public void enqueueAllocation(AreaAllocation allocation, long retireTimelineValue) {
        if (allocation != null) {
            this.pendingQueue.add(PendingDeletionEntry.forAllocation(allocation, retireTimelineValue));
            LOGGER.trace("Enqueued deferred AreaAllocation release [offset={}, size={}, retireTimeline={}]",
                    allocation.bufferOffset(), allocation.size(), retireTimelineValue);
        }
    }

    /**
     * Enqueues an arbitrary cleanup task for deferred execution.
     */
    public void enqueueAction(Runnable action, long retireTimelineValue) {
        if (action != null) {
            this.pendingQueue.add(PendingDeletionEntry.forAction(action, retireTimelineValue));
        }
    }

    /**
     * Drains all queued entries whose target timeline values have completed on the GPU.
     *
     * @param completedTimelineValue The highest timeline semaphore value signaled as completed.
     * @param vmaAllocator           Native VmaAllocator handle for buffer destruction.
     * @return Number of retired entries processed.
     */
    public int drain(long completedTimelineValue, long vmaAllocator) {
        int retiredCount = 0;
        Iterator<PendingDeletionEntry> it = this.pendingQueue.iterator();

        while (it.hasNext()) {
            PendingDeletionEntry entry = it.next();
            if (entry.retireTimelineValue() <= completedTimelineValue) {
                it.remove();
                executeDeletion(entry, vmaAllocator);
                retiredCount++;
            }
        }

        if (retiredCount > 0) {
            LOGGER.debug("Deferred deletion queue drained {} retired resources (timeline={})",
                    retiredCount, completedTimelineValue);
        }

        return retiredCount;
    }

    /**
     * Forcibly releases all remaining pending resources regardless of timeline values.
     * Called during context teardown.
     */
    public int flushAll(long vmaAllocator) {
        int count = 0;
        PendingDeletionEntry entry;
        while ((entry = this.pendingQueue.poll()) != null) {
            executeDeletion(entry, vmaAllocator);
            count++;
        }
        LOGGER.info("Deferred deletion queue flushed {} resources during shutdown", count);
        return count;
    }

    private void executeDeletion(PendingDeletionEntry entry, long vmaAllocator) {
        try {
            if (entry.vkBuffer() != VK_NULL_HANDLE && vmaAllocator != VK_NULL_HANDLE) {
                LOGGER.trace("Deferred destroying VkBuffer [0x{}]...", Long.toHexString(entry.vkBuffer()));
                Vma.vmaDestroyBuffer(vmaAllocator, entry.vkBuffer(), entry.vmaAllocation());
            }
            if (entry.allocation() != null) {
                LOGGER.trace("Deferred freeing AreaAllocation [offset={}, size={}]...",
                        entry.allocation().bufferOffset(), entry.allocation().size());
                entry.allocation().parent().free(entry.allocation());
            }
            if (entry.customAction() != null) {
                entry.customAction().run();
            }
        } catch (Exception e) {
            LOGGER.error("Failed to execute deferred resource deletion: {}", e.getMessage(), e);
        }
    }

    public int getPendingCount() {
        return this.pendingQueue.size();
    }

    public boolean isEmpty() {
        return this.pendingQueue.isEmpty();
    }
}
