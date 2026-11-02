package com.aetherium.vulkan.memory;

/**
 * Immutable value representation of a contiguous memory block in device-local VRAM.
 * Tracks offset, size, and occupancy state for free-list sub-allocation.
 */
public record MemoryBlock(long offset, long size, boolean occupied) {

    public MemoryBlock {
        if (offset < 0L) {
            throw new IllegalArgumentException("offset cannot be negative: " + offset);
        }
        if (size <= 0L) {
            throw new IllegalArgumentException("size must be positive: " + size);
        }
    }

    /**
     * Calculates the exclusive end byte offset of this block.
     *
     * @return Exclusive upper bound offset (offset + size).
     */
    public long endOffset() {
        return this.offset + this.size;
    }

    /**
     * Creates a copy of this memory block with updated occupancy state.
     *
     * @param newOccupied True if block is marked in use, false if freed.
     * @return New MemoryBlock instance.
     */
    public MemoryBlock withOccupied(boolean newOccupied) {
        return new MemoryBlock(this.offset, this.size, newOccupied);
    }
}
