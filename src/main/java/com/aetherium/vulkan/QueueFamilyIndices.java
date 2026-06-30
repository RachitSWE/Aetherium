package com.aetherium.vulkan;

public final class QueueFamilyIndices {

    public final int graphicsFamily;
    public final int computeFamily;
    public final int transferFamily;
    public final boolean dedicatedCompute;
    public final boolean dedicatedTransfer;
    public final int presentFamily;

    public QueueFamilyIndices(
        int graphicsFamily,
        int computeFamily,
        int transferFamily,
        boolean dedicatedCompute,
        boolean dedicatedTransfer
    ) {
        this(
            graphicsFamily,
            computeFamily,
            transferFamily,
            dedicatedCompute,
            dedicatedTransfer,
            -1
        );
    }

    public QueueFamilyIndices(
        int graphicsFamily,
        int computeFamily,
        int transferFamily,
        boolean dedicatedCompute,
        boolean dedicatedTransfer,
        int presentFamily
    ) {
        this.graphicsFamily = graphicsFamily;
        this.computeFamily = computeFamily;
        this.transferFamily = transferFamily;
        this.dedicatedCompute = dedicatedCompute;
        this.dedicatedTransfer = dedicatedTransfer;
        this.presentFamily = presentFamily;
    }

    public boolean isComplete() {
        return graphicsFamily >= 0;
    }

    @Override
    public String toString() {
        String presentStr =
            presentFamily >= 0
                ? String.valueOf(presentFamily)
                : "<unresolved — awaiting Task 1.6 surface>";
        return String.format(
            "graphics=%d | compute=%d%s | transfer=%d%s | present=%s",
            graphicsFamily,
            computeFamily,
            dedicatedCompute ? " (dedicated async)" : " (shared w/ graphics)",
            transferFamily,
            dedicatedTransfer ? " (dedicated DMA)" : " (shared)",
            presentStr
        );
    }
}
