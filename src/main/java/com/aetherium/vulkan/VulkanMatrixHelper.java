package com.aetherium.vulkan;

import java.nio.FloatBuffer;
import org.joml.Matrix4f;

/**
 * Custom matrix math utility for Aetherium coordinate conversions.
 * Implements column-major matrices matching standard SPIR-V shader layouts.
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
     * Converts an existing OpenGL projection matrix [-1, 1] to a Vulkan Reversed-Z matrix [1, 0]
     * with Y-axis inversion.
     * Transformation formula:
     * x_vk = x_gl
     * y_vk = -y_gl
     * z_vk = -0.5 * z_gl + 0.5 * w_gl = 0.5 * (w_gl - z_gl)
     * w_vk = w_gl
     * Matrix is column-major.
     */
    public static void remapOpenGLToVulkanReversedZ(float[] glMatrix, float[] dest) {
        dest[0] = glMatrix[0];
        dest[1] = -glMatrix[1];
        dest[2] = 0.5f * (glMatrix[3] - glMatrix[2]);
        dest[3] = glMatrix[3];

        dest[4] = glMatrix[4];
        dest[5] = -glMatrix[5];
        dest[6] = 0.5f * (glMatrix[7] - glMatrix[6]);
        dest[7] = glMatrix[7];

        dest[8] = glMatrix[8];
        dest[9] = -glMatrix[9];
        dest[10] = 0.5f * (glMatrix[11] - glMatrix[10]);
        dest[11] = glMatrix[11];

        dest[12] = glMatrix[12];
        dest[13] = -glMatrix[13];
        dest[14] = 0.5f * (glMatrix[15] - glMatrix[14]);
        dest[15] = glMatrix[15];
    }

    /**
     * In-place conversion of an existing JOML Matrix4f from OpenGL NDC to Vulkan Reversed-Z.
     * Operates without any heap allocation to comply with PRD AP-2.
     */
    public static Matrix4f remapOpenGLToVulkanReversedZ(Matrix4f matrix) {
        return remapOpenGLToVulkanReversedZ(matrix, matrix);
    }

    /**
     * Converts a source OpenGL Matrix4f to a destination Vulkan Reversed-Z Matrix4f.
     * Operates without heap allocations.
     */
    public static Matrix4f remapOpenGLToVulkanReversedZ(Matrix4f src, Matrix4f dest) {
        float m00 = src.m00();
        float m01 = -src.m01();
        float m02 = 0.5f * (src.m03() - src.m02());
        float m03 = src.m03();

        float m10 = src.m10();
        float m11 = -src.m11();
        float m12 = 0.5f * (src.m13() - src.m12());
        float m13 = src.m13();

        float m20 = src.m20();
        float m21 = -src.m21();
        float m22 = 0.5f * (src.m23() - src.m22());
        float m23 = src.m23();

        float m30 = src.m30();
        float m31 = -src.m31();
        float m32 = 0.5f * (src.m33() - src.m32());
        float m33 = src.m33();

        dest.set(
            m00, m01, m02, m03,
            m10, m11, m12, m13,
            m20, m21, m22, m23,
            m30, m31, m32, m33
        );
        return dest;
    }

    /**
     * Writes a column-major Matrix4f directly into an off-heap direct FloatBuffer without allocating Java wrapper objects.
     */
    public static void writeToBuffer(Matrix4f matrix, FloatBuffer dest) {
        matrix.get(dest);
    }
}
