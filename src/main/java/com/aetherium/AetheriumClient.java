package com.aetherium;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AetheriumClient implements ClientModInitializer {

    public static final String MOD_ID = "aetherium";

    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitializeClient() {
        LOGGER.info("Aetherium client initializing...");
        com.aetherium.vulkan.VulkanContext.getInstance().initHardware();
    }
}
