package com.aetherium.vulkan;

public class VulkanException extends RuntimeException {

    private final int resultCode;
    private final String resultName;
    private final String context;

    public VulkanException(int resultCode, String resultName, String context) {
        super(String.format("[Aetherium Vulkan Error] %s failed with %s (%d)", context, resultName, resultCode));
        this.resultCode = resultCode;
        this.resultName = resultName;
        this.context = context;
    }

    public VulkanException(int resultCode, String resultName, String context, Throwable cause) {
        super(String.format("[Aetherium Vulkan Error] %s failed with %s (%d)", context, resultName, resultCode), cause);
        this.resultCode = resultCode;
        this.resultName = resultName;
        this.context = context;
    }

    public int getResultCode() {
        return resultCode;
    }

    public String getResultName() {
        return resultName;
    }

    public String getContext() {
        return context;
    }
}
