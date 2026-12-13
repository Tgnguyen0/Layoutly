package com.tgnguyen.layoutlybe.dto;

import java.util.List;

public record ScreenCatalogResponse(
        String snapshotId,
        String defaultScreenId,
        String detectedPlatform,
        boolean multiScreen,
        List<ScreenEntry> screens,
        List<SkippedFrame> skippedFrames
) {
    public record ScreenEntry(
            String id,
            String name,
            String pageName,
            String type,
            double width,
            double height,
            String platform,
            double confidence,
            List<String> signals,
            int nodeCount
    ) {
    }

    public record SkippedFrame(
            String id,
            String name,
            String pageName,
            double width,
            double height,
            String reason
    ) {
    }
}
