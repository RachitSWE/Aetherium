package com.aetherium.utils;

import com.aetherium.vulkan.VulkanException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VK10;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VulkanUtilsTest {

    @Test
    @DisplayName("checkVk with VK_SUCCESS completes without throwing")
    void checkVk_GivenVkSuccess_CompletesWithoutThrowing() {
        assertDoesNotThrow(() -> VulkanUtils.checkVk(VK10.VK_SUCCESS, "test context"));
        assertDoesNotThrow(() -> VulkanUtils.vkCheck(VK10.VK_SUCCESS));
    }

    @Test
    @DisplayName("checkVk with VK_ERROR_DEVICE_LOST throws VulkanException with structured error metadata")
    void checkVk_GivenVkErrorDeviceLost_ThrowsVulkanExceptionWithExpectedDetails() {
        VulkanException ex = assertThrows(
            VulkanException.class,
            () -> VulkanUtils.checkVk(VK10.VK_ERROR_DEVICE_LOST, "device teardown")
        );

        assertEquals(VK10.VK_ERROR_DEVICE_LOST, ex.getResultCode());
        assertEquals("VK_ERROR_DEVICE_LOST", ex.getResultName());
        assertEquals("device teardown", ex.getContext());
        assertTrue(ex.getMessage().contains("VK_ERROR_DEVICE_LOST"));
        assertTrue(ex.getMessage().contains("device teardown"));
    }

    @Test
    @DisplayName("checkVk with VK_ERROR_OUT_OF_DEVICE_MEMORY throws VulkanException")
    void checkVk_GivenVkErrorOutOfDeviceMemory_ThrowsVulkanException() {
        VulkanException ex = assertThrows(
            VulkanException.class,
            () -> VulkanUtils.checkVk(VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY, "buffer allocation")
        );

        assertEquals(VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY, ex.getResultCode());
        assertEquals("VK_ERROR_OUT_OF_DEVICE_MEMORY", ex.getResultName());
        assertEquals("buffer allocation", ex.getContext());
    }

    @Test
    @DisplayName("resultToString maps known and unknown Vulkan result codes")
    void resultToString_GivenKnownAndUnknownCodes_ReturnsCorrectSymbols() {
        assertEquals("VK_SUCCESS", VulkanUtils.resultToString(VK10.VK_SUCCESS));
        assertEquals("VK_ERROR_DEVICE_LOST", VulkanUtils.resultToString(VK10.VK_ERROR_DEVICE_LOST));
        assertEquals("VK_SUBOPTIMAL_KHR", VulkanUtils.resultToString(KHRSwapchain.VK_SUBOPTIMAL_KHR));
        assertTrue(VulkanUtils.resultToString(-99999).startsWith("VK_UNKNOWN_ERROR_"));
    }
}
