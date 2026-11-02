package com.aetherium.vulkan.memory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("BufferReusePool Driver Cache & Binning Test Suite")
class BufferReusePoolTest {

    @Test
    @DisplayName("BufferSizeBin.fromSize categorizes sizes into power-of-two bins accurately")
    void testBufferSizeBinMapping() {
        assertEquals(BufferSizeBin.BIN_64KB, BufferSizeBin.fromSize(1024L));
        assertEquals(BufferSizeBin.BIN_64KB, BufferSizeBin.fromSize(64L * 1024L));
        assertEquals(BufferSizeBin.BIN_256KB, BufferSizeBin.fromSize(64L * 1024L + 1L));
        assertEquals(BufferSizeBin.BIN_256KB, BufferSizeBin.fromSize(256L * 1024L));
        assertEquals(BufferSizeBin.BIN_1MB, BufferSizeBin.fromSize(1024L * 1024L));
        assertEquals(BufferSizeBin.BIN_4MB, BufferSizeBin.fromSize(4L * 1024L * 1024L));
        assertEquals(BufferSizeBin.BIN_16MB, BufferSizeBin.fromSize(16L * 1024L * 1024L));
        assertEquals(BufferSizeBin.BIN_64MB, BufferSizeBin.fromSize(64L * 1024L * 1024L));

        assertThrows(IllegalArgumentException.class, () -> BufferSizeBin.fromSize(0L));
        assertThrows(IllegalArgumentException.class, () -> BufferSizeBin.fromSize(-1024L));
        assertThrows(IllegalArgumentException.class, () -> BufferSizeBin.fromSize(128L * 1024L * 1024L)); // exceeds 64MB
    }

    @Test
    @DisplayName("acquire on empty pool returns Optional.empty")
    void testAcquireEmpty() {
        BufferReusePool pool = new BufferReusePool();
        assertTrue(pool.isEmpty());
        assertEquals(0, pool.size());
        assertEquals(Optional.empty(), pool.acquire(BufferSizeBin.BIN_1MB));
    }

    @Test
    @DisplayName("release caches buffer in matching bin and acquire retrieves it")
    void testReleaseAndAcquire() {
        BufferReusePool pool = new BufferReusePool();
        PooledBuffer b1 = new PooledBuffer(0x1001L, 0x2001L, BufferSizeBin.BIN_1MB, 1024L * 1024L);

        pool.release(b1, 0L);
        assertFalse(pool.isEmpty());
        assertEquals(1, pool.size());
        assertEquals(1, pool.getBinCount(BufferSizeBin.BIN_1MB));
        assertEquals(0, pool.getBinCount(BufferSizeBin.BIN_4MB));

        // Different bin returns empty
        assertEquals(Optional.empty(), pool.acquire(BufferSizeBin.BIN_4MB));

        // Matching bin retrieves b1
        Optional<PooledBuffer> acquired = pool.acquire(BufferSizeBin.BIN_1MB);
        assertTrue(acquired.isPresent());
        assertEquals(b1, acquired.get());
        assertTrue(pool.isEmpty());
    }

    @Test
    @DisplayName("Pool enforces maximum capacity bound of 8 buffers")
    void testCapacityBound() {
        BufferReusePool pool = new BufferReusePool(8);
        assertEquals(8, pool.getMaxCapacity());

        // Fill pool to capacity 8
        for (int i = 0; i < 8; i++) {
            PooledBuffer buf = new PooledBuffer(0x1000L + i, 0x2000L + i, BufferSizeBin.BIN_64KB, 64L * 1024L);
            pool.release(buf, 0L);
        }
        assertEquals(8, pool.size());

        // Releasing 9th buffer is rejected and does not exceed capacity 8
        PooledBuffer overflow = new PooledBuffer(0x9999L, 0x8888L, BufferSizeBin.BIN_64KB, 64L * 1024L);
        pool.release(overflow, 0L);
        assertEquals(8, pool.size());
    }

    @Test
    @DisplayName("evictAll clears the entire pool")
    void testEvictAll() {
        BufferReusePool pool = new BufferReusePool();
        pool.release(new PooledBuffer(0x1000L, 0x2000L, BufferSizeBin.BIN_64KB, 64L * 1024L), 0L);
        pool.release(new PooledBuffer(0x1001L, 0x2001L, BufferSizeBin.BIN_1MB, 1024L * 1024L), 0L);
        assertEquals(2, pool.size());

        int evicted = pool.evictAll(0L);
        // Note: 0L vmaAllocator skips native call in unit test
        assertEquals(0, pool.size());
        assertTrue(pool.isEmpty());
    }
}
