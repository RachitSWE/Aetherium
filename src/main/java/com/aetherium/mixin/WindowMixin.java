package com.aetherium.mixin;

import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;

import com.aetherium.AetheriumClient;
import com.aetherium.utils.VulkanUtils;
import com.aetherium.vulkan.VulkanContext;
import com.mojang.blaze3d.platform.Window;
import java.nio.LongBuffer;
import org.lwjgl.glfw.GLFWVulkan;
import org.lwjgl.system.MemoryStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Window.class, priority = 900)
public class WindowMixin {

    @Inject(method = "<init>", at = @At("RETURN"))
    private void onWindowCreated(CallbackInfo ci) {
        Window self = (Window) (Object) this;
        VulkanContext ctx = VulkanContext.getInstance();

        if (ctx.getLogicalDevice() == null) {
            AetheriumClient.LOGGER.warn(
                "[Aetherium] WindowMixin: Vulkan hardware context is not initialised — " +
                    "skipping surface creation. Vulkan rendering will be unavailable."
            );
            return;
        }

        long windowHandle = self.handle();
        if (windowHandle == 0L) {
            AetheriumClient.LOGGER.error(
                "[Aetherium] WindowMixin: GLFW window handle is null after constructor " +
                    "RETURN. Cannot create VkSurfaceKHR."
            );
            return;
        }

        long surface;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer pSurface = stack.mallocLong(1);
            int result = GLFWVulkan.glfwCreateWindowSurface(
                ctx.getVkInstance(),
                windowHandle,
                null,
                pSurface
            );
            VulkanUtils.checkVk(result, "glfwCreateWindowSurface");
            surface = pSurface.get(0);
        } catch (Exception e) {
            AetheriumClient.LOGGER.error(
                "[Aetherium] Failed to create cross-platform GLFW VkSurfaceKHR. " +
                    "Vulkan rendering disabled.",
                e
            );
            return;
        }

        if (surface == VK_NULL_HANDLE) {
            AetheriumClient.LOGGER.error(
                "[Aetherium] glfwCreateWindowSurface returned VK_NULL_HANDLE unexpectedly."
            );
            return;
        }

        AetheriumClient.LOGGER.info(
            "[Aetherium] Cross-platform VkSurfaceKHR created successfully. Handle=0x{}",
            Long.toHexString(surface)
        );

        int fbW;
        int fbH;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            java.nio.IntBuffer pWidth = stack.mallocInt(1);
            java.nio.IntBuffer pHeight = stack.mallocInt(1);
            org.lwjgl.glfw.GLFW.glfwGetFramebufferSize(windowHandle, pWidth, pHeight);
            fbW = pWidth.get(0);
            fbH = pHeight.get(0);
        }
        if (fbW <= 0 || fbH <= 0) {
            fbW = self.getWidth();
            fbH = self.getHeight();
        }

        try {
            ctx.initApplication(surface, fbW, fbH);
        } catch (Exception e) {
            AetheriumClient.LOGGER.error(
                "[Aetherium] initApplication() threw an exception. " +
                    "Vulkan rendering will be unavailable for this session.",
                e
            );
            ctx.cleanupApplication(ctx.getLogicalDevice());
            return;
        }
    }

    @Inject(method = "close()V", at = @At("HEAD"))
    private void onWindowClose(CallbackInfo ci) {
        VulkanContext ctx = VulkanContext.getInstance();
        if (ctx.getLogicalDevice() != null) {
            AetheriumClient.LOGGER.info(
                "[Aetherium] Window closing — tearing down Vulkan application context."
            );
            ctx.cleanupApplication(ctx.getLogicalDevice());
        }
        ctx.destroy();
    }

    @Inject(method = "onFramebufferResize", at = @At("TAIL"), require = 0)
    private void onFramebufferSizeChanged(long window, int width, int height, CallbackInfo ci) {
        VulkanContext ctx = VulkanContext.getInstance();
        if (ctx.getLogicalDevice() != null && ctx.getSurface() != VK_NULL_HANDLE) {
            AetheriumClient.LOGGER.info(
                "[Aetherium] Window resized — onFramebufferResize triggered (width={}, height={}).",
                width,
                height
            );
            ctx.handleWindowResize(width, height);
        }
    }
}
