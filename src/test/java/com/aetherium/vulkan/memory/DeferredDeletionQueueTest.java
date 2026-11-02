package com.aetherium.vulkan.memory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("DeferredDeletionQueue Timeline Retirement Test Suite")
class DeferredDeletionQueueTest {

    @Test
    @DisplayName("drain only executes actions whose timeline value is reached or exceeded")
    void testDrainTimelineProgression() {
        DeferredDeletionQueue queue = new DeferredDeletionQueue();
        assertTrue(queue.isEmpty());
        assertEquals(0, queue.getPendingCount());

        AtomicBoolean task1Executed = new AtomicBoolean(false);
        AtomicBoolean task2Executed = new AtomicBoolean(false);
        AtomicBoolean task3Executed = new AtomicBoolean(false);

        queue.enqueueAction(() -> task1Executed.set(true), 1L);
        queue.enqueueAction(() -> task2Executed.set(true), 2L);
        queue.enqueueAction(() -> task3Executed.set(true), 5L);

        assertEquals(3, queue.getPendingCount());

        // Drain at timeline 1: only task 1 executes
        int drained = queue.drain(1L, 0L);
        assertEquals(1, drained);
        assertTrue(task1Executed.get());
        assertFalse(task2Executed.get());
        assertFalse(task3Executed.get());
        assertEquals(2, queue.getPendingCount());

        // Drain at timeline 3: task 2 executes (timeline 2 <= 3)
        drained = queue.drain(3L, 0L);
        assertEquals(1, drained);
        assertTrue(task2Executed.get());
        assertFalse(task3Executed.get());
        assertEquals(1, queue.getPendingCount());

        // Drain at timeline 5: task 3 executes
        drained = queue.drain(5L, 0L);
        assertEquals(1, drained);
        assertTrue(task3Executed.get());
        assertTrue(queue.isEmpty());
    }

    @Test
    @DisplayName("Deferred AreaAllocation release frees segment back to parent pool upon drain")
    void testDeferredAreaAllocationRelease() {
        DeferredDeletionQueue queue = new DeferredDeletionQueue();
        AreaBuffer buffer = new AreaBuffer(1024L, 0x80000000L);

        AreaAllocation alloc = buffer.allocate(256L);
        assertEquals(256L, buffer.getAllocatedBytes());

        queue.enqueueAllocation(alloc, 10L);
        assertEquals(1, queue.getPendingCount());

        // At timeline 5: not yet retired
        queue.drain(5L, 0L);
        assertEquals(256L, buffer.getAllocatedBytes());

        // At timeline 10: retired and freed!
        queue.drain(10L, 0L);
        assertEquals(0L, buffer.getAllocatedBytes());
        assertEquals(1024L, buffer.getFreeBytes());
        assertTrue(queue.isEmpty());
    }

    @Test
    @DisplayName("flushAll drains all queued actions immediately regardless of timeline value")
    void testFlushAll() {
        DeferredDeletionQueue queue = new DeferredDeletionQueue();
        AtomicBoolean task1 = new AtomicBoolean(false);
        AtomicBoolean task2 = new AtomicBoolean(false);

        queue.enqueueAction(() -> task1.set(true), 100L);
        queue.enqueueAction(() -> task2.set(true), 500L);

        assertEquals(2, queue.getPendingCount());
        int flushed = queue.flushAll(0L);

        assertEquals(2, flushed);
        assertTrue(task1.get());
        assertTrue(task2.get());
        assertTrue(queue.isEmpty());
    }
}
