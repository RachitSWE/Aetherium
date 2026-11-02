package com.aetherium.vulkan;

import static org.lwjgl.vulkan.EXTConditionalRendering.*;
import static org.lwjgl.vulkan.EXTMeshShader.*;
import static org.lwjgl.vulkan.KHRBufferDeviceAddress.*;
import static org.lwjgl.vulkan.KHRDynamicRendering.*;
import static org.lwjgl.vulkan.KHRSwapchain.*;
import static org.lwjgl.vulkan.KHRTimelineSemaphore.*;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK12.*;
import static org.lwjgl.vulkan.VK13.*;

import com.aetherium.AetheriumClient;
import com.aetherium.utils.VulkanUtils;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.SequencedSet;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

public final class LogicalDeviceManager {

    private static final String EXT_NAME_SWAPCHAIN =
        VK_KHR_SWAPCHAIN_EXTENSION_NAME;
    private static final String EXT_NAME_DYNAMIC_RENDERING =
        VK_KHR_DYNAMIC_RENDERING_EXTENSION_NAME;
    private static final String EXT_NAME_TIMELINE_SEMAPHORE =
        VK_KHR_TIMELINE_SEMAPHORE_EXTENSION_NAME;
    private static final String EXT_NAME_BUFFER_DEVICE_ADDR =
        VK_KHR_BUFFER_DEVICE_ADDRESS_EXTENSION_NAME;
    private static final String EXT_NAME_MESH_SHADER =
        VK_EXT_MESH_SHADER_EXTENSION_NAME;
    private static final String EXT_NAME_COND_RENDERING =
        VK_EXT_CONDITIONAL_RENDERING_EXTENSION_NAME;

    private VkDevice logicalDevice;
    private VkQueue graphicsQueue;
    private VkQueue computeQueue;
    private VkQueue transferQueue;
    private VkQueue presentQueue;
    private boolean destroyed = false;

    public void createLogicalDevice(
        VkPhysicalDevice physicalDevice,
        HardwareCapabilityTier tier,
        QueueFamilyIndices queues,
        PhysicalDeviceSelector selector
    ) {
        AetheriumClient.LOGGER.info(
            "[Aetherium] ═══════════ Logical Device Creation ═══════════"
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] Hardware tier     : {}",
            tier.getDisplayName()
        );

        VkPhysicalDeviceFeatures2 features2 = null;
        VkPhysicalDeviceVulkan12Features vk12Features = null;
        VkPhysicalDeviceVulkan13Features vk13Features = null;
        VkPhysicalDeviceDynamicRenderingFeaturesKHR dynamicRenderingFeatures = null;
        VkPhysicalDeviceMeshShaderFeaturesEXT meshFeatures = null;
        VkPhysicalDeviceConditionalRenderingFeaturesEXT condFeatures = null;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            List<String> requiredExts = buildExtensionList(tier, selector);
            logExtensions(requiredExts);

            PointerBuffer ppExtensions = stack.mallocPointer(
                requiredExts.size()
            );
            for (String ext : requiredExts) {
                ppExtensions.put(stack.UTF8(ext));
            }
            ppExtensions.flip();

            SequencedSet<Integer> uniqueFamilies = new LinkedHashSet<>();
            uniqueFamilies.add(queues.graphicsFamily);
            uniqueFamilies.add(queues.computeFamily);
            uniqueFamilies.add(queues.transferFamily);
            if (queues.presentFamily >= 0) {
                uniqueFamilies.add(queues.presentFamily);
            }

            int uniqueCount = uniqueFamilies.size();
            AetheriumClient.LOGGER.info(
                "[Aetherium] Unique queue families : {} ({})",
                uniqueCount,
                uniqueFamilies
            );

            FloatBuffer priorities = stack.floats(1.0f, 0.8f, 0.8f, 0.8f);

            VkDeviceQueueCreateInfo.Buffer queueCreateInfos =
                VkDeviceQueueCreateInfo.calloc(uniqueCount, stack);

            int idx = 0;
            for (int familyIndex : uniqueFamilies) {
                queueCreateInfos
                    .get(idx)
                    .sType(VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO)
                    .queueFamilyIndex(familyIndex)
                    // Each unique family gets exactly ONE queue (index 0) with the
                    // highest priority slot relevant to that family's role.
                    .pQueuePriorities(stack.floats(priorities.get(idx)));
                idx++;
            }

            features2 = VkPhysicalDeviceFeatures2.calloc().sType(
                VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2
            );

            // Base VkPhysicalDeviceFeatures — always enable multiDrawIndirect when available
            if (selector.selectedSupportsMultiDrawIndirect()) {
                features2.features().multiDrawIndirect(true);
            }

            long nextChain = VK_NULL_HANDLE; // bottom of the pNext chain

            // --- Tier 1: mesh shaders (EXT) ---
            if (selector.selectedSupportsMeshShader()) {
                meshFeatures = VkPhysicalDeviceMeshShaderFeaturesEXT.calloc()
                    .sType(
                        VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_MESH_SHADER_FEATURES_EXT
                    )
                    .meshShader(true)
                    .taskShader(true)
                    .pNext(nextChain);
                nextChain = meshFeatures.address();
                AetheriumClient.LOGGER.info(
                    "[Aetherium] Feature chain: MeshShader (EXT) ENABLED"
                );
            }

            // --- Tier 2+: Vulkan 1.3 core features ---
            if (
                tier.hasVulkan13Features() && (
                    selector.selectedSupportsDynamicRendering() ||
                    selector.selectedSupportsSynchronization2()
                )
            ) {
                vk13Features = VkPhysicalDeviceVulkan13Features.calloc()
                    .sType(
                        VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES
                    )
                    .pNext(nextChain);

                if (selector.selectedSupportsDynamicRendering()) {
                    vk13Features.dynamicRendering(true);
                    AetheriumClient.LOGGER.info(
                        "[Aetherium] Feature chain: dynamicRendering ENABLED (core 1.3)"
                    );
                }
                // synchronization2 is core 1.3 ONLY — gated on the silicon-validated flag.
                // Sub-1.3 devices that expose dynamicRendering via VK_KHR_dynamic_rendering
                // do NOT have synchronization2 available, so we must not blindly enable it.
                if (selector.selectedSupportsSynchronization2()) {
                    vk13Features.synchronization2(true);
                    AetheriumClient.LOGGER.info(
                        "[Aetherium] Feature chain: synchronization2 ENABLED (core 1.3)"
                    );
                }

                nextChain = vk13Features.address();
            } else if (selector.selectedSupportsDynamicRendering()) {
                dynamicRenderingFeatures = VkPhysicalDeviceDynamicRenderingFeaturesKHR.calloc()
                    .sType(
                        VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DYNAMIC_RENDERING_FEATURES_KHR
                    )
                    .dynamicRendering(true)
                    .pNext(nextChain);
                nextChain = dynamicRenderingFeatures.address();
                AetheriumClient.LOGGER.info(
                    "[Aetherium] Feature chain: dynamicRendering (KHR extension) ENABLED"
                );
            }

            // --- Tier 3+: Vulkan 1.2 core features ---
            if (
                tier.hasVulkan12Features() && (
                    selector.selectedSupportsTimelineSemaphores() ||
                    selector.selectedSupportsBufferDeviceAddress() ||
                    selector.selectedSupportsDescriptorIndexing()
                )
            ) {
                vk12Features = VkPhysicalDeviceVulkan12Features.calloc()
                    .sType(
                        VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES
                    )
                    .pNext(nextChain);

                if (selector.selectedSupportsTimelineSemaphores()) {
                    vk12Features.timelineSemaphore(true);
                    AetheriumClient.LOGGER.info(
                        "[Aetherium] Feature chain: timelineSemaphore ENABLED"
                    );
                }
                if (selector.selectedSupportsBufferDeviceAddress()) {
                    vk12Features.bufferDeviceAddress(true);
                    AetheriumClient.LOGGER.info(
                        "[Aetherium] Feature chain: bufferDeviceAddress ENABLED"
                    );
                }
                if (selector.selectedSupportsDescriptorIndexing()) {
                    vk12Features
                        .descriptorIndexing(true)
                        .shaderSampledImageArrayNonUniformIndexing(true)
                        .runtimeDescriptorArray(true)
                        .descriptorBindingPartiallyBound(true)
                        .descriptorBindingVariableDescriptorCount(true);
                    AetheriumClient.LOGGER.info(
                        "[Aetherium] Feature chain: descriptorIndexing ENABLED"
                    );
                }

                nextChain = vk12Features.address();
            }

            // --- Tier 4a: conditional rendering (EXT, standalone chain) ---
            // Conditional rendering does NOT chain into the Vulkan 1.2/1.3 structs —
            // it is an extension feature struct that hangs directly off features2.
            if (selector.selectedSupportsConditionalRendering()) {
                condFeatures =
                    VkPhysicalDeviceConditionalRenderingFeaturesEXT.calloc()
                        .sType(
                            VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_CONDITIONAL_RENDERING_FEATURES_EXT
                        )
                        .conditionalRendering(true)
                        .pNext(nextChain);
                nextChain = condFeatures.address();
                AetheriumClient.LOGGER.info(
                    "[Aetherium] Feature chain: conditionalRendering (EXT) ENABLED"
                );
            }

            // Attach the assembled pNext chain to features2
            features2.pNext(nextChain);

            VkDeviceCreateInfo deviceCreateInfo = VkDeviceCreateInfo.calloc(
                stack
            )
                .sType(VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO)
                .pQueueCreateInfos(queueCreateInfos)
                .ppEnabledExtensionNames(ppExtensions)
                // pEnabledFeatures must be null when features are passed via pNext chain.
                // Mixing both is defined but makes the feature set ambiguous.
                .pEnabledFeatures(null)
                .pNext(features2.address());

            PointerBuffer pDevice = stack.mallocPointer(1);
            VulkanUtils.checkVk(
                vkCreateDevice(physicalDevice, deviceCreateInfo, null, pDevice),
                "vkCreateDevice"
            );
            logicalDevice = new VkDevice(
                pDevice.get(0),
                physicalDevice,
                deviceCreateInfo
            );

            AetheriumClient.LOGGER.info(
                "[Aetherium] VkDevice created successfully."
            );

            PointerBuffer pQueue = stack.mallocPointer(1);

            vkGetDeviceQueue(logicalDevice, queues.graphicsFamily, 0, pQueue);
            graphicsQueue = new VkQueue(pQueue.get(0), logicalDevice);

            vkGetDeviceQueue(logicalDevice, queues.computeFamily, 0, pQueue);
            computeQueue = new VkQueue(pQueue.get(0), logicalDevice);

            vkGetDeviceQueue(logicalDevice, queues.transferFamily, 0, pQueue);
            transferQueue = new VkQueue(pQueue.get(0), logicalDevice);

            if (queues.presentFamily >= 0) {
                vkGetDeviceQueue(logicalDevice, queues.presentFamily, 0, pQueue);
                presentQueue = new VkQueue(pQueue.get(0), logicalDevice);
            } else {
                presentQueue = graphicsQueue;
            }

            // -----------------------------------------------------------------
            // 7. Log queue retrieval summary
            // -----------------------------------------------------------------
            AetheriumClient.LOGGER.info(
                "[Aetherium] ╔══════════════════════════════════════════════╗"
            );
            AetheriumClient.LOGGER.info(
                "[Aetherium] ║        LOGICAL DEVICE — QUEUE SUMMARY        ║"
            );
            AetheriumClient.LOGGER.info(
                "[Aetherium] ╠══════════════════════════════════════════════╣"
            );
            AetheriumClient.LOGGER.info(
                "[Aetherium] ║  Graphics Queue  : family {} (handle 0x{})",
                queues.graphicsFamily,
                Long.toHexString(graphicsQueue.address())
            );
            AetheriumClient.LOGGER.info(
                "[Aetherium] ║  Compute Queue   : family {} (handle 0x{})",
                queues.computeFamily,
                Long.toHexString(computeQueue.address())
            );
            AetheriumClient.LOGGER.info(
                "[Aetherium] ║  Transfer Queue  : family {} (handle 0x{})",
                queues.transferFamily,
                Long.toHexString(transferQueue.address())
            );
            AetheriumClient.LOGGER.info(
                "[Aetherium] ║  Dedicated Compute  : {}",
                queues.dedicatedCompute
            );
            AetheriumClient.LOGGER.info(
                "[Aetherium] ║  Dedicated Transfer : {}",
                queues.dedicatedTransfer
            );
            AetheriumClient.LOGGER.info(
                "[Aetherium] ╚══════════════════════════════════════════════╝"
            );
        } finally {
            if (meshFeatures != null) {
                meshFeatures.free();
            }
            if (vk13Features != null) {
                vk13Features.free();
            }
            if (dynamicRenderingFeatures != null) {
                dynamicRenderingFeatures.free();
            }
            if (vk12Features != null) {
                vk12Features.free();
            }
            if (condFeatures != null) {
                condFeatures.free();
            }
            if (features2 != null) {
                features2.free();
            }
        }
    }

    public void destroy() {
        if (destroyed) {
            AetheriumClient.LOGGER.warn(
                "[Aetherium] LogicalDeviceManager.destroy() called more than once — ignoring."
            );
            return;
        }
        if (logicalDevice != null) {
            vkDeviceWaitIdle(logicalDevice);
            vkDestroyDevice(logicalDevice, null);
            logicalDevice = null;
            graphicsQueue = null;
            computeQueue = null;
            transferQueue = null;
            presentQueue = null;
            AetheriumClient.LOGGER.info(
                "[Aetherium] Logical Device destroyed."
            );
        }
        destroyed = true;
    }

    public VkQueue getPresentQueue() {
        return presentQueue != null ? presentQueue : graphicsQueue;
    }

    public VkDevice getLogicalDevice() {
        return logicalDevice;
    }

    public VkQueue getGraphicsQueue() {
        return graphicsQueue;
    }

    public VkQueue getComputeQueue() {
        return computeQueue;
    }

    public VkQueue getTransferQueue() {
        return transferQueue;
    }

    private List<String> buildExtensionList(
        HardwareCapabilityTier tier,
        PhysicalDeviceSelector selector
    ) {
        List<String> exts = new ArrayList<>();
        // Always required
        exts.add(EXT_NAME_SWAPCHAIN);

        // Tier 2: dynamic rendering — if on sub-1.3 core, the KHR extension provides it
        if (
            selector.selectedSupportsDynamicRendering() &&
            !tier.hasVulkan13Features()
        ) {
            exts.add(EXT_NAME_DYNAMIC_RENDERING);
        }

        // Tier 2/3: timeline semaphore — KHR extension path for sub-1.2 core
        if (
            selector.selectedSupportsTimelineSemaphores() &&
            !tier.hasVulkan12Features()
        ) {
            exts.add(EXT_NAME_TIMELINE_SEMAPHORE);
        }

        // Tier 3: buffer device address — KHR extension path for sub-1.2 core
        if (
            selector.selectedSupportsBufferDeviceAddress() &&
            !tier.hasVulkan12Features()
        ) {
            exts.add(EXT_NAME_BUFFER_DEVICE_ADDR);
        }

        // Tier 1: mesh shaders (always via EXT, no core promotion yet)
        if (selector.selectedSupportsMeshShader()) {
            exts.add(EXT_NAME_MESH_SHADER);
        }

        // Tier 4a: conditional rendering (always via EXT)
        if (selector.selectedSupportsConditionalRendering()) {
            exts.add(EXT_NAME_COND_RENDERING);
        }

        return exts;
    }

    /** Logs the extension list at INFO level for the validation review trail. */
    private void logExtensions(List<String> exts) {
        AetheriumClient.LOGGER.info(
            "[Aetherium] Device extensions to enable ({}):",
            exts.size()
        );
        for (String ext : exts) {
            AetheriumClient.LOGGER.info("[Aetherium]   + {}", ext);
        }
    }
}
