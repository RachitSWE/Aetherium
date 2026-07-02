package com.aetherium.mixin;

import static org.lwjgl.vulkan.KHRWin32Surface.*;
import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;

import com.aetherium.AetheriumClient;
import com.aetherium.vulkan.VulkanContext;
import com.mojang.blaze3d.platform.Window;
import java.nio.LongBuffer;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.glfw.GLFWNativeWin32;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.windows.WinBase;
import org.lwjgl.vulkan.VkWin32SurfaceCreateInfoKHR;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Window.class, priority = 900)
public class WindowMixin {

    @Inject(method = "<init>", at = @At("RETURN"))
    private void onWindowCreated(CallbackInfo ci) {
        // Cast 'this' (the Window instance, once the mixin is merged into Window.class)
        // to access the public handle() method.
        Window self = (Window) (Object) this;

        VulkanContext ctx = VulkanContext.getInstance();

        if (!System.getProperty("os.name").toLowerCase().startsWith("win")) {
            AetheriumClient.LOGGER.error(
                "[Aetherium] Non-Windows platform detected ('{}')." +
                    " Vulkan surface creation not yet implemented for this platform." +
                    " Vulkan disabled for this session.",
                System.getProperty("os.name")
            );
            return;
        }

        if (ctx.getLogicalDevice() == null) {
            AetheriumClient.LOGGER.warn(
                "[Aetherium] WindowMixin: Vulkan hardware context is not initialised — " +
                    "skipping surface creation. Vulkan rendering will be unavailable."
            );
            return;
        }

        long windowHandle = self.handle();
        if (windowHandle == 0L) {
            // Should never happen — the constructor would have thrown before RETURN.
            AetheriumClient.LOGGER.error(
                "[Aetherium] WindowMixin: GLFW window handle is null after constructor " +
                    "RETURN. Cannot create VkSurfaceKHR."
            );
            return;
        }

        long surface;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Step 1: Get the native HWND from the GLFW window handle.
            long hwnd = GLFWNativeWin32.glfwGetWin32Window(windowHandle);
            if (hwnd == 0L) {
                String msg =
                    "[Aetherium] GLFWNativeWin32.glfwGetWin32Window() returned null HWND. " +
                    "Cannot create VkSurfaceKHR.";
                if (FabricLoader.getInstance().isDevelopmentEnvironment()) {
                    throw new IllegalStateException(msg);
                }
                AetheriumClient.LOGGER.error(
                    msg + " Vulkan rendering disabled."
                );
                return;
            }

            long hinstance = WinBase.GetModuleHandle((String) null);
            VkWin32SurfaceCreateInfoKHR surfaceCI =
                VkWin32SurfaceCreateInfoKHR.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_WIN32_SURFACE_CREATE_INFO_KHR)
                    .hinstance(hinstance)
                    .hwnd(hwnd);

            LongBuffer pSurface = stack.mallocLong(1);
            int result = vkCreateWin32SurfaceKHR(
                ctx.getVkInstance(),
                surfaceCI,
                null,
                pSurface
            );
            if (result != VK_SUCCESS) {
                String msg =
                    "[Aetherium] vkCreateWin32SurfaceKHR failed — VkResult: " +
                    result +
                    " (0x" +
                    Integer.toHexString(result) +
                    ")";
                if (FabricLoader.getInstance().isDevelopmentEnvironment()) {
                    throw new IllegalStateException(msg);
                }
                AetheriumClient.LOGGER.error(
                    msg + ". Vulkan rendering disabled."
                );
                return;
            }
            surface = pSurface.get(0);
        }

        if (surface == VK_NULL_HANDLE) {
            AetheriumClient.LOGGER.error(
                "[Aetherium] vkCreateWin32SurfaceKHR returned VK_NULL_HANDLE unexpectedly."
            );
            return;
        }

        AetheriumClient.LOGGER.info(
            "[Aetherium] Win32 VkSurfaceKHR created successfully. Handle=0x{}",
            Long.toHexString(surface)
        );

        int fbW = self.getWidth();
        int fbH = self.getHeight();

        try {
            ctx.initApplication(surface, fbW, fbH);
        } catch (Exception e) {
            AetheriumClient.LOGGER.error(
                "[Aetherium] initApplication() threw an exception. " +
                    "Vulkan rendering will be unavailable for this session.",
                e
            );
            // Attempt to clean up the surface we just created so we don't leak it.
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
        }
    }
}
