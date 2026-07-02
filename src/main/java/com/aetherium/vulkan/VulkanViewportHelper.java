package com.aetherium.vulkan;

import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkViewport;

public final class VulkanViewportHelper {

    private VulkanViewportHelper() {}

    /**
     * Configures a VkViewport with a negative height to trigger hardware-level Y-inversion.
     * Starts at the bottom of the window (y = height) and extends upwards (height = -height).
     */
    public static void createNegativeViewport(float width, float height, VkViewport dest) {
        dest.x(0.0f);
        dest.y(height); // Start at the bottom
        dest.width(width);
        dest.height(-height); // Negative height flips Y in rasterizer
        dest.minDepth(0.0f);
        dest.maxDepth(1.0f);
    }

    /**
     * Configures a standard VkRect2D scissor to clip rendering to the window bounds.
     */
    public static void createScissor(int width, int height, VkRect2D dest) {
        dest.offset().x(0);
        dest.offset().y(0);
        dest.extent().width(width);
        dest.extent().height(height);
    }
}
