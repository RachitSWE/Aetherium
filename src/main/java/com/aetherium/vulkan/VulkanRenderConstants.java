package com.aetherium.vulkan;

import static org.lwjgl.vulkan.VK10.VK_COMPARE_OP_GREATER_OR_EQUAL;

public final class VulkanRenderConstants {

    private VulkanRenderConstants() {}

    /**
     * Clear depth value for Reversed-Z depth buffering.
     * In Reversed-Z, the near plane is mapped to 1.0f and the far plane is mapped to 0.0f.
     * Therefore, to clear the depth buffer to the farthest possible depth, we clear it to 0.0f.
     */
    public static final float CLEAR_DEPTH_REVERSED_Z = 0.0f;

    /**
     * Compare operation for Reversed-Z depth buffering.
     * Since closer geometry has depth values closer to 1.0f (greater), the depth test passes
     * if the incoming fragment's depth is greater than or equal to the currently stored depth.
     */
    public static final int COMPARE_OP_REVERSED_Z = VK_COMPARE_OP_GREATER_OR_EQUAL;
}
