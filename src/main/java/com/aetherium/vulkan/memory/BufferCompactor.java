package com.aetherium.vulkan.memory;

import com.aetherium.utils.VulkanUtils;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;

/**
 * Asynchronous defragmentation compactor for geometry AreaBuffers.
 * Detects fragmentation, plans contiguous relocation moves, records DMA copy commands on transfer queues,
 * and polls timeline semaphores without blocking the CPU or main render thread.
 */
public final class BufferCompactor {

    private static final Logger LOGGER = LoggerFactory.getLogger(BufferCompactor.class);
    public static final double DEFAULT_FRAGMENTATION_THRESHOLD = 0.40; // 40%

    private BufferCompactor() {
    }

    /**
     * Evaluates whether an AreaBuffer requires compaction based on its fragmentation ratio.
     *
     * @param buffer AreaBuffer instance to inspect.
     * @param threshold Fragmentation threshold in range [0.0, 1.0].
     * @return True if compaction should be scheduled, false otherwise.
     */
    public static boolean shouldCompact(AreaBuffer buffer, double threshold) {
        Objects.requireNonNull(buffer, "buffer cannot be null");
        if (buffer.getAllocatedBytes() == 0L || buffer.getFreeBytes() == 0L) {
            return false;
        }
        return buffer.getFragmentationRatio() >= threshold;
    }

    /**
     * Generates a contiguous compaction plan relocating active allocations starting from offset 0.
     *
     * @param activeAllocations List of currently active AreaAllocation handles in the source buffer.
     * @return List of CompactionMove relocation instructions.
     */
    public static List<CompactionMove> planCompaction(List<AreaAllocation> activeAllocations) {
        Objects.requireNonNull(activeAllocations, "activeAllocations cannot be null");
        if (activeAllocations.isEmpty()) {
            return List.of();
        }

        // Sort active allocations by buffer offset ascending
        List<AreaAllocation> sorted = new ArrayList<>(activeAllocations);
        sorted.sort(Comparator.comparingLong(AreaAllocation::bufferOffset));

        List<CompactionMove> moves = new ArrayList<>(sorted.size());
        long currentDstOffset = 0L;

        for (AreaAllocation alloc : sorted) {
            moves.add(new CompactionMove(alloc, currentDstOffset, alloc.size()));
            currentDstOffset += alloc.size();
        }

        LOGGER.debug("Compaction planned: {} active allocations condensed to {} contiguous bytes",
                sorted.size(), currentDstOffset);
        return moves;
    }

    /**
     * Records contiguous vkCmdCopyBuffer commands from the source buffer to the destination buffer.
     */
    public static void recordCompactionCopies(VkCommandBuffer cmd, long srcVkBuffer, long dstVkBuffer,
                                             List<CompactionMove> moves) {
        if (srcVkBuffer == VK_NULL_HANDLE || dstVkBuffer == VK_NULL_HANDLE) {
            throw new IllegalArgumentException("Source and destination buffer handles cannot be VK_NULL_HANDLE");
        }
        Objects.requireNonNull(cmd, "VkCommandBuffer cannot be null");
        Objects.requireNonNull(moves, "moves cannot be null");
        if (moves.isEmpty()) {
            return;
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            for (CompactionMove move : moves) {
                VkBufferCopy.Buffer copyRegion = VkBufferCopy.calloc(1, stack)
                        .srcOffset(move.sourceAllocation().bufferOffset())
                        .dstOffset(move.newBufferOffset())
                        .size(move.size());

                VK10.vkCmdCopyBuffer(cmd, srcVkBuffer, dstVkBuffer, copyRegion);
            }
        }
    }

    /**
     * Non-blocking query checking if the DMA copy batch has completed on the GPU via timeline semaphore.
     *
     * @param device Native VkDevice handle.
     * @param timelineSemaphore Native VkSemaphore timeline handle.
     * @param targetTimelineValue Timeline semaphore counter target value.
     * @return True if completed (target reached or exceeded), false if still in flight.
     */
    public static boolean isCompactionComplete(VkDevice device, long timelineSemaphore, long targetTimelineValue) {
        Objects.requireNonNull(device, "device cannot be null");
        if (timelineSemaphore == VK_NULL_HANDLE) {
            throw new IllegalArgumentException("timelineSemaphore cannot be VK_NULL_HANDLE");
        }
        if (targetTimelineValue < 0L) {
            throw new IllegalArgumentException("targetTimelineValue cannot be negative: " + targetTimelineValue);
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer pValue = stack.mallocLong(1);
            int result = VK12.vkGetSemaphoreCounterValue(device, timelineSemaphore, pValue);
            VulkanUtils.checkVk(result, "vkGetSemaphoreCounterValue");

            long currentValue = pValue.get(0);
            return currentValue >= targetTimelineValue;
        }
    }

    /**
     * Applies the compaction plan to a newly allocated destination AreaBuffer, producing updated handles.
     */
    public static List<AreaAllocation> applyCompaction(AreaBuffer dstBuffer, List<CompactionMove> moves) {
        Objects.requireNonNull(dstBuffer, "dstBuffer cannot be null");
        Objects.requireNonNull(moves, "moves cannot be null");

        List<AreaAllocation> newAllocations = new ArrayList<>(moves.size());
        for (CompactionMove move : moves) {
            AreaAllocation newAlloc = dstBuffer.allocate(move.size());
            newAllocations.add(newAlloc);
        }

        return newAllocations;
    }
}
