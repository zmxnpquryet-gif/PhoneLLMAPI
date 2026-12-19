package com.pocketllm.api.shizuku;

interface IShizukuTurboService {
    void destroy() = 16777114;
    String applyServerBoost(String packageName, boolean enableFixedPerf) = 1;
    String releaseServerBoost(String packageName) = 2;
    String reclaimBackgroundRam() = 3;
    String optimizeProcessScheduling(int pid, String bigCoreMaskHex, int niceValue) = 4;
    String readDeepTelemetry() = 5;
}
