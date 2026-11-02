package com.aetherium.vulkan;

import static org.lwjgl.vulkan.EXTDebugUtils.*;
import static org.lwjgl.vulkan.KHRSurface.*;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK11.*;

import com.aetherium.AetheriumClient;
import com.aetherium.utils.VulkanUtils;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.PointerBuffer;
import org.lwjgl.glfw.GLFWVulkan;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

public class VulkanContext {

    private static volatile VulkanContext instance;

    private VulkanContext() {}

    public static VulkanContext getInstance() {
        VulkanContext localRef = instance;
        if (localRef == null) {
            synchronized (VulkanContext.class) {
                localRef = instance;
                if (localRef == null) {
                    instance = localRef = new VulkanContext();
                }
            }
        }
        return localRef;
    }

    private VkInstance vkInstance;
    private long debugMessenger;
    private VkDebugUtilsMessengerCallbackEXT debugCallback;

    private PhysicalDeviceSelector physicalDeviceSelector;

    private LogicalDeviceManager logicalDeviceManager;

    private SwapchainManager swapchainManager;

    private com.aetherium.vulkan.memory.VmaManager vmaManager;

    private com.aetherium.vulkan.memory.VramBudgetMonitor vramBudgetMonitor;

    private long surfaceHandle = VK_NULL_HANDLE;

    public void initHardware() {
        AetheriumClient.LOGGER.info(
            "[Aetherium] Initializing Vulkan hardware context..."
        );

        createInstance();

        physicalDeviceSelector = new PhysicalDeviceSelector();
        physicalDeviceSelector.selectPhysicalDevice(vkInstance);

        logicalDeviceManager = new LogicalDeviceManager();
        logicalDeviceManager.createLogicalDevice(
            physicalDeviceSelector.getSelectedDevice(),
            physicalDeviceSelector.getSelectedTier(),
            physicalDeviceSelector.getSelectedQueueFamilies(),
            physicalDeviceSelector
        );

        boolean isBda = physicalDeviceSelector.selectedSupportsBufferDeviceAddress();
        boolean isBudget = PhysicalDeviceSelector.checkExtensionSupport(
            physicalDeviceSelector.getSelectedDevice(),
            "VK_EXT_memory_budget"
        );
        this.vmaManager = new com.aetherium.vulkan.memory.VmaManager();
        this.vmaManager.init(
            vkInstance,
            physicalDeviceSelector.getSelectedDevice(),
            logicalDeviceManager.getLogicalDevice(),
            isBda,
            isBudget
        );
        this.vramBudgetMonitor = new com.aetherium.vulkan.memory.VramBudgetMonitor(
            physicalDeviceSelector.getSelectedDevice(),
            isBudget
        );

        AetheriumClient.LOGGER.info(
            "[Aetherium] Hardware context and VMA initialized successfully."
        );
    }

    public void initApplication(
        long surface,
        int framebufferW,
        int framebufferH
    ) {
        if (logicalDeviceManager == null || physicalDeviceSelector == null) {
            throw new IllegalStateException(
                "[Aetherium] initApplication() called before initHardware() completed."
            );
        }
        if (surface == VK_NULL_HANDLE) {
            throw new IllegalArgumentException(
                "[Aetherium] initApplication() called with VK_NULL_HANDLE surface. " +
                    "WindowMixin must call setSurface() before initApplication()."
            );
        }

        this.surfaceHandle = surface;

        AetheriumClient.LOGGER.info(
            "[Aetherium] ═══════════ Application Context Init ═══════════"
        );

        QueueFamilyIndices queues = physicalDeviceSelector.queryPresentFamily(
            surface
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] Queue families after present resolution: {}",
            queues
        );

        AetheriumClient.LOGGER.info(
            "[Aetherium] Phase 1 surface init complete. " +
                "Swapchain deferred to Phase 8 (OpenGL still holds the window present chain)."
        );

        AetheriumClient.LOGGER.info(
            "[Aetherium] Application context initialized successfully."
        );
    }

    public void activateSwapchain(int framebufferW, int framebufferH) {
        if (surfaceHandle == VK_NULL_HANDLE) {
            throw new IllegalStateException(
                "[Aetherium] activateSwapchain() called before surface is initialised."
            );
        }
        AetheriumClient.LOGGER.info(
            "[Aetherium] ═══════════ Swapchain Activation (Phase 8) ═══════════"
        );
        swapchainManager = new SwapchainManager();
        swapchainManager.create(
            logicalDeviceManager.getLogicalDevice(),
            physicalDeviceSelector.getSelectedDevice(),
            surfaceHandle,
            physicalDeviceSelector.getSelectedQueueFamilies(),
            framebufferW,
            framebufferH
        );
        AetheriumClient.LOGGER.info(
            "[Aetherium] Swapchain activated successfully."
        );
    }

    public void cleanupApplication(VkDevice device) {
        if (swapchainManager != null) {
            swapchainManager.destroy(device);
            swapchainManager = null;
        }
        if (surfaceHandle != VK_NULL_HANDLE && vkInstance != null) {
            vkDestroySurfaceKHR(vkInstance, surfaceHandle, null);
            AetheriumClient.LOGGER.info("[Aetherium] VkSurfaceKHR destroyed.");
            surfaceHandle = VK_NULL_HANDLE;
        }
        AetheriumClient.LOGGER.info(
            "[Aetherium] Application context cleaned up."
        );
    }

    private void createInstance() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkApplicationInfo appInfo = VkApplicationInfo.calloc(stack);
            appInfo.sType(VK_STRUCTURE_TYPE_APPLICATION_INFO);
            appInfo.pApplicationName(stack.UTF8("Aetherium"));
            appInfo.applicationVersion(VK_MAKE_VERSION(1, 0, 0));
            appInfo.pEngineName(stack.UTF8("Aetherium Engine"));
            appInfo.engineVersion(VK_MAKE_VERSION(1, 0, 0));
            appInfo.apiVersion(VK_API_VERSION_1_1);

            VkInstanceCreateInfo createInfo = VkInstanceCreateInfo.calloc(
                stack
            );
            createInfo.sType(VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO);
            createInfo.pApplicationInfo(appInfo);

            if (!org.lwjgl.glfw.GLFW.glfwInit()) {
                throw new IllegalStateException(
                    "[Aetherium] Failed to initialize GLFW."
                );
            }
            if (!GLFWVulkan.glfwVulkanSupported()) {
                throw new IllegalStateException(
                    "[Aetherium] Vulkan is not supported on this machine! " +
                        "Please update your GPU drivers."
                );
            }

            PointerBuffer glfwExtensions =
                GLFWVulkan.glfwGetRequiredInstanceExtensions();
            if (glfwExtensions == null) {
                throw new IllegalStateException(
                    "[Aetherium] glfwGetRequiredInstanceExtensions returned null."
                );
            }

            boolean validationAvailable = isValidationLayerAvailable(stack);

            PointerBuffer extensions;
            if (validationAvailable) {
                extensions = stack.mallocPointer(glfwExtensions.capacity() + 1);
                extensions.put(glfwExtensions);
                extensions.put(stack.UTF8(VK_EXT_DEBUG_UTILS_EXTENSION_NAME));
            } else {
                if (FabricLoader.getInstance().isDevelopmentEnvironment()) {
                    throw new IllegalStateException(
                        "[Aetherium] VK_LAYER_KHRONOS_validation is not installed. " +
                            "The Vulkan SDK is required for development builds."
                    );
                }
                extensions = stack.mallocPointer(glfwExtensions.capacity());
                extensions.put(glfwExtensions);
                AetheriumClient.LOGGER.warn(
                    "[Aetherium] Validation layers unavailable — running without validation. " +
                        "Install the Vulkan SDK for development."
                );
            }
            extensions.flip();
            createInfo.ppEnabledExtensionNames(extensions);

            if (validationAvailable) {
                PointerBuffer layers = stack.mallocPointer(1);
                layers.put(stack.UTF8("VK_LAYER_KHRONOS_validation"));
                layers.flip();
                createInfo.ppEnabledLayerNames(layers);
            }

            PointerBuffer pInstance = stack.mallocPointer(1);
            VulkanUtils.checkVk(
                vkCreateInstance(createInfo, null, pInstance),
                "vkCreateInstance"
            );
            vkInstance = new VkInstance(pInstance.get(0), createInfo);

            AetheriumClient.LOGGER.info(
                "[Aetherium] Successfully created VkInstance."
            );

            if (validationAvailable) {
                setupDebugMessenger();
            }
        }
    }

    private boolean isValidationLayerAvailable(MemoryStack stack) {
        java.nio.IntBuffer pCount = stack.ints(0);
        vkEnumerateInstanceLayerProperties(pCount, null);
        int count = pCount.get(0);
        if (count == 0) {
            return false;
        }
        VkLayerProperties.Buffer layers = VkLayerProperties.malloc(
            count,
            stack
        );
        vkEnumerateInstanceLayerProperties(pCount, layers);
        for (int i = 0; i < layers.capacity(); i++) {
            if (
                "VK_LAYER_KHRONOS_validation".equals(
                    layers.get(i).layerNameString()
                )
            ) {
                return true;
            }
        }
        return false;
    }

    private void setupDebugMessenger() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDebugUtilsMessengerCreateInfoEXT createInfo =
                VkDebugUtilsMessengerCreateInfoEXT.calloc(stack);
            createInfo.sType(
                VK_STRUCTURE_TYPE_DEBUG_UTILS_MESSENGER_CREATE_INFO_EXT
            );
            createInfo.messageSeverity(
                VK_DEBUG_UTILS_MESSAGE_SEVERITY_VERBOSE_BIT_EXT |
                    VK_DEBUG_UTILS_MESSAGE_SEVERITY_INFO_BIT_EXT |
                    VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT |
                    VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT
            );
            createInfo.messageType(
                VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT |
                    VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT |
                    VK_DEBUG_UTILS_MESSAGE_TYPE_PERFORMANCE_BIT_EXT
            );

            this.debugCallback = VkDebugUtilsMessengerCallbackEXT.create(
                (messageSeverity, messageTypes, pCallbackData, pUserData) -> {
                    VkDebugUtilsMessengerCallbackDataEXT data =
                        VkDebugUtilsMessengerCallbackDataEXT.create(
                            pCallbackData
                        );
                    int messageId = data.messageIdNumber();

                    if (messageId == 0x7f2b1d3a || messageId == 0xd3e5124f) {
                        return VK_FALSE;
                    }

                    String msg = data.pMessageString();
                    if (
                        (messageSeverity &
                            VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT) !=
                        0
                    ) {
                        AetheriumClient.LOGGER.error(
                            "[Vulkan Validation] {}",
                            msg
                        );
                    } else if (
                        (messageSeverity &
                            VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT) !=
                        0
                    ) {
                        AetheriumClient.LOGGER.warn(
                            "[Vulkan Validation] {}",
                            msg
                        );
                    } else {
                        AetheriumClient.LOGGER.info(
                            "[Vulkan Validation] {}",
                            msg
                        );
                    }
                    return VK_FALSE;
                }
            );

            createInfo.pfnUserCallback(this.debugCallback);

            long[] pDebugMessenger = new long[1];
            VulkanUtils.checkVk(
                vkCreateDebugUtilsMessengerEXT(
                    vkInstance,
                    createInfo,
                    null,
                    pDebugMessenger
                ),
                "vkCreateDebugUtilsMessengerEXT"
            );
            debugMessenger = pDebugMessenger[0];

            AetheriumClient.LOGGER.info(
                "[Aetherium] Debug messenger registered."
            );
        }
    }

    public VkInstance getVkInstance() {
        return vkInstance;
    }

    public VkPhysicalDevice getPhysicalDevice() {
        return physicalDeviceSelector != null
            ? physicalDeviceSelector.getSelectedDevice()
            : null;
    }

    public HardwareCapabilityTier getHardwareTier() {
        return physicalDeviceSelector != null
            ? physicalDeviceSelector.getSelectedTier()
            : HardwareCapabilityTier.UNSUPPORTED;
    }

    public QueueFamilyIndices getQueueFamilyIndices() {
        return physicalDeviceSelector != null
            ? physicalDeviceSelector.getSelectedQueueFamilies()
            : null;
    }

    public VkDevice getLogicalDevice() {
        return logicalDeviceManager != null
            ? logicalDeviceManager.getLogicalDevice()
            : null;
    }

    public VkQueue getGraphicsQueue() {
        return logicalDeviceManager != null
            ? logicalDeviceManager.getGraphicsQueue()
            : null;
    }

    public VkQueue getComputeQueue() {
        return logicalDeviceManager != null
            ? logicalDeviceManager.getComputeQueue()
            : null;
    }

    public VkQueue getTransferQueue() {
        return logicalDeviceManager != null
            ? logicalDeviceManager.getTransferQueue()
            : null;
    }

    public SwapchainManager getSwapchainManager() {
        return swapchainManager;
    }

    public void setSurface(long surface) {
        this.surfaceHandle = surface;
    }

    public long getSurface() {
        return surfaceHandle;
    }

    public void handleWindowResize(int newWidth, int newHeight) {
        if (newWidth <= 0 || newHeight <= 0) {
            AetheriumClient.LOGGER.warn(
                "[Aetherium] Window minimized ({}x{}); deferring swapchain recreation.",
                newWidth,
                newHeight
            );
            return;
        }
        if (swapchainManager != null && logicalDeviceManager != null && surfaceHandle != VK_NULL_HANDLE) {
            swapchainManager.recreate(
                logicalDeviceManager.getLogicalDevice(),
                physicalDeviceSelector.getSelectedDevice(),
                surfaceHandle,
                physicalDeviceSelector.getSelectedQueueFamilies(),
                newWidth,
                newHeight
            );
        }
    }

    public void destroy() {
        if (logicalDeviceManager != null && logicalDeviceManager.getLogicalDevice() != null) {
            vkDeviceWaitIdle(logicalDeviceManager.getLogicalDevice());
        }
        if (swapchainManager != null && logicalDeviceManager != null) {
            swapchainManager.destroy(logicalDeviceManager.getLogicalDevice());
            swapchainManager = null;
        }
        if (surfaceHandle != VK_NULL_HANDLE && vkInstance != null) {
            vkDestroySurfaceKHR(vkInstance, surfaceHandle, null);
            AetheriumClient.LOGGER.warn(
                "[Aetherium] VkSurfaceKHR destroyed in hardware teardown — " +
                    "cleanupApplication() was not called before destroy()."
            );
            surfaceHandle = VK_NULL_HANDLE;
        }
        if (vmaManager != null) {
            vmaManager.destroy();
            vmaManager = null;
        }
        if (logicalDeviceManager != null) {
            logicalDeviceManager.destroy();
            logicalDeviceManager = null;
        }
        if (debugMessenger != 0L && vkInstance != null) {
            vkDestroyDebugUtilsMessengerEXT(vkInstance, debugMessenger, null);
            if (debugCallback != null) {
                debugCallback.free();
                debugCallback = null;
            }
            debugMessenger = 0L;
        }
        if (vkInstance != null) {
            vkDestroyInstance(vkInstance, null);
            vkInstance = null;
        }
    }

    public com.aetherium.vulkan.memory.VmaManager getVmaManager() {
        return this.vmaManager;
    }

    public com.aetherium.vulkan.memory.VramBudgetMonitor getVramBudgetMonitor() {
        return this.vramBudgetMonitor;
    }
}
