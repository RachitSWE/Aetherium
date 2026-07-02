package com.aetherium.vulkan;

/**
 * Custom matrix math utility for Aetherium coordinate conversions.
 * Implements column-major matrices matching standard shader layouts.
 */
public final class VulkanMatrixHelper {

    private VulkanMatrixHelper() {}

    /**
     * Constructs a standard Vulkan perspective projection matrix mapping depth Z to [0, 1].
     * Matrix is column-major.
     */
    public static void perspectiveVulkan(float fovYRad, float aspect, float zNear, float zFar, float[] dest) {
        float h = 1.0f / (float) Math.tan(fovYRad * 0.5f);
        float w = h / aspect;
        float range = zNear - zFar;

        dest[0] = w;    dest[4] = 0.0f; dest[8]  = 0.0f;               dest[12] = 0.0f;
        dest[1] = 0.0f; dest[5] = h;    dest[9]  = 0.0f;               dest[13] = 0.0f;
        dest[2] = 0.0f; dest[6] = 0.0f; dest[10] = zFar / range;       dest[14] = (zFar * zNear) / range;
        dest[3] = 0.0f; dest[7] = 0.0f; dest[11] = -1.0f;              dest[15] = 0.0f;
    }

    /**
     * Constructs a Vulkan Infinite Reversed-Z perspective projection matrix.
     * Near plane maps to 1.0, Far plane maps to 0.0 (placed at infinity).
     * Matrix is column-major.
     */
    public static void perspectiveReversedZ(float fovYRad, float aspect, float zNear, float[] dest) {
        float h = 1.0f / (float) Math.tan(fovYRad * 0.5f);
        float w = h / aspect;

        dest[0] = w;    dest[4] = 0.0f; dest[8]  = 0.0f;               dest[12] = 0.0f;
        dest[1] = 0.0f; dest[5] = h;    dest[9]  = 0.0f;               dest[13] = 0.0f;
        dest[2] = 0.0f; dest[6] = 0.0f; dest[10] = 0.0f;               dest[14] = zNear;
        dest[3] = 0.0f; dest[7] = 0.0f; dest[11] = -1.0f;              dest[15] = 0.0f;
    }

    /**
     * Converts an existing OpenGL projection matrix [-1, 1] to a Vulkan projection matrix [0, 1]
     * and applies Y-axis inversion.
     * Matrix is column-major.
     */
    public static void remapOpenGLToVulkanReversedZ(float[] glMatrix, float[] dest) {
        // Remap matrix defined column-major:
        // x_vk = x_gl
        // y_vk = -y_gl
        // z_vk = 0.5 * z_gl + 0.5 * w_gl (Reversed-Z is applied after by swapping components)
        
        dest[0] = glMatrix[0];
        dest[1] = -glMatrix[1];
        dest[2] = 0.5f * (glMatrix[2] + glMatrix[3]);
        dest[3] = glMatrix[3];

        dest[4] = glMatrix[4];
        dest[5] = -glMatrix[5];
        dest[6] = 0.5f * (glMatrix[6] + glMatrix[7]);
        dest[7] = glMatrix[7];

        dest[8] = glMatrix[8];
        dest[9] = -glMatrix[9];
        dest[10] = 0.5f * (glMatrix[10] + glMatrix[11]);
        dest[11] = glMatrix[11];

        dest[12] = glMatrix[12];
        dest[13] = -glMatrix[13];
        dest[14] = 0.5f * (glMatrix[14] + glMatrix[15]);
        dest[15] = glMatrix[15];
    }
}
