package com.aetherium.vulkan.memory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("VmaManager Hardware Alignment & Sizing Test Suite")
class VmaManagerTest {

    @Test
    @DisplayName("alignToCacheLine correctly rounds up sizes to 16-byte multiples")
    void testAlignToCacheLine() {
        assertEquals(0L, VmaManager.alignToCacheLine(0L));
        assertEquals(16L, VmaManager.alignToCacheLine(1L));
        assertEquals(16L, VmaManager.alignToCacheLine(15L));
        assertEquals(16L, VmaManager.alignToCacheLine(16L));
        assertEquals(32L, VmaManager.alignToCacheLine(17L));
        assertEquals(48L, VmaManager.alignToCacheLine(33L));
        assertEquals(64L, VmaManager.alignToCacheLine(64L));
    }

    @Test
    @DisplayName("alignToPage correctly rounds up sizes to 4096-byte boundaries")
    void testAlignToPage() {
        assertEquals(0L, VmaManager.alignToPage(0L));
        assertEquals(4096L, VmaManager.alignToPage(1L));
        assertEquals(4096L, VmaManager.alignToPage(4095L));
        assertEquals(4096L, VmaManager.alignToPage(4096L));
        assertEquals(8192L, VmaManager.alignToPage(4097L));
        assertEquals(16384L, VmaManager.alignToPage(12289L));
    }

    @Test
    @DisplayName("align supports custom power-of-two boundaries")
    void testCustomAlign() {
        assertEquals(256L, VmaManager.align(100L, 256L));
        assertEquals(512L, VmaManager.align(257L, 256L));
        assertEquals(64L, VmaManager.align(50L, 64L));
    }

    @Test
    @DisplayName("align rejects non-power-of-two or non-positive alignments")
    void testInvalidAlignments() {
        assertThrows(IllegalArgumentException.class, () -> VmaManager.align(100L, 0L));
        assertThrows(IllegalArgumentException.class, () -> VmaManager.align(100L, -16L));
        assertThrows(IllegalArgumentException.class, () -> VmaManager.align(100L, 3L));
        assertThrows(IllegalArgumentException.class, () -> VmaManager.align(100L, 100L));
    }

    @Test
    @DisplayName("isAligned correctly detects aligned vs misaligned offsets")
    void testIsAligned() {
        assertTrue(VmaManager.isAligned(0L, 16L));
        assertTrue(VmaManager.isAligned(16L, 16L));
        assertTrue(VmaManager.isAligned(32L, 16L));
        assertFalse(VmaManager.isAligned(1L, 16L));
        assertFalse(VmaManager.isAligned(15L, 16L));

        assertTrue(VmaManager.isAligned(4096L, 4096L));
        assertFalse(VmaManager.isAligned(4095L, 4096L));
        assertFalse(VmaManager.isAligned(4097L, 4096L));
    }

    @Test
    @DisplayName("isAligned rejects non-power-of-two or non-positive alignments")
    void testIsAlignedInvalidArguments() {
        assertThrows(IllegalArgumentException.class, () -> VmaManager.isAligned(16L, 0L));
        assertThrows(IllegalArgumentException.class, () -> VmaManager.isAligned(16L, -1L));
        assertThrows(IllegalArgumentException.class, () -> VmaManager.isAligned(16L, 15L));
    }
}
