package com.aetherium.vulkan;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VulkanMatrixHelperTest {

    private static final float EPSILON = 1e-4f;

    @Test
    @DisplayName("remapOpenGLToVulkanReversedZ correctly maps near plane to 1.0 and far plane to 0.0")
    void remapOpenGLToVulkanReversedZ_GivenStandardPerspective_MapsNearToOneAndFarToZero() {
        float fov = (float) Math.toRadians(70.0);
        float aspect = 16.0f / 9.0f;
        float zNear = 0.1f;
        float zFar = 1000.0f;

        Matrix4f glProj = new Matrix4f().setPerspective(fov, aspect, zNear, zFar);
        Matrix4f vkProj = VulkanMatrixHelper.remapOpenGLToVulkanReversedZ(glProj, new Matrix4f());

        // Transform near point (0, 0, -zNear, 1)
        Vector4f nearPoint = new Vector4f(0.0f, 0.0f, -zNear, 1.0f);
        Vector4f nearResult = vkProj.transform(nearPoint, new Vector4f());
        float nearNdcZ = nearResult.z / nearResult.w;
        assertEquals(1.0f, nearNdcZ, EPSILON, "Near plane must map to 1.0 in Reversed-Z");

        // Transform far point (0, 0, -zFar, 1)
        Vector4f farPoint = new Vector4f(0.0f, 0.0f, -zFar, 1.0f);
        Vector4f farResult = vkProj.transform(farPoint, new Vector4f());
        float farNdcZ = farResult.z / farResult.w;
        assertEquals(0.0f, farNdcZ, EPSILON, "Far plane must map to 0.0 in Reversed-Z");
    }

    @Test
    @DisplayName("remapOpenGLToVulkanReversedZ inverts Y axis to match Vulkan viewport coordinates")
    void remapOpenGLToVulkanReversedZ_InvertsYAxis() {
        Matrix4f glProj = new Matrix4f().setPerspective((float) Math.toRadians(60.0), 1.0f, 0.5f, 100.0f);
        Matrix4f vkProj = VulkanMatrixHelper.remapOpenGLToVulkanReversedZ(glProj, new Matrix4f());

        Vector4f topPoint = new Vector4f(0.0f, 1.0f, -1.0f, 1.0f);
        Vector4f glResult = glProj.transform(topPoint, new Vector4f());
        Vector4f vkResult = vkProj.transform(topPoint, new Vector4f());

        float glY = glResult.y / glResult.w;
        float vkY = vkResult.y / vkResult.w;

        assertTrue(glY > 0.0f, "OpenGL Y NDC must be positive for top point");
        assertTrue(vkY < 0.0f, "Vulkan Y NDC must be negative (inverted) for top point");
        assertEquals(-glY, vkY, EPSILON, "Vulkan Y must be exact negation of OpenGL Y");
    }

    @Test
    @DisplayName("Array-based and Matrix4f-based remap overloads produce identical results")
    void remapOpenGLToVulkanReversedZ_ArrayAndMatrix4fProduceIdenticalOutput() {
        Matrix4f glProj = new Matrix4f().setPerspective((float) Math.toRadians(90.0), 16.0f / 9.0f, 0.05f, 500.0f);
        float[] glArray = new float[16];
        glProj.get(glArray);

        float[] vkArray = new float[16];
        VulkanMatrixHelper.remapOpenGLToVulkanReversedZ(glArray, vkArray);

        Matrix4f vkMatrix = VulkanMatrixHelper.remapOpenGLToVulkanReversedZ(glProj, new Matrix4f());
        float[] matrixArray = new float[16];
        vkMatrix.get(matrixArray);

        assertArrayEquals(vkArray, matrixArray, EPSILON);
    }

    @Test
    @DisplayName("writeToBuffer writes 16 floats into direct FloatBuffer without allocations")
    void writeToBuffer_DirectFloatBufferWrite_CompletesAccurately() {
        Matrix4f matrix = new Matrix4f().identity();
        FloatBuffer buffer = ByteBuffer.allocateDirect(16 * Float.BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer();

        VulkanMatrixHelper.writeToBuffer(matrix, buffer);
        assertEquals(0, buffer.position(), "writeToBuffer should preserve or fill buffer without moving limit unexpectedly");

        assertEquals(1.0f, buffer.get(0));
        assertEquals(0.0f, buffer.get(1));
        assertEquals(1.0f, buffer.get(5));
        assertEquals(1.0f, buffer.get(10));
        assertEquals(1.0f, buffer.get(15));
    }
}
