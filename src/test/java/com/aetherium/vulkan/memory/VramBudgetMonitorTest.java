package com.aetherium.vulkan.memory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("VramBudgetMonitor & VramHeapBudget Test Suite")
class VramBudgetMonitorTest {

    @Test
    @DisplayName("VramHeapBudget calculates saturation and detects memory pressure")
    void testHeapBudgetCalculation() {
        long eightGb = 8L * 1024L * 1024L * 1024L;
        long fourGb = 4L * 1024L * 1024L * 1024L;
        long sevenGb = 7L * 1024L * 1024L * 1024L;

        VramHeapBudget normalHeap = new VramHeapBudget(0, eightGb, fourGb, 0.50);
        assertEquals(0, normalHeap.heapIndex());
        assertEquals(eightGb, normalHeap.budgetBytes());
        assertEquals(fourGb, normalHeap.usageBytes());
        assertEquals(0.50, normalHeap.saturationRatio(), 0.0001);
        assertFalse(normalHeap.isPressured(0.80));

        VramHeapBudget pressuredHeap = new VramHeapBudget(1, eightGb, sevenGb, 0.875);
        assertEquals(1, pressuredHeap.heapIndex());
        assertEquals(eightGb, pressuredHeap.budgetBytes());
        assertEquals(sevenGb, pressuredHeap.usageBytes());
        assertEquals(0.875, pressuredHeap.saturationRatio(), 0.0001);
        assertTrue(pressuredHeap.isPressured(0.80));
        assertTrue(pressuredHeap.isPressured(0.85));
        assertFalse(pressuredHeap.isPressured(0.90));
    }

    @Test
    @DisplayName("VramHeapBudget rejects negative parameters")
    void testInvalidHeapBudgetArguments() {
        assertThrows(IllegalArgumentException.class, () -> new VramHeapBudget(-1, 1000L, 500L, 0.5));
        assertThrows(IllegalArgumentException.class, () -> new VramHeapBudget(0, -1000L, 500L, 0.5));
        assertThrows(IllegalArgumentException.class, () -> new VramHeapBudget(0, 1000L, -500L, 0.5));
    }

    @Test
    @DisplayName("VramBudgetMonitor constructor guards against null physical device")
    void testMonitorNullGuard() {
        assertThrows(IllegalArgumentException.class, () -> new VramBudgetMonitor(null, true));
    }
}
