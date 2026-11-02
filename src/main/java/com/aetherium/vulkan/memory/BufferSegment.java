package com.aetherium.vulkan.memory;

/**
 * Immutable value representation of a node in an AreaBuffer segment list.
 * Tracks offset, size, and occupancy state for best-fit sub-allocation.
 */
public record BufferSegment(long offset, long size, boolean occupied) {

    public BufferSegment {
        if (offset < 0L) {
            throw new IllegalArgumentException("offset cannot be negative: " + offset);
        }
        if (size <= 0L) {
            throw new IllegalArgumentException("size must be positive: " + size);
        }
    }

    /**
     * Calculates the exclusive upper bound byte offset of this segment.
     */
    public long endOffset() {
        return this.offset + this.size;
    }

    /**
     * Creates a copy of this segment with updated occupancy state.
     */
    public BufferSegment withOccupied(boolean newOccupied) {
        return new BufferSegment(this.offset, this.size, newOccupied);
    }
}
