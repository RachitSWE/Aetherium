package com.aetherium.vulkan;

import static org.lwjgl.vulkan.KHRSurface.*;
import static org.lwjgl.vulkan.KHRSwapchain.*;
import static org.lwjgl.vulkan.VK10.*;

import com.aetherium.AetheriumClient;
import com.aetherium.utils.VulkanUtils;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

public final class SwapchainManager {

    private static final int FORMAT_PRIMARY = VK_FORMAT_B8G8R8A8_SRGB;

    private static final int FORMAT_SECONDARY = VK_FORMAT_R8G8B8A8_UNORM;

    private static final int COLORSPACE_PREFERRED =
        VK_COLOR_SPACE_SRGB_NONLINEAR_KHR;

    private long swapchain = VK_NULL_HANDLE;
    /** Handles to the swapchain images retrieved from the driver. Owned by the swapchain. */
    private long[] swapchainImages = new long[0];
    private long[] swapchainImageViews = new long[0];

    private int swapchainFormat;

    private int swapchainColorSpace;

    private int swapchainPresentMode;

    private int swapchainWidth;
    private int swapchainHeight;

    public void create(
        VkDevice device,
        VkPhysicalDevice physicalDevice,
        long surface,
        QueueFamilyIndices queues,
        int framebufferW,
        int framebufferH
    ) {
        AetheriumClient.LOGGER.info(
            "[Aetherium] ═══════════ Swapchain Creation ═══════════"
        );
        createSwapchain(
            device,
            physicalDevice,
            surface,
            queues,
            framebufferW,
            framebufferH,
            VK_NULL_HANDLE
        );
        createImageViews(device);
        logSwapchainSummary();
    }

    public void recreate(
        VkDevice device,
        VkPhysicalDevice physicalDevice,
        long surface,
        QueueFamilyIndices queues,
        int framebufferW,
        int framebufferH
    ) {
        if (framebufferW <= 0 || framebufferH <= 0) {
            AetheriumClient.LOGGER.warn(
                "[Aetherium] Swapchain recreation skipped — window minimized ({}×{}).",
                framebufferW,
                framebufferH
            );
            return;
        }

        AetheriumClient.LOGGER.info(
            "[Aetherium] Swapchain recreation triggered ({}×{}).",
            framebufferW,
            framebufferH
        );

        if (device != null) {
            vkDeviceWaitIdle(device);
        }

        destroyImageViews(device);

        // Stash the old swapchain handle so we can pass it to the driver and then destroy it.
        long oldSwapchain = swapchain;
        swapchain = VK_NULL_HANDLE;

        // Build the new swapchain, passing the old handle for potential image recycling.
        createSwapchain(
            device,
            physicalDevice,
            surface,
            queues,
            framebufferW,
            framebufferH,
            oldSwapchain
        );

        // Destroy old swapchain now that the new one owns the images.
        if (oldSwapchain != VK_NULL_HANDLE) {
            vkDestroySwapchainKHR(device, oldSwapchain, null);
        }

        createImageViews(device);
        logSwapchainSummary();
    }

    public void destroy(VkDevice device) {
        if (device != null) {
            vkDeviceWaitIdle(device);
        }
        destroyImageViews(device);
        if (swapchain != VK_NULL_HANDLE) {
            vkDestroySwapchainKHR(device, swapchain, null);
            swapchain = VK_NULL_HANDLE;
            AetheriumClient.LOGGER.info("[Aetherium] Swapchain destroyed.");
        }
    }

    private void createSwapchain(
        VkDevice device,
        VkPhysicalDevice physicalDevice,
        long surface,
        QueueFamilyIndices queues,
        int framebufferW,
        int framebufferH,
        long oldSwapchain
    ) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // ---- 1. Query surface capabilities ----------------------------------------
            VkSurfaceCapabilitiesKHR caps = VkSurfaceCapabilitiesKHR.calloc(
                stack
            );
            VulkanUtils.vkCheck(
                vkGetPhysicalDeviceSurfaceCapabilitiesKHR(
                    physicalDevice,
                    surface,
                    caps
                )
            );

            // ---- 2. Enumerate surface formats ------------------------------------------
            IntBuffer pCount = stack.ints(0);
            VulkanUtils.vkCheck(
                vkGetPhysicalDeviceSurfaceFormatsKHR(
                    physicalDevice,
                    surface,
                    pCount,
                    null
                )
            );
            int formatCount = pCount.get(0);
            if (formatCount == 0) {
                throw new IllegalStateException(
                    "[Aetherium] vkGetPhysicalDeviceSurfaceFormatsKHR returned 0 formats."
                );
            }
            VkSurfaceFormatKHR.Buffer formats = VkSurfaceFormatKHR.calloc(
                formatCount,
                stack
            );
            VulkanUtils.vkCheck(
                vkGetPhysicalDeviceSurfaceFormatsKHR(
                    physicalDevice,
                    surface,
                    pCount,
                    formats
                )
            );

            // ---- 3. Enumerate present modes --------------------------------------------
            VulkanUtils.vkCheck(
                vkGetPhysicalDeviceSurfacePresentModesKHR(
                    physicalDevice,
                    surface,
                    pCount,
                    null
                )
            );
            int modeCount = pCount.get(0);
            if (modeCount == 0) {
                throw new IllegalStateException(
                    "[Aetherium] vkGetPhysicalDeviceSurfacePresentModesKHR returned 0 modes."
                );
            }
            IntBuffer presentModes = stack.mallocInt(modeCount);
            VulkanUtils.vkCheck(
                vkGetPhysicalDeviceSurfacePresentModesKHR(
                    physicalDevice,
                    surface,
                    pCount,
                    presentModes
                )
            );

            // ---- 4. Negotiate surface format -------------------------------------------
            VkSurfaceFormatKHR chosen = chooseFormat(formats);
            swapchainFormat = chosen.format();
            swapchainColorSpace = chosen.colorSpace();

            // ---- 5. Negotiate present mode ---------------------------------------------
            swapchainPresentMode = choosePresentMode(presentModes);

            // ---- 6. Determine swapchain extent ----------------------------------------
            VkExtent2D extent = chooseExtent(
                caps,
                framebufferW,
                framebufferH,
                stack
            );
            swapchainWidth = extent.width();
            swapchainHeight = extent.height();

            // ---- 7. Image count — prefer minImageCount + 1, cap at max ----------------
            int imageCount = caps.minImageCount() + 1;
            if (caps.maxImageCount() > 0 && imageCount > caps.maxImageCount()) {
                imageCount = caps.maxImageCount();
            }
            AetheriumClient.LOGGER.info(
                "[Aetherium] Swapchain image count: {} (min={}, max={})",
                imageCount,
                caps.minImageCount(),
                caps.maxImageCount() == 0 ? "unlimited" : caps.maxImageCount()
            );

            //  8. Sharing mode — EXCLUSIVE when families are the same
            boolean sharedFamilies =
                queues.graphicsFamily != queues.presentFamily;

            // ---- 9. Create swapchain
            VkSwapchainCreateInfoKHR createInfo =
                VkSwapchainCreateInfoKHR.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR)
                    .surface(surface)
                    .minImageCount(imageCount)
                    .imageFormat(swapchainFormat)
                    .imageColorSpace(swapchainColorSpace)
                    .imageExtent(extent)
                    .imageArrayLayers(1) // Always 1 for non-stereoscopic
                    .imageUsage(
                        VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | // Dynamic rendering colour target
                            VK_IMAGE_USAGE_TRANSFER_DST_BIT
                    ) // Blit-based clears / future pre-1.8 ops
                    .preTransform(caps.currentTransform()) // Respect device orientation
                    .compositeAlpha(VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR) // No alpha blending with OS
                    .presentMode(swapchainPresentMode)
                    .clipped(true) // Driver may skip occluded pixels
                    .oldSwapchain(oldSwapchain); // Enables image recycling on resize

            if (sharedFamilies) {
                // Two distinct queue families need concurrent access to the swapchain images.
                IntBuffer familyIndices = stack.ints(
                    queues.graphicsFamily,
                    queues.presentFamily
                );
                createInfo
                    .imageSharingMode(VK_SHARING_MODE_CONCURRENT)
                    .pQueueFamilyIndices(familyIndices);
                AetheriumClient.LOGGER.info(
                    "[Aetherium] Swapchain sharing mode: CONCURRENT (graphics={}, present={})",
                    queues.graphicsFamily,
                    queues.presentFamily
                );
            } else {
                createInfo.imageSharingMode(VK_SHARING_MODE_EXCLUSIVE);
                AetheriumClient.LOGGER.info(
                    "[Aetherium] Swapchain sharing mode: EXCLUSIVE (single family={})",
                    queues.graphicsFamily
                );
            }

            LongBuffer pSwapchain = stack.mallocLong(1);
            VulkanUtils.checkVk(
                vkCreateSwapchainKHR(device, createInfo, null, pSwapchain),
                "vkCreateSwapchainKHR"
            );
            swapchain = pSwapchain.get(0);

            VulkanUtils.checkVk(
                vkGetSwapchainImagesKHR(device, swapchain, pCount, null),
                "vkGetSwapchainImagesKHR count"
            );
            int actualImageCount = pCount.get(0);
            LongBuffer pImages = stack.mallocLong(actualImageCount);
            VulkanUtils.checkVk(
                vkGetSwapchainImagesKHR(device, swapchain, pCount, pImages),
                "vkGetSwapchainImagesKHR images"
            );

            swapchainImages = new long[actualImageCount];
            for (int i = 0; i < actualImageCount; i++) {
                swapchainImages[i] = pImages.get(i);
            }
            AetheriumClient.LOGGER.info(
                "[Aetherium] Retrieved {} swapchain images.",
                actualImageCount
            );
        }
    }

    private void createImageViews(VkDevice device) {
        swapchainImageViews = new long[swapchainImages.length];

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageViewCreateInfo viewInfo =
                VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .viewType(VK_IMAGE_VIEW_TYPE_2D)
                    .format(swapchainFormat)
                    // Identity swizzle — no channel remapping
                    .components(c ->
                        c
                            .r(VK_COMPONENT_SWIZZLE_IDENTITY)
                            .g(VK_COMPONENT_SWIZZLE_IDENTITY)
                            .b(VK_COMPONENT_SWIZZLE_IDENTITY)
                            .a(VK_COMPONENT_SWIZZLE_IDENTITY)
                    )
                    // Colour aspect; mip level 0 only; single array layer
                    .subresourceRange(sr ->
                        sr
                            .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .baseMipLevel(0)
                            .levelCount(1)
                            .baseArrayLayer(0)
                            .layerCount(1)
                    );

            LongBuffer pView = stack.mallocLong(1);
            for (int i = 0; i < swapchainImages.length; i++) {
                viewInfo.image(swapchainImages[i]);
                VulkanUtils.checkVk(
                    vkCreateImageView(device, viewInfo, null, pView),
                    "vkCreateImageView"
                );
                swapchainImageViews[i] = pView.get(0);
            }
        }
        AetheriumClient.LOGGER.info(
            "[Aetherium] Created {} swapchain image views.",
            swapchainImageViews.length
        );
    }

    /** Destroys all image views. Safe to call even if the array is empty. */
    private void destroyImageViews(VkDevice device) {
        for (int i = 0; i < swapchainImageViews.length; i++) {
            if (swapchainImageViews[i] != VK_NULL_HANDLE) {
                vkDestroyImageView(device, swapchainImageViews[i], null);
                swapchainImageViews[i] = VK_NULL_HANDLE;
            }
        }
        if (swapchainImageViews.length > 0) {
            AetheriumClient.LOGGER.info(
                "[Aetherium] Swapchain image views destroyed."
            );
        }
        swapchainImageViews = new long[0];
    }

    private static VkSurfaceFormatKHR chooseFormat(
        VkSurfaceFormatKHR.Buffer formats
    ) {
        VkSurfaceFormatKHR secondary = null;

        for (int i = 0; i < formats.capacity(); i++) {
            VkSurfaceFormatKHR f = formats.get(i);
            if (f.colorSpace() == COLORSPACE_PREFERRED) {
                if (f.format() == FORMAT_PRIMARY) {
                    AetheriumClient.LOGGER.info(
                        "[Aetherium] Surface format: B8G8R8A8_SRGB (primary)"
                    );
                    return f;
                }
                if (f.format() == FORMAT_SECONDARY && secondary == null) {
                    secondary = f;
                }
            }
        }

        if (secondary != null) {
            AetheriumClient.LOGGER.warn(
                "[Aetherium] Surface format: R8G8B8A8_UNORM (secondary fallback — primary unavailable)"
            );
            return secondary;
        }

        // Last-resort fallback: whatever the driver gives us first.
        VkSurfaceFormatKHR fallback = formats.get(0);
        AetheriumClient.LOGGER.warn(
            "[Aetherium] Surface format: {} / {} (driver fallback — preferred formats unavailable)",
            fallback.format(),
            fallback.colorSpace()
        );
        return fallback;
    }

    private static int choosePresentMode(IntBuffer modes) {
        boolean hasFifoRelaxed = false;

        for (int i = 0; i < modes.capacity(); i++) {
            int m = modes.get(i);
            if (m == VK_PRESENT_MODE_MAILBOX_KHR) {
                AetheriumClient.LOGGER.info(
                    "[Aetherium] Present mode: MAILBOX (lowest latency)"
                );
                return VK_PRESENT_MODE_MAILBOX_KHR;
            }
            if (m == VK_PRESENT_MODE_FIFO_RELAXED_KHR) {
                hasFifoRelaxed = true;
            }
        }

        if (hasFifoRelaxed) {
            AetheriumClient.LOGGER.info(
                "[Aetherium] Present mode: FIFO_RELAXED (adaptive vsync)"
            );
            return VK_PRESENT_MODE_FIFO_RELAXED_KHR;
        }

        AetheriumClient.LOGGER.info(
            "[Aetherium] Present mode: FIFO (guaranteed vsync fallback)"
        );
        return VK_PRESENT_MODE_FIFO_KHR;
    }

    private static VkExtent2D chooseExtent(
        VkSurfaceCapabilitiesKHR caps,
        int framebufferW,
        int framebufferH,
        MemoryStack stack
    ) {
        if (caps.currentExtent().width() != 0xFFFFFFFF) {
            // Driver has set a specific extent — respect it.
            return caps.currentExtent();
        }

        // Clamp our desired size into the supported range.
        int w = Math.max(
            caps.minImageExtent().width(),
            Math.min(caps.maxImageExtent().width(), framebufferW)
        );
        int h = Math.max(
            caps.minImageExtent().height(),
            Math.min(caps.maxImageExtent().height(), framebufferH)
        );

        return VkExtent2D.calloc(stack).set(w, h);
    }

    private void logSwapchainSummary() {
        String formatName = switch (swapchainFormat) {
            case VK_FORMAT_B8G8R8A8_SRGB -> "VK_FORMAT_B8G8R8A8_SRGB";
            case VK_FORMAT_R8G8B8A8_UNORM -> "VK_FORMAT_R8G8B8A8_UNORM";
            default -> "Format #" + swapchainFormat;
        };
        String modeName = switch (swapchainPresentMode) {
            case VK_PRESENT_MODE_MAILBOX_KHR -> "MAILBOX";
            case VK_PRESENT_MODE_FIFO_RELAXED_KHR -> "FIFO_RELAXED";
            case VK_PRESENT_MODE_FIFO_KHR -> "FIFO";
            case VK_PRESENT_MODE_IMMEDIATE_KHR -> "IMMEDIATE";
            default -> "Mode #" + swapchainPresentMode;
        };

        AetheriumClient.LOGGER.info(
            "[Aetherium] ╔═══════════════════════════════════════════════════════════╗"
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║              SWAPCHAIN CREATED SUCCESSFULLY               ║"
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ╠═══════════════════════════════════════════════════════════╣"
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║  Format       : {}",
            formatName
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║  Present Mode : {}",
            modeName
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║  Extent       : {}×{}",
            swapchainWidth,
            swapchainHeight
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║  Images       : {}",
            swapchainImages.length
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║  Image Views  : {}",
            swapchainImageViews.length
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ╚═══════════════════════════════════════════════════════════╝"
        );
    }

    public long getSwapchain() {
        return swapchain;
    }

    public int getSwapchainFormat() {
        return swapchainFormat;
    }

    public int getSwapchainColorSpace() {
        return swapchainColorSpace;
    }

    public int getSwapchainPresentMode() {
        return swapchainPresentMode;
    }

    public int getSwapchainWidth() {
        return swapchainWidth;
    }

    public int getSwapchainHeight() {
        return swapchainHeight;
    }

    public long[] getSwapchainImages() {
        return swapchainImages;
    }

    public long[] getSwapchainImageViews() {
        return swapchainImageViews;
    }

    public int getImageCount() {
        return swapchainImages.length;
    }
}
