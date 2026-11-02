package com.aetherium.vulkan.memory;

import com.aetherium.utils.VulkanUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.util.vma.VmaPoolCreateInfo;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkImageBlit;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkImageMemoryBarrier;
import org.lwjgl.vulkan.VkSamplerCreateInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.LongBuffer;
import java.util.Objects;

import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;

/**
 * Manages GPU texture image memory allocation via VMA, layout transitions, iterative
 * mipmap chain generation via vkCmdBlitImage, and anisotropic texture sampler creation.
 */
public final class TextureMemoryManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(TextureMemoryManager.class);
    public static final long DEFAULT_TEXTURE_POOL_BLOCK_SIZE = 64L * 1024L * 1024L; // 64 MB

    private long texturePool = VK_NULL_HANDLE;

    public TextureMemoryManager() {
    }

    /**
     * Initializes a dedicated VMA pool for texture storage with optimal tiling.
     *
     * @param vmaAllocator Native handle to VmaAllocator.
     * @param memoryTypeIndex Physical memory type index supporting device-local optimal images.
     * @param blockSize Block allocation size in bytes.
     */
    public void initTexturePool(long vmaAllocator, int memoryTypeIndex, long blockSize) {
        if (this.texturePool != VK_NULL_HANDLE) {
            LOGGER.warn("Texture pool is already initialized.");
            return;
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VmaPoolCreateInfo poolInfo = VmaPoolCreateInfo.calloc(stack)
                    .memoryTypeIndex(memoryTypeIndex)
                    .blockSize(blockSize > 0L ? blockSize : DEFAULT_TEXTURE_POOL_BLOCK_SIZE)
                    .maxBlockCount(0); // unlimited

            PointerBuffer pPool = stack.mallocPointer(1);
            int result = Vma.vmaCreatePool(vmaAllocator, poolInfo, pPool);
            VulkanUtils.checkVk(result, "vmaCreatePool (TexturePool)");
            this.texturePool = pPool.get(0);
            LOGGER.info("Dedicated texture VMA pool created [0x{}]", Long.toHexString(this.texturePool));
        }
    }

    /**
     * Calculates the full number of mip levels for given texture dimensions down to 1x1.
     *
     * @param width  Texture width in pixels.
     * @param height Texture height in pixels.
     * @return Number of mip levels (at least 1).
     */
    public static int calculateMipLevels(int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Dimensions must be positive: " + width + "x" + height);
        }
        return (int) Math.floor(Math.log(Math.max(width, height)) / Math.log(2)) + 1;
    }

    /**
     * Allocates a 2D optimal texture image using VMA.
     *
     * @param vmaAllocator Native VmaAllocator handle.
     * @param width        Width in pixels.
     * @param height       Height in pixels.
     * @param mipLevels    Mip level count.
     * @param format       Vulkan format (e.g. VK_FORMAT_R8G8B8A8_SRGB).
     * @param pImage       Output LongBuffer for VkImage handle.
     * @param pAllocation  Output PointerBuffer for VmaAllocation handle.
     */
    public void createTextureImage(long vmaAllocator, int width, int height, int mipLevels, int format,
                                   LongBuffer pImage, PointerBuffer pAllocation) {
        Objects.requireNonNull(pImage, "pImage cannot be null");
        Objects.requireNonNull(pAllocation, "pAllocation cannot be null");
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Image dimensions must be positive: " + width + "x" + height);
        }
        if (mipLevels <= 0) {
            throw new IllegalArgumentException("mipLevels must be positive: " + mipLevels);
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK10.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .imageType(VK10.VK_IMAGE_TYPE_2D)
                    .extent(extent -> extent.width(width).height(height).depth(1))
                    .mipLevels(mipLevels)
                    .arrayLayers(1)
                    .format(format)
                    .tiling(VK10.VK_IMAGE_TILING_OPTIMAL)
                    .initialLayout(VK10.VK_IMAGE_LAYOUT_UNDEFINED)
                    .usage(VK10.VK_IMAGE_USAGE_TRANSFER_SRC_BIT
                            | VK10.VK_IMAGE_USAGE_TRANSFER_DST_BIT
                            | VK10.VK_IMAGE_USAGE_SAMPLED_BIT)
                    .sharingMode(VK10.VK_SHARING_MODE_EXCLUSIVE)
                    .samples(VK10.VK_SAMPLE_COUNT_1_BIT);

            VmaAllocationCreateInfo allocInfo = VmaAllocationCreateInfo.calloc(stack)
                    .usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE);

            if (this.texturePool != VK_NULL_HANDLE) {
                allocInfo.pool(this.texturePool);
            }

            VmaAllocationInfo allocationInfo = VmaAllocationInfo.calloc(stack);
            int result = Vma.vmaCreateImage(vmaAllocator, imageInfo, allocInfo, pImage, pAllocation, allocationInfo);
            VulkanUtils.checkVk(result, "vmaCreateImage (Texture)");
        }
    }

    /**
     * Records an image layout transition barrier for a specified range of mip levels.
     */
    public static void transitionImageLayout(VkCommandBuffer cmd, long image, int oldLayout, int newLayout,
                                             int baseMipLevel, int levelCount) {
        if (image == VK_NULL_HANDLE) {
            throw new IllegalArgumentException("image cannot be VK_NULL_HANDLE");
        }
        Objects.requireNonNull(cmd, "VkCommandBuffer cannot be null");

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK10.VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(oldLayout)
                    .newLayout(newLayout)
                    .srcQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                    .image(image);

            barrier.subresourceRange()
                    .aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(baseMipLevel)
                    .levelCount(levelCount)
                    .baseArrayLayer(0)
                    .layerCount(1);

            int sourceStage;
            int destinationStage;

            if (oldLayout == VK10.VK_IMAGE_LAYOUT_UNDEFINED && newLayout == VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL) {
                barrier.srcAccessMask(0);
                barrier.dstAccessMask(VK10.VK_ACCESS_TRANSFER_WRITE_BIT);
                sourceStage = VK10.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT;
                destinationStage = VK10.VK_PIPELINE_STAGE_TRANSFER_BIT;
            } else if (oldLayout == VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL && newLayout == VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL) {
                barrier.srcAccessMask(VK10.VK_ACCESS_TRANSFER_WRITE_BIT);
                barrier.dstAccessMask(VK10.VK_ACCESS_SHADER_READ_BIT);
                sourceStage = VK10.VK_PIPELINE_STAGE_TRANSFER_BIT;
                destinationStage = VK10.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;
            } else if (oldLayout == VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL && newLayout == VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL) {
                barrier.srcAccessMask(VK10.VK_ACCESS_TRANSFER_WRITE_BIT);
                barrier.dstAccessMask(VK10.VK_ACCESS_TRANSFER_READ_BIT);
                sourceStage = VK10.VK_PIPELINE_STAGE_TRANSFER_BIT;
                destinationStage = VK10.VK_PIPELINE_STAGE_TRANSFER_BIT;
            } else if (oldLayout == VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL && newLayout == VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL) {
                barrier.srcAccessMask(VK10.VK_ACCESS_TRANSFER_READ_BIT);
                barrier.dstAccessMask(VK10.VK_ACCESS_SHADER_READ_BIT);
                sourceStage = VK10.VK_PIPELINE_STAGE_TRANSFER_BIT;
                destinationStage = VK10.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;
            } else {
                throw new IllegalArgumentException("Unsupported image layout transition: " + oldLayout + " -> " + newLayout);
            }

            VK10.vkCmdPipelineBarrier(cmd, sourceStage, destinationStage, 0, null, null, barrier);
        }
    }

    /**
     * Records a buffer-to-image copy region from a staging buffer into level 0 of the texture image.
     */
    public static void copyBufferToImage(VkCommandBuffer cmd, long buffer, long image, int width, int height) {
        Objects.requireNonNull(cmd, "VkCommandBuffer cannot be null");
        if (buffer == VK_NULL_HANDLE || image == VK_NULL_HANDLE) {
            throw new IllegalArgumentException("buffer and image handles cannot be VK_NULL_HANDLE");
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack)
                    .bufferOffset(0L)
                    .bufferRowLength(0)
                    .bufferImageHeight(0);

            region.imageSubresource()
                    .aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
                    .mipLevel(0)
                    .baseArrayLayer(0)
                    .layerCount(1);

            region.imageOffset().set(0, 0, 0);
            region.imageExtent().set(width, height, 1);

            VK10.vkCmdCopyBufferToImage(cmd, buffer, image, VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);
        }
    }

    /**
     * Iteratively generates downsampled mipmaps using vkCmdBlitImage and pipeline memory barriers.
     */
    public static void generateMipmaps(VkCommandBuffer cmd, long image, int width, int height, int mipLevels) {
        Objects.requireNonNull(cmd, "VkCommandBuffer cannot be null");
        if (image == VK_NULL_HANDLE) {
            throw new IllegalArgumentException("image cannot be VK_NULL_HANDLE");
        }
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Dimensions must be positive: " + width + "x" + height);
        }
        if (mipLevels <= 0) {
            throw new IllegalArgumentException("mipLevels must be positive: " + mipLevels);
        }

        if (mipLevels == 1) {
            transitionImageLayout(cmd, image, VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                    VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, 0, 1);
            return;
        }

        int mipWidth = width;
        int mipHeight = height;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            for (int i = 1; i < mipLevels; i++) {
                // Transition previous level i-1 to TRANSFER_SRC_OPTIMAL
                transitionImageLayout(cmd, image, VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                        VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, i - 1, 1);

                int nextWidth = Math.max(1, mipWidth / 2);
                int nextHeight = Math.max(1, mipHeight / 2);

                VkImageBlit.Buffer blit = VkImageBlit.calloc(1, stack);
                blit.srcOffsets(0).set(0, 0, 0);
                blit.srcOffsets(1).set(mipWidth, mipHeight, 1);
                blit.srcSubresource()
                        .aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
                        .mipLevel(i - 1)
                        .baseArrayLayer(0)
                        .layerCount(1);

                blit.dstOffsets(0).set(0, 0, 0);
                blit.dstOffsets(1).set(nextWidth, nextHeight, 1);
                blit.dstSubresource()
                        .aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
                        .mipLevel(i)
                        .baseArrayLayer(0)
                        .layerCount(1);

                VK10.vkCmdBlitImage(cmd, image, VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                        image, VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                        blit, VK10.VK_FILTER_LINEAR);

                // Transition previous level i-1 to SHADER_READ_ONLY_OPTIMAL
                transitionImageLayout(cmd, image, VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                        VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, i - 1, 1);

                mipWidth = nextWidth;
                mipHeight = nextHeight;
            }

            // Transition the last mip level to SHADER_READ_ONLY_OPTIMAL
            transitionImageLayout(cmd, image, VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                    VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, mipLevels - 1, 1);
        }
    }

    /**
     * Creates an anisotropic linear/nearest texture sampler for voxel textures.
     *
     * @param device Native VkDevice handle.
     * @param maxAnisotropy Maximum anisotropy limit (e.g. 16.0f).
     * @return Native VkSampler handle.
     */
    public static long createAnisotropicSampler(VkDevice device, float maxAnisotropy) {
        Objects.requireNonNull(device, "VkDevice cannot be null");

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                    .sType(VK10.VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                    .magFilter(VK10.VK_FILTER_NEAREST) // Pixel-crisp voxel sampling
                    .minFilter(VK10.VK_FILTER_LINEAR)
                    .mipmapMode(VK10.VK_SAMPLER_MIPMAP_MODE_LINEAR)
                    .addressModeU(VK10.VK_SAMPLER_ADDRESS_MODE_REPEAT)
                    .addressModeV(VK10.VK_SAMPLER_ADDRESS_MODE_REPEAT)
                    .addressModeW(VK10.VK_SAMPLER_ADDRESS_MODE_REPEAT)
                    .anisotropyEnable(maxAnisotropy > 1.0f)
                    .maxAnisotropy(Math.max(1.0f, maxAnisotropy))
                    .borderColor(VK10.VK_BORDER_COLOR_INT_OPAQUE_BLACK)
                    .unnormalizedCoordinates(false)
                    .compareEnable(false)
                    .minLod(0.0f)
                    .maxLod(1000.0f);

            LongBuffer pSampler = stack.mallocLong(1);
            int result = VK10.vkCreateSampler(device, samplerInfo, null, pSampler);
            VulkanUtils.checkVk(result, "vkCreateSampler (TextureSampler)");

            return pSampler.get(0);
        }
    }

    /**
     * Destroys the texture VMA pool.
     */
    public void destroy(long vmaAllocator) {
        if (this.texturePool != VK_NULL_HANDLE && vmaAllocator != VK_NULL_HANDLE) {
            LOGGER.info("Destroying texture VMA pool [0x{}]...", Long.toHexString(this.texturePool));
            Vma.vmaDestroyPool(vmaAllocator, this.texturePool);
            this.texturePool = VK_NULL_HANDLE;
        }
    }

    public long getTexturePool() {
        return this.texturePool;
    }
}
