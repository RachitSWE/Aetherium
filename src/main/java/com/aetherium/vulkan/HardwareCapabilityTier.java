package com.aetherium.vulkan;

/**
 * Tier table:
 * ┌─────────┬──────────────────┬──────────────────────────────────────────────────────┐
 * │  Tier   │  Min Vulkan API  │  Guaranteed Features                                 │
 * ├─────────┼──────────────────┼──────────────────────────────────────────────────────┤
 * │ Tier 1  │  Vulkan 1.4+     │  All Tier 2 features + future 1.4 promotions         │
 * │ Tier 2  │  Vulkan 1.3      │  Dynamic Rendering (core), Sync2, maintenance4       │
 * │ Tier 3  │  Vulkan 1.2      │  BDA, descriptor indexing, timeline semaphores       │
 * │ Tier 4a │  Vulkan 1.1      │  Baseline + VK_EXT_conditional_rendering             │
 * │ Tier 4b │  Vulkan 1.1      │  Baseline only (no conditional rendering)            │
 * │ UNSUP.  │  < Vulkan 1.1    │  Mod will be disabled — hardware below minimum       │
 * └─────────┴──────────────────┴──────────────────────────────────────────────────────┘
 */
public enum HardwareCapabilityTier {
    TIER_1("Tier 1 (Vulkan 1.4+)"),
    TIER_2("Tier 2 (Vulkan 1.3)"),

    TIER_3("Tier 3 (Vulkan 1.2)"),
    TIER_4A("Tier 4a (Vulkan 1.1 + Conditional Rendering)"),
    TIER_4B("Tier 4b (Vulkan 1.1 — Baseline)"),

    // Hardware reports a Vulkan API version below 1.1.
    // Aetherium is incompatible and will abort initialization for this device.
    UNSUPPORTED(
        "Unsupported (Vulkan < 1.1 — hardware below minimum requirement)"
    );

    private final String displayName;

    HardwareCapabilityTier(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean isSupported() {
        return this != UNSUPPORTED;
    }

    public boolean hasVulkan12Features() {
        return this == TIER_1 || this == TIER_2 || this == TIER_3;
    }

    public boolean hasVulkan13Features() {
        return this == TIER_1 || this == TIER_2;
    }
}
