package com.aetherium.utils;

import org.lwjgl.vulkan.VK10;

public class VulkanUtils {

    public static void vkCheck(int result) {
        if (result != VK10.VK_SUCCESS) {
            throw new IllegalStateException(
                "Vulkan operation failed with result: " + result
            );
        }
    }
}
