package com.aetherium.vulkan.memory;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("UniformBufferManager Triple-Buffering & Slot Test Suite")
class UniformBufferManagerTest {

    @Test
    @DisplayName("UniformBufferManager correctly calculates total buffer size and slot offsets")
    void testSlotSizingAndOffsets() {
        UniformBufferManager manager = new UniformBufferManager(256L);
        assertEquals(256L, manager.getSlotSize());
        assertEquals(768L, manager.getTotalBufferSize()); // 3 * 256

        assertEquals(0L, manager.getSlotOffset(0));
        assertEquals(256L, manager.getSlotOffset(1));
        assertEquals(512L, manager.getSlotOffset(2));
    }

    @Test
    @DisplayName("UniformBufferManager rejects frame index out of bounds")
    void testFrameIndexBounds() {
        UniformBufferManager manager = new UniformBufferManager();

        assertThrows(IndexOutOfBoundsException.class, () -> manager.getSlotOffset(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> manager.getSlotOffset(3));
        assertThrows(IndexOutOfBoundsException.class, () -> manager.getSlotOffset(4));
    }

    @Test
    @DisplayName("UniformBufferManager validates slot size multiple of 256 bytes")
    void testSlotSizeValidation() {
        assertDoesNotThrow(() -> new UniformBufferManager(256L));
        assertDoesNotThrow(() -> new UniformBufferManager(512L));

        assertThrows(IllegalArgumentException.class, () -> new UniformBufferManager(0L));
        assertThrows(IllegalArgumentException.class, () -> new UniformBufferManager(-256L));
        assertThrows(IllegalArgumentException.class, () -> new UniformBufferManager(300L)); // not multiple of 256
    }

    @Test
    @DisplayName("Testing constructor validates parameters strictly")
    void testTestingConstructorValidation() {
        assertThrows(IllegalArgumentException.class, () -> new UniformBufferManager(256L, 0L));
    }

    @Test
    @DisplayName("update writes view, proj, cameraPos, and time accurately to active frame slot")
    void testUpdateWritesSlotAccurately() {
        ByteBuffer directBuf = ByteBuffer.allocateDirect(768).order(ByteOrder.nativeOrder());
        long mappedAddress = MemoryUtil.memAddress(directBuf);
        UniformBufferManager manager = new UniformBufferManager(256L, mappedAddress);

        Matrix4f view = new Matrix4f().lookAt(0, 5, 10, 0, 0, 0, 0, 1, 0);
        Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(70.0), 16.0f / 9.0f, 0.05f, 1000.0f);
        Vector3f cameraPos = new Vector3f(12.5f, 64.0f, -42.0f);
        float time = 123.456f;

        // Update frame slot 1 (offset 256)
        manager.update(1, view, proj, cameraPos, time);

        FloatBuffer readView = directBuf.asFloatBuffer();
        readView.position(256 / Float.BYTES); // start of slot 1

        float[] viewFloats = new float[16];
        readView.get(viewFloats);
        float[] expectedView = new float[16];
        view.get(expectedView);
        assertArrayEquals(expectedView, viewFloats, 1e-5f);

        float[] projFloats = new float[16];
        readView.get(projFloats);
        float[] expectedProj = new float[16];
        proj.get(expectedProj);
        assertArrayEquals(expectedProj, projFloats, 1e-5f);

        assertEquals(cameraPos.x, readView.get(), 1e-5f);
        assertEquals(cameraPos.y, readView.get(), 1e-5f);
        assertEquals(cameraPos.z, readView.get(), 1e-5f);
        assertEquals(0.0f, readView.get(), 1e-5f); // padding

        assertEquals(time, readView.get(), 1e-5f);
        assertEquals(0.0f, readView.get(), 1e-5f); // padding
        assertEquals(0.0f, readView.get(), 1e-5f);
        assertEquals(0.0f, readView.get(), 1e-5f);
    }

    @Test
    @DisplayName("update enforces non-null parameters and mapped memory")
    void testUpdateNullGuards() {
        ByteBuffer directBuf = ByteBuffer.allocateDirect(768).order(ByteOrder.nativeOrder());
        long mappedAddress = MemoryUtil.memAddress(directBuf);
        UniformBufferManager manager = new UniformBufferManager(256L, mappedAddress);

        Matrix4f view = new Matrix4f();
        Matrix4f proj = new Matrix4f();
        Vector3f pos = new Vector3f();

        assertThrows(NullPointerException.class, () -> manager.update(0, null, proj, pos, 0.0f));
        assertThrows(NullPointerException.class, () -> manager.update(0, view, null, pos, 0.0f));
        assertThrows(NullPointerException.class, () -> manager.update(0, view, proj, null, 0.0f));

        UniformBufferManager unmapped = new UniformBufferManager(256L);
        assertThrows(IllegalStateException.class, () -> unmapped.update(0, view, proj, pos, 0.0f));
    }

    @Test
    @DisplayName("writeRawSlot writes direct buffer and enforces direct-buffer and size bounds")
    void testWriteRawSlot() {
        ByteBuffer directBuf = ByteBuffer.allocateDirect(768).order(ByteOrder.nativeOrder());
        long mappedAddress = MemoryUtil.memAddress(directBuf);
        UniformBufferManager manager = new UniformBufferManager(256L, mappedAddress);

        FloatBuffer directPayload = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
        directPayload.put(0, 42.0f);
        directPayload.put(1, 99.5f);

        manager.writeRawSlot(0, directPayload);

        FloatBuffer readBuf = directBuf.asFloatBuffer();
        assertEquals(42.0f, readBuf.get(0));
        assertEquals(99.5f, readBuf.get(1));

        // Rejects non-direct heap FloatBuffer
        FloatBuffer heapPayload = FloatBuffer.wrap(new float[16]);
        assertThrows(IllegalArgumentException.class, () -> manager.writeRawSlot(0, heapPayload));

        // Rejects null
        assertThrows(NullPointerException.class, () -> manager.writeRawSlot(0, null));

        // Rejects payload exceeding slot size (256 bytes = 64 floats)
        FloatBuffer oversizedPayload = ByteBuffer.allocateDirect(512).order(ByteOrder.nativeOrder()).asFloatBuffer();
        assertThrows(IllegalArgumentException.class, () -> manager.writeRawSlot(0, oversizedPayload));
    }
}
