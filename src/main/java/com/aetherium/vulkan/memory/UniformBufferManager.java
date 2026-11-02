package com.aetherium.vulkan.memory;

import com.aetherium.utils.VulkanUtils;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.util.Objects;

import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;

/**
 * Manages persistently-mapped, triple-buffered uniform buffers for low-latency per-frame
 * camera, projection, and timing updates without JNI re-mapping overhead.
 */
public final class UniformBufferManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(UniformBufferManager.class);
    public static final int FRAME_OVERLAP = 3;
    public static final long DEFAULT_SLOT_SIZE = 256L; // 256 bytes per slot (aligned to uniform buffer requirements)

    private final long slotSize;
    private final long totalBufferSize;

    private long vkBuffer = VK_NULL_HANDLE;
    private long vmaAllocation = VK_NULL_HANDLE;
    private long mappedAddress = 0L;

    public UniformBufferManager() {
        this(DEFAULT_SLOT_SIZE);
    }

    public UniformBufferManager(long slotSize) {
        if (slotSize <= 0L || (slotSize & 255L) != 0L) {
            throw new IllegalArgumentException("slotSize must be a positive multiple of 256: " + slotSize);
        }
        this.slotSize = slotSize;
        this.totalBufferSize = slotSize * FRAME_OVERLAP;
    }

    /**
     * Testing constructor allowing injection of a simulated or off-heap mapped pointer.
     */
    public UniformBufferManager(long slotSize, long mappedAddress) {
        this(slotSize);
        if (mappedAddress == 0L) {
            throw new IllegalArgumentException("mappedAddress cannot be zero/null");
        }
        this.mappedAddress = mappedAddress;
    }

    /**
     * Initializes the triple-buffered uniform buffer via VMA.
     *
     * @param vmaAllocator Native handle to VmaAllocator.
     */
    public void init(long vmaAllocator) {
        if (this.vkBuffer != VK_NULL_HANDLE) {
            LOGGER.warn("UniformBufferManager is already initialized.");
            return;
        }

        LOGGER.info("Creating triple-buffered uniform buffer (totalSize={} bytes, slotSize={})...",
                this.totalBufferSize, this.slotSize);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkBufferCreateInfo bufferInfo = VkBufferCreateInfo.calloc(stack)
                    .sType(VK10.VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                    .size(this.totalBufferSize)
                    .usage(VK10.VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT)
                    .sharingMode(VK10.VK_SHARING_MODE_EXCLUSIVE);

            VmaAllocationCreateInfo allocInfo = VmaAllocationCreateInfo.calloc(stack)
                    .usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_HOST)
                    .flags(Vma.VMA_ALLOCATION_CREATE_MAPPED_BIT | Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT);

            LongBuffer pBuffer = stack.mallocLong(1);
            PointerBuffer pAllocation = stack.mallocPointer(1);
            VmaAllocationInfo allocationInfo = VmaAllocationInfo.calloc(stack);

            int result = Vma.vmaCreateBuffer(vmaAllocator, bufferInfo, allocInfo, pBuffer, pAllocation, allocationInfo);
            VulkanUtils.checkVk(result, "vmaCreateBuffer (UniformBuffer)");

            this.vkBuffer = pBuffer.get(0);
            this.vmaAllocation = pAllocation.get(0);
            this.mappedAddress = allocationInfo.pMappedData();

            if (this.mappedAddress == 0L) {
                throw new IllegalStateException("VMA persistently-mapped pointer is null for uniform buffer.");
            }

            LOGGER.info("Uniform buffer created [buffer=0x{}, alloc=0x{}, mappedPtr=0x{}]",
                    Long.toHexString(this.vkBuffer), Long.toHexString(this.vmaAllocation), Long.toHexString(this.mappedAddress));
        }
    }

    /**
     * Updates the uniform slot for the specified frame-in-flight index.
     *
     * @param frameIndex Active frame index (0 <= frameIndex < FRAME_OVERLAP).
     * @param view       Camera view matrix.
     * @param proj       Vulkan projection matrix (Reversed-Z).
     * @param cameraPos  World-space camera position.
     * @param time       Elapsed game time in seconds.
     */
    public void update(int frameIndex, Matrix4f view, Matrix4f proj, Vector3f cameraPos, float time) {
        validateFrameIndex(frameIndex);
        Objects.requireNonNull(view, "view matrix cannot be null");
        Objects.requireNonNull(proj, "proj matrix cannot be null");
        Objects.requireNonNull(cameraPos, "cameraPos cannot be null");
        if (this.mappedAddress == 0L) {
            throw new IllegalStateException("Uniform buffer memory is not mapped.");
        }

        long slotPtr = this.mappedAddress + getSlotOffset(frameIndex);

        // Memory layout in std140:
        // offset 0: mat4 view (64 bytes)
        // offset 64: mat4 proj (64 bytes)
        // offset 128: vec3 cameraPos + 1 float padding (16 bytes)
        // offset 144: float time + 3 floats padding (16 bytes)
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer fb = stack.mallocFloat(40); // 160 bytes / 4 = 40 floats
            view.get(0, fb);
            proj.get(16, fb);
            fb.put(32, cameraPos.x);
            fb.put(33, cameraPos.y);
            fb.put(34, cameraPos.z);
            fb.put(35, 0.0f); // pad
            fb.put(36, time);
            fb.put(37, 0.0f);
            fb.put(38, 0.0f);
            fb.put(39, 0.0f);

            MemoryUtil.memCopy(MemoryUtil.memAddress(fb), slotPtr, 40L * Float.BYTES);
        }
    }

    /**
     * Writes raw float buffer data directly into the active frame uniform slot.
     */
    public void writeRawSlot(int frameIndex, FloatBuffer data) {
        validateFrameIndex(frameIndex);
        Objects.requireNonNull(data, "data buffer cannot be null");
        if (!data.isDirect()) {
            throw new IllegalArgumentException("data buffer must be direct off-heap buffer");
        }
        if (this.mappedAddress == 0L) {
            throw new IllegalStateException("Uniform buffer memory is not mapped.");
        }
        long slotPtr = this.mappedAddress + getSlotOffset(frameIndex);
        long bytes = (long) data.remaining() * Float.BYTES;
        if (bytes > this.slotSize) {
            throw new IllegalArgumentException("Data size " + bytes + " exceeds slot capacity " + this.slotSize);
        }
        MemoryUtil.memCopy(MemoryUtil.memAddress(data), slotPtr, bytes);
    }

    private void validateFrameIndex(int frameIndex) {
        if (frameIndex < 0 || frameIndex >= FRAME_OVERLAP) {
            throw new IndexOutOfBoundsException("frameIndex must be between 0 and " + (FRAME_OVERLAP - 1) + ", got: " + frameIndex);
        }
    }

    public long getSlotOffset(int frameIndex) {
        validateFrameIndex(frameIndex);
        return (long) frameIndex * this.slotSize;
    }

    /**
     * Destroys the persistent uniform buffer and releases VMA resources.
     */
    public void destroy(long vmaAllocator) {
        if (this.vkBuffer != VK_NULL_HANDLE && vmaAllocator != VK_NULL_HANDLE) {
            LOGGER.info("Destroying uniform buffer [0x{}]...", Long.toHexString(this.vkBuffer));
            Vma.vmaDestroyBuffer(vmaAllocator, this.vkBuffer, this.vmaAllocation);
            this.vkBuffer = VK_NULL_HANDLE;
            this.vmaAllocation = VK_NULL_HANDLE;
            this.mappedAddress = 0L;
        }
    }

    public long getSlotSize() {
        return this.slotSize;
    }

    public long getTotalBufferSize() {
        return this.totalBufferSize;
    }

    public long getVkBuffer() {
        return this.vkBuffer;
    }

    public long getVmaAllocation() {
        return this.vmaAllocation;
    }

    public long getMappedAddress() {
        return this.mappedAddress;
    }
}
