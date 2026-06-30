package com.aetherium.vulkan;

/**
 * Hardware Capability Tier — Aetherium's feature-gating taxonomy.
 *
 * <p>The tier is determined once during physical device selection ({@code PhysicalDeviceSelector})
 * and is read by every phase of the rendering pipeline to decide which code paths to enable.
 * The invariant is: <em>NEVER assume Vulkan 1.3 — always branch on the detected tier.</em>
 *
 * <p>Tier table:
 * <pre>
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
 * </pre>
 */
public enum HardwareCapabilityTier {

    /** Vulkan 1.4 or higher. Reserved for future hardware; treated as Tier 2 for Phase 1-8 feature activation. */
    TIER_1("Tier 1 (Vulkan 1.4+)"),

    /** Vulkan 1.3. Full dynamic rendering, synchronization2, and maintenance4 are available as core. */
    TIER_2("Tier 2 (Vulkan 1.3)"),

    /** Vulkan 1.2. Buffer Device Address, descriptor indexing, and timeline semaphores are available. */
    TIER_3("Tier 3 (Vulkan 1.2)"),

    /**
     * Vulkan 1.1 with {@code VK_EXT_conditional_rendering}.
     * MDI-based occlusion batching is possible through conditional rendering dispatch.
     */
    TIER_4A("Tier 4a (Vulkan 1.1 + Conditional Rendering)"),

    /**
     * Vulkan 1.1 baseline without {@code VK_EXT_conditional_rendering}.
     * Full fallback path; geometry is submitted unconditionally.
     */
    TIER_4B("Tier 4b (Vulkan 1.1 — Baseline)"),

    /**
     * Hardware reports a Vulkan API version below 1.1.
     * Aetherium is incompatible and will abort initialization for this device.
     */
    UNSUPPORTED("Unsupported (Vulkan < 1.1 — hardware below minimum requirement)");

    // -------------------------------------------------------------------------

    private final String displayName;

    HardwareCapabilityTier(String displayName) {
        this.displayName = displayName;
    }

    /** Human-readable tier description suitable for console and log output. */
    public String getDisplayName() {
        return displayName;
    }

    /**
     * Returns {@code true} if this tier meets or exceeds the minimum supported level (Tier 4b).
     * Unsupported devices must not proceed to logical device creation.
     */
    public boolean isSupported() {
        return this != UNSUPPORTED;
    }

    /**
     * Returns {@code true} if this tier has access to Vulkan 1.2 features
     * (Buffer Device Address, descriptor indexing, timeline semaphores).
     */
    public boolean hasVulkan12Features() {
        return this == TIER_1 || this == TIER_2 || this == TIER_3;
    }

    /**
     * Returns {@code true} if this tier has access to Vulkan 1.3 core features
     * (dynamic rendering, synchronization2, maintenance4).
     */
    public boolean hasVulkan13Features() {
        return this == TIER_1 || this == TIER_2;
    }
}
