package com.aetherium.vulkan;

import org.lwjgl.vulkan.VkPhysicalDevice;

public record DeviceCandidate(
    VkPhysicalDevice device,
    String name,
    HardwareCapabilityTier tier,
    long vramBytes,
    int score,
    QueueFamilyIndices queueFamilies,
    boolean supportsMeshShader,
    boolean supportsDynamicRendering,
    boolean supportsSynchronization2,
    boolean supportsTimelineSemaphores,
    boolean supportsBufferDeviceAddress,
    boolean supportsMultiDrawIndirect,
    boolean supportsDescriptorIndexing,
    boolean supportsConditionalRendering
) {}
