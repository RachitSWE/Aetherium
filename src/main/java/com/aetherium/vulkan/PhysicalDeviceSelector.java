package com.aetherium.vulkan;

import static org.lwjgl.vulkan.KHRDynamicRendering.*;
import static org.lwjgl.vulkan.KHRSurface.*;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK11.*;
import static org.lwjgl.vulkan.VK12.*;
import static org.lwjgl.vulkan.VK13.*;

import com.aetherium.AetheriumClient;
import com.aetherium.utils.VulkanUtils;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

public final class PhysicalDeviceSelector {

    // -------------------------------------------------------------------------
    // Extension name constants
    // -------------------------------------------------------------------------

    // Tier 4a gate
    private static final String EXT_CONDITIONAL_RENDERING =
        "VK_EXT_conditional_rendering";
    // Tier 1 gate
    private static final String EXT_MESH_SHADER = "VK_EXT_mesh_shader";
    // Tier 2 fallback (for devices exposing dynamic rendering as extension pre-1.3)
    private static final String KHR_DYNAMIC_RENDERING =
        "VK_KHR_dynamic_rendering";
    // Tier 2 fallback (for devices exposing timeline semaphores as extension pre-1.2)
    private static final String KHR_TIMELINE_SEMAPHORE =
        "VK_KHR_timeline_semaphore";
    // Tier 3 fallback (for devices exposing BDA as extension pre-1.2)
    private static final String KHR_BUFFER_DEVICE_ADDRESS =
        "VK_KHR_buffer_device_address";

    private static final int SCORE_DISCRETE_GPU = 10_000;
    private static final int SCORE_INTEGRATED_GPU = 1_000;
    private static final int SCORE_VIRTUAL_GPU = 500;
    private static final int SCORE_CPU_DEVICE = 100;
    private static final int SCORE_VRAM_UNIT_BYTES = 64 * 1024 * 1024;

    private record DeviceCandidate(
        VkPhysicalDevice device,
        String name,
        HardwareCapabilityTier tier,
        long vramBytes,
        int score,
        QueueFamilyIndices queueFamilies,
        // Feature flags — drive tier classification AND are forwarded to Task 1.4 logical device setup
        boolean supportsMeshShader,
        boolean supportsDynamicRendering,
        boolean supportsSynchronization2,
        boolean supportsTimelineSemaphores,
        boolean supportsBufferDeviceAddress,
        boolean supportsMultiDrawIndirect,
        boolean supportsDescriptorIndexing,
        boolean supportsConditionalRendering
    ) {}

    private VkPhysicalDevice selectedDevice;
    private HardwareCapabilityTier selectedTier =
        HardwareCapabilityTier.UNSUPPORTED;
    private QueueFamilyIndices selectedQueueFamilies;
    private String selectedDeviceName = "<none>";
    private long selectedDeviceVram = 0L;

    // Feature flags — persisted from the winning DeviceCandidate so that
    // LogicalDeviceManager (Task 1.4) can read them without re-querying Vulkan.
    private boolean selectedSupportsMeshShader = false;
    private boolean selectedSupportsDynamicRendering = false;
    private boolean selectedSupportsSynchronization2 = false;
    private boolean selectedSupportsTimelineSemaphores = false;
    private boolean selectedSupportsBufferDeviceAddress = false;
    private boolean selectedSupportsMultiDrawIndirect = false;
    private boolean selectedSupportsDescriptorIndexing = false;
    private boolean selectedSupportsConditionalRendering = false;

    public void selectPhysicalDevice(VkInstance instance) {
        AetheriumClient.LOGGER.info(
            "[Aetherium] ═══════════ Physical Device Selection ═══════════"
        );

        // --- 1. Enumerate physical devices -----------------------------------------------
        List<DeviceCandidate> candidates;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer pDeviceCount = stack.ints(0);
            VulkanUtils.vkCheck(
                vkEnumeratePhysicalDevices(instance, pDeviceCount, null)
            );

            int deviceCount = pDeviceCount.get(0);
            if (deviceCount == 0) {
                throw new IllegalStateException(
                    "[Aetherium] vkEnumeratePhysicalDevices returned 0 devices. " +
                        "Ensure a Vulkan-capable GPU and driver are installed."
                );
            }

            AetheriumClient.LOGGER.info(
                "[Aetherium] Detected {} Vulkan-capable device(s).",
                deviceCount
            );

            org.lwjgl.PointerBuffer pDevices = stack.mallocPointer(deviceCount);
            VulkanUtils.vkCheck(
                vkEnumeratePhysicalDevices(instance, pDeviceCount, pDevices)
            );

            candidates = new ArrayList<>(deviceCount);

            for (int i = 0; i < deviceCount; i++) {
                VkPhysicalDevice device = new VkPhysicalDevice(
                    pDevices.get(i),
                    instance
                );
                // Each device gets its own stack frame — prevents stack overflow for
                // large extension tables on systems with many GPU extensions.
                try (MemoryStack deviceStack = MemoryStack.stackPush()) {
                    DeviceCandidate candidate = evaluateDevice(
                        device,
                        deviceStack
                    );
                    candidates.add(candidate);
                }
            }
        }

        // --- 3. Log all candidates -------------------------------------------------------
        AetheriumClient.LOGGER.info(
            "[Aetherium] ┌─────────────────────────────────────────────────────────────┐"
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] │                  GPU Enumeration Results                    │"
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ├──────┬──────────────────────────────────┬──────────┬────────┤"
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] │ Stat │ Device Name                      │ VRAM MiB │  Score │"
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ├──────┼──────────────────────────────────┼──────────┼────────┤"
        );

        for (DeviceCandidate c : candidates) {
            String status = c.tier().isSupported() ? "CAND" : "SKIP";
            // Truncate name to fit the table (max 32 chars)
            String name =
                c.name().length() > 32
                    ? c.name().substring(0, 29) + "..."
                    : c.name();
            // Use String.format for column-width control — SLF4J only supports {}
            AetheriumClient.LOGGER.info(
                "[Aetherium] │ {} │",
                String.format(
                    "%-4s │ %-32s │ %8s MiB │ %6s",
                    status,
                    name,
                    c.vramBytes() / (1024L * 1024L),
                    c.tier().isSupported() ? c.score() : "-"
                )
            );
            AetheriumClient.LOGGER.info(
                "[Aetherium] │      │   Tier: {}",
                c.tier().getDisplayName()
            );
        }
        AetheriumClient.LOGGER.info(
            "[Aetherium] └──────┴──────────────────────────────────┴──────────┴────────┘"
        );

        // --- 4. Select highest-scoring supported device ----------------------------------
        DeviceCandidate best = null;
        for (DeviceCandidate c : candidates) {
            if (!c.tier().isSupported()) {
                continue; // Reject anything below Vulkan 1.1
            }
            if (!c.queueFamilies().isComplete()) {
                AetheriumClient.LOGGER.warn(
                    "[Aetherium] Skipping '{}' — no graphics-capable queue family found.",
                    c.name()
                );
                continue;
            }
            if (best == null || c.score() > best.score()) {
                best = c;
            }
        }

        if (best == null) {
            throw new IllegalStateException(
                "[Aetherium] No suitable physical device found. " +
                    "Aetherium requires Vulkan 1.1 or higher with a graphics-capable queue. " +
                    "Please update your GPU drivers."
            );
        }

        // --- 5. Commit selection ---------------------------------------------------------
        selectedDevice = best.device();
        selectedTier = best.tier();
        selectedQueueFamilies = best.queueFamilies();
        selectedDeviceName = best.name();
        selectedDeviceVram = best.vramBytes();
        // Persist feature flags for Task 1.4 logical device creation
        selectedSupportsMeshShader = best.supportsMeshShader();
        selectedSupportsDynamicRendering = best.supportsDynamicRendering();
        selectedSupportsSynchronization2 = best.supportsSynchronization2();
        selectedSupportsTimelineSemaphores = best.supportsTimelineSemaphores();
        selectedSupportsBufferDeviceAddress =
            best.supportsBufferDeviceAddress();
        selectedSupportsMultiDrawIndirect = best.supportsMultiDrawIndirect();
        selectedSupportsDescriptorIndexing = best.supportsDescriptorIndexing();
        selectedSupportsConditionalRendering =
            best.supportsConditionalRendering();

        // --- 6. Log final selection summary ----------------------------------------------
        AetheriumClient.LOGGER.info(
            "[Aetherium] ╔═══════════════════════════════════════════════════════════╗"
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║           SELECTED PHYSICAL DEVICE                        ║"
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ╠═══════════════════════════════════════════════════════════╣"
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║  GPU Name       : {}",
            selectedDeviceName
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║  Hardware Tier  : {}",
            selectedTier.getDisplayName()
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║  VRAM           : {} MiB",
            selectedDeviceVram / (1024L * 1024L)
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║  Score          : {}",
            best.score()
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║  Queue Families : {}",
            selectedQueueFamilies
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ╠═══════════════════════════════════════════════════════════╣"
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║  Feature Flags (tier drivers + Task 1.4 inputs):"
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║    [T1] meshShader           = {}",
            best.supportsMeshShader()
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║    [T2] dynamicRendering     = {}",
            best.supportsDynamicRendering()
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║    [T2] synchronization2     = {}",
            best.supportsSynchronization2()
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║    [T2] timelineSemaphores   = {}",
            best.supportsTimelineSemaphores()
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║    [T3] bufferDeviceAddress  = {}",
            best.supportsBufferDeviceAddress()
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║    [T3] multiDrawIndirect    = {}",
            best.supportsMultiDrawIndirect()
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║    [T4] descriptorIndexing   = {}",
            best.supportsDescriptorIndexing()
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ║    [T4] conditionalRendering = {}",
            best.supportsConditionalRendering()
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] ╚═══════════════════════════════════════════════════════════╝"
        );
    }

    private DeviceCandidate evaluateDevice(
        VkPhysicalDevice device,
        MemoryStack stack
    ) {
        VkPhysicalDeviceProperties baseProps =
            VkPhysicalDeviceProperties.calloc(stack);
        vkGetPhysicalDeviceProperties(device, baseProps);

        String name = baseProps.deviceNameString();
        int deviceType = baseProps.deviceType();
        int apiVersion = baseProps.apiVersion();
        int apiMajor = (apiVersion >> 22) & 0x7F;
        int apiMinor = (apiVersion >> 12) & 0x3FF;

        AetheriumClient.LOGGER.debug(
            "[Aetherium]   Evaluating: {} - Vulkan {}.{} | type={}",
            name,
            apiMajor,
            apiMinor,
            deviceTypeString(deviceType)
        );

        boolean hasMeshShader = checkExtensionSupport(device, EXT_MESH_SHADER);
        boolean hasKhrDynamicRendering = checkExtensionSupport(
            device,
            KHR_DYNAMIC_RENDERING
        );
        boolean hasKhrTimelineSemaphore = checkExtensionSupport(
            device,
            KHR_TIMELINE_SEMAPHORE
        );
        boolean hasKhrBufferDeviceAddr = checkExtensionSupport(
            device,
            KHR_BUFFER_DEVICE_ADDRESS
        );
        boolean hasConditionalRendering = checkExtensionSupport(
            device,
            EXT_CONDITIONAL_RENDERING
        );

        boolean dynamicRendering = false;
        boolean synchronization2 = false;
        boolean timelineSemaphores = false;
        boolean bufferDeviceAddress = false;
        boolean descriptorIndexing = false;
        boolean multiDrawIndirect = false;

        if (apiMajor > 1 || (apiMajor == 1 && apiMinor >= 1)) {
            long nextChain = VK_NULL_HANDLE;

            VkPhysicalDeviceVulkan13Features vk13 = null;
            VkPhysicalDeviceVulkan12Features vk12 = null;
            VkPhysicalDeviceDynamicRenderingFeaturesKHR dynamicRenderingFeatures = null;

            if (apiMajor > 1 || (apiMajor == 1 && apiMinor >= 3)) {
                vk13 = VkPhysicalDeviceVulkan13Features.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES)
                    .pNext(nextChain);
                nextChain = vk13.address();
            } else if (hasKhrDynamicRendering) {
                dynamicRenderingFeatures = VkPhysicalDeviceDynamicRenderingFeaturesKHR.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DYNAMIC_RENDERING_FEATURES_KHR)
                    .pNext(nextChain);
                nextChain = dynamicRenderingFeatures.address();
            }

            if (apiMajor > 1 || (apiMajor == 1 && apiMinor >= 2)) {
                vk12 = VkPhysicalDeviceVulkan12Features.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES)
                    .pNext(nextChain);
                nextChain = vk12.address();
            }

            VkPhysicalDeviceFeatures2 features2 = VkPhysicalDeviceFeatures2.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2)
                .pNext(nextChain);

            vkGetPhysicalDeviceFeatures2(device, features2);

            // VK12 core fields (zeroed on <1.2 devices — acceptable, extension fallback below)
            if (vk12 != null) {
                descriptorIndexing = vk12.descriptorIndexing();
                timelineSemaphores = vk12.timelineSemaphore() || hasKhrTimelineSemaphore;
                bufferDeviceAddress = vk12.bufferDeviceAddress() || hasKhrBufferDeviceAddr;
            } else {
                descriptorIndexing = false;
                timelineSemaphores = hasKhrTimelineSemaphore;
                bufferDeviceAddress = hasKhrBufferDeviceAddr;
            }

            if (vk13 != null) {
                dynamicRendering = vk13.dynamicRendering();
                synchronization2 = vk13.synchronization2();
            } else if (dynamicRenderingFeatures != null) {
                dynamicRendering = dynamicRenderingFeatures.dynamicRendering();
                synchronization2 = false; // Sync2 is Vulkan 1.3 core only
            } else {
                dynamicRendering = false;
                synchronization2 = false;
            }

            // Base VkPhysicalDeviceFeatures — available at all Vulkan versions
            multiDrawIndirect = features2.features().multiDrawIndirect();
        }

        HardwareCapabilityTier tier = classifyTier(
            apiMajor,
            apiMinor,
            hasMeshShader,
            dynamicRendering,
            timelineSemaphores,
            bufferDeviceAddress,
            multiDrawIndirect,
            hasConditionalRendering
        );

        // ---- E. Query device-local VRAM ---------------------------------------------------
        long vramBytes = queryDeviceLocalVram(device, stack);

        // ---- F. Locate queue families -----------------------------------------------------
        QueueFamilyIndices queueFamilies = findQueueFamilies(device, stack);

        // ---- G. Compute score ------------------------------------------------------------
        int score = computeScore(deviceType, vramBytes, tier, queueFamilies);

        return new DeviceCandidate(
            device,
            name,
            tier,
            vramBytes,
            score,
            queueFamilies,
            hasMeshShader,
            dynamicRendering,
            synchronization2,
            timelineSemaphores,
            bufferDeviceAddress,
            multiDrawIndirect,
            descriptorIndexing,
            hasConditionalRendering
        );
    }

    private static HardwareCapabilityTier classifyTier(
        int apiMajor,
        int apiMinor,
        boolean hasMeshShader,
        boolean hasDynamicRendering,
        boolean hasTimelineSemaphore,
        boolean hasBufferDeviceAddress,
        boolean hasMultiDrawIndirect,
        boolean hasConditionalRendering
    ) {
        boolean meetsMinimum = apiMajor > 1 || (apiMajor == 1 && apiMinor >= 1);
        if (!meetsMinimum) {
            return HardwareCapabilityTier.UNSUPPORTED;
        }

        boolean isVulkan14OrHigher = apiMajor > 1 || (apiMajor == 1 && apiMinor >= 4);
        boolean isVulkan13OrHigher = apiMajor > 1 || (apiMajor == 1 && apiMinor >= 3);
        boolean isVulkan12OrHigher = apiMajor > 1 || (apiMajor == 1 && apiMinor >= 2);

        if (isVulkan14OrHigher && hasMeshShader) {
            return HardwareCapabilityTier.TIER_1;
        }
        if (isVulkan13OrHigher && hasDynamicRendering && hasTimelineSemaphore) {
            return HardwareCapabilityTier.TIER_2;
        }
        if (isVulkan12OrHigher && hasBufferDeviceAddress && hasMultiDrawIndirect) {
            return HardwareCapabilityTier.TIER_3;
        }
        if (hasConditionalRendering) {
            return HardwareCapabilityTier.TIER_4A;
        }
        return HardwareCapabilityTier.TIER_4B;
    }

    private static long queryDeviceLocalVram(
        VkPhysicalDevice device,
        MemoryStack stack
    ) {
        VkPhysicalDeviceMemoryProperties memProps =
            VkPhysicalDeviceMemoryProperties.calloc(stack);
        vkGetPhysicalDeviceMemoryProperties(device, memProps);

        long maxVram = 0L;
        int heapCount = memProps.memoryHeapCount();
        for (int i = 0; i < heapCount; i++) {
            VkMemoryHeap heap = memProps.memoryHeaps(i);
            if ((heap.flags() & VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) != 0) {
                maxVram = Math.max(maxVram, heap.size());
            }
        }
        return maxVram;
    }

    private static boolean checkExtensionSupport(
        VkPhysicalDevice device,
        String extensionName
    ) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer pCount = stack.ints(0);

            int countResult = vkEnumerateDeviceExtensionProperties(
                device,
                (String) null,
                pCount,
                null
            );
            if (countResult != VK_SUCCESS) {
                AetheriumClient.LOGGER.warn(
                    "[Aetherium] vkEnumerateDeviceExtensionProperties (count) returned {}",
                    countResult
                );
                return false;
            }

            int count = pCount.get(0);
            if (count == 0) {
                return false;
            }

            VkExtensionProperties.Buffer exts = VkExtensionProperties.malloc(
                count
            );
            try {
                int enumResult = vkEnumerateDeviceExtensionProperties(
                    device,
                    (String) null,
                    pCount,
                    exts
                );
                if (enumResult != VK_SUCCESS) {
                    AetheriumClient.LOGGER.warn(
                        "[Aetherium] vkEnumerateDeviceExtensionProperties (enum) returned {}",
                        enumResult
                    );
                    return false;
                }

                for (int i = 0; i < count; i++) {
                    if (
                        extensionName.equals(exts.get(i).extensionNameString())
                    ) {
                        return true;
                    }
                }
                return false;
            } finally {
                exts.free(); // Explicit free — this buffer is NOT on the MemoryStack
            }
        }
    }

    private static QueueFamilyIndices findQueueFamilies(
        VkPhysicalDevice device,
        MemoryStack stack
    ) {
        IntBuffer pCount = stack.ints(0);
        vkGetPhysicalDeviceQueueFamilyProperties(device, pCount, null);
        int count = pCount.get(0);

        VkQueueFamilyProperties.Buffer families =
            VkQueueFamilyProperties.malloc(count, stack);
        vkGetPhysicalDeviceQueueFamilyProperties(device, pCount, families);

        int graphicsFamily = -1;
        int computeFamily = -1;
        int transferFamily = -1;
        boolean dedicatedCompute = false;
        boolean dedicatedTransfer = false;

        for (int i = 0; i < count; i++) {
            VkQueueFamilyProperties family = families.get(i);
            int flags = family.queueFlags();

            boolean hasGraphics = (flags & VK_QUEUE_GRAPHICS_BIT) != 0;
            boolean hasCompute = (flags & VK_QUEUE_COMPUTE_BIT) != 0;
            boolean hasTransfer = (flags & VK_QUEUE_TRANSFER_BIT) != 0;

            if (hasGraphics && graphicsFamily < 0) {
                graphicsFamily = i;
            }

            if (hasCompute && !hasGraphics && !dedicatedCompute) {
                computeFamily = i;
                dedicatedCompute = true;
            }
            if (
                hasTransfer && !hasGraphics && !hasCompute && !dedicatedTransfer
            ) {
                transferFamily = i;
                dedicatedTransfer = true;
            }
        }

        if (computeFamily < 0) {
            computeFamily = graphicsFamily; // share with graphics
        }
        if (transferFamily < 0) {
            // Prefer compute over graphics for transfer fallback (avoids stalling 3D pipeline)
            transferFamily =
                computeFamily >= 0 ? computeFamily : graphicsFamily;
        }

        return new QueueFamilyIndices(
            graphicsFamily,
            computeFamily,
            transferFamily,
            dedicatedCompute,
            dedicatedTransfer
        );
    }

    private static int computeScore(
        int deviceType,
        long vramBytes,
        HardwareCapabilityTier tier,
        QueueFamilyIndices queues
    ) {
        int score = 0;

        // 1. Device type — the dominant factor
        score += switch (deviceType) {
            case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU -> SCORE_DISCRETE_GPU;
            case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU -> SCORE_INTEGRATED_GPU;
            case VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU -> SCORE_VIRTUAL_GPU;
            case VK_PHYSICAL_DEVICE_TYPE_CPU -> SCORE_CPU_DEVICE;
            default -> 0; // VK_PHYSICAL_DEVICE_TYPE_OTHER
        };

        // 2. VRAM — 1 point per 64 MiB of device-local memory
        score += (int) (vramBytes / SCORE_VRAM_UNIT_BYTES);

        // 3. Hardware tier — secondary differentiator for same device-type candidates
        score += switch (tier) {
            case TIER_1 -> 800;
            case TIER_2 -> 600;
            case TIER_3 -> 400;
            case TIER_4A -> 200;
            case TIER_4B -> 100;
            default -> 0; // UNSUPPORTED devices are excluded before scoring
        };

        if (queues != null) {
            if (queues.dedicatedCompute) score += 50;
            if (queues.dedicatedTransfer) score += 50;
        }

        return score;
    }

    private static String deviceTypeString(int type) {
        return switch (type) {
            case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU -> "DISCRETE_GPU";
            case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU -> "INTEGRATED_GPU";
            case VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU -> "VIRTUAL_GPU";
            case VK_PHYSICAL_DEVICE_TYPE_CPU -> "CPU";
            default -> "OTHER";
        };
    }

    public VkPhysicalDevice getSelectedDevice() {
        return selectedDevice;
    }

    public HardwareCapabilityTier getSelectedTier() {
        return selectedTier;
    }

    public QueueFamilyIndices getSelectedQueueFamilies() {
        return selectedQueueFamilies;
    }

    public String getSelectedDeviceName() {
        return selectedDeviceName;
    }

    public long getSelectedDeviceVram() {
        return selectedDeviceVram;
    }

    public boolean selectedSupportsMeshShader() {
        return selectedSupportsMeshShader;
    }

    public boolean selectedSupportsDynamicRendering() {
        return selectedSupportsDynamicRendering;
    }

    public boolean selectedSupportsSynchronization2() {
        return selectedSupportsSynchronization2;
    }

    public boolean selectedSupportsTimelineSemaphores() {
        return selectedSupportsTimelineSemaphores;
    }

    public boolean selectedSupportsBufferDeviceAddress() {
        return selectedSupportsBufferDeviceAddress;
    }

    public boolean selectedSupportsMultiDrawIndirect() {
        return selectedSupportsMultiDrawIndirect;
    }

    public boolean selectedSupportsDescriptorIndexing() {
        return selectedSupportsDescriptorIndexing;
    }

    public boolean selectedSupportsConditionalRendering() {
        return selectedSupportsConditionalRendering;
    }

    public QueueFamilyIndices queryPresentFamily(long surface) {
        if (selectedDevice == null) {
            throw new IllegalStateException(
                "[Aetherium] queryPresentFamily called before selectPhysicalDevice()"
            );
        }
        if (surface == VK_NULL_HANDLE) {
            throw new IllegalArgumentException(
                "[Aetherium] queryPresentFamily called with VK_NULL_HANDLE surface"
            );
        }

        QueueFamilyIndices existing = selectedQueueFamilies;
        int resolvedPresent = -1;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Query the number of queue families on the device
            IntBuffer pFamilyCount = stack.ints(0);
            vkGetPhysicalDeviceQueueFamilyProperties(
                selectedDevice,
                pFamilyCount,
                null
            );
            int familyCount = pFamilyCount.get(0);

            IntBuffer pSupported = stack.ints(0);

            VulkanUtils.vkCheck(
                vkGetPhysicalDeviceSurfaceSupportKHR(
                    selectedDevice,
                    existing.graphicsFamily,
                    surface,
                    pSupported
                )
            );
            if (pSupported.get(0) == VK_TRUE) {
                resolvedPresent = existing.graphicsFamily;
            }

            if (resolvedPresent < 0) {
                for (int i = 0; i < familyCount; i++) {
                    if (i == existing.graphicsFamily) continue; // already checked
                    pSupported.put(0, 0);
                    VulkanUtils.vkCheck(
                        vkGetPhysicalDeviceSurfaceSupportKHR(
                            selectedDevice,
                            i,
                            surface,
                            pSupported
                        )
                    );
                    if (pSupported.get(0) == VK_TRUE) {
                        resolvedPresent = i;
                        break;
                    }
                }
            }
        }

        if (resolvedPresent < 0) {
            throw new IllegalStateException(
                "[Aetherium] No queue family on '" +
                    selectedDeviceName +
                    "' supports presentation to the VkSurfaceKHR. " +
                    "This is a driver or platform configuration error."
            );
        }

        AetheriumClient.LOGGER.info(
            "[Aetherium] Present family resolved: family {} ({})",
            resolvedPresent,
            resolvedPresent == existing.graphicsFamily
                ? "shared with graphics"
                : "dedicated present"
        );

        QueueFamilyIndices updated = new QueueFamilyIndices(
            existing.graphicsFamily,
            existing.computeFamily,
            existing.transferFamily,
            existing.dedicatedCompute,
            existing.dedicatedTransfer,
            resolvedPresent
        );

        selectedQueueFamilies = updated;
        return updated;
    }
}
