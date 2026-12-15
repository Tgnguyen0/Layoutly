package com.tgnguyen.layoutlybe.service;

import com.tgnguyen.layoutlybe.dto.ScreenCatalogResponse;
import com.tgnguyen.layoutlybe.dto.ScreenCatalogResponse.ScreenEntry;
import com.tgnguyen.layoutlybe.dto.ScreenCatalogResponse.SkippedFrame;
import com.tgnguyen.layoutlybe.model.ir.Bounds;
import com.tgnguyen.layoutlybe.model.ir.DesignNode;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Discovers independent top-level screens across all Figma canvases and classifies each
 * screen's target platform (DESKTOP_WEB, TABLET_WEB, MOBILE_WEB, MOBILE_APP) using
 * dimensions, aspect ratio, naming cues, and mobile UI chrome heuristics.
 */
@Service
public class DesignPlatformDetector {

    public enum Platform {
        DESKTOP_WEB,
        TABLET_WEB,
        MOBILE_WEB,
        MOBILE_APP
    }

    public ScreenCatalogResponse catalog(String snapshotId, DesignNode root) {
        List<ScreenEntry> screens = new ArrayList<>();
        List<SkippedFrame> skipped = new ArrayList<>();

        if (root == null) {
            return new ScreenCatalogResponse(snapshotId, null, Platform.DESKTOP_WEB.name(), false, screens, skipped);
        }

        if ("DOCUMENT".equals(root.getType())) {
            for (DesignNode canvas : childrenOf(root)) {
                if ("CANVAS".equals(canvas.getType())) {
                    collectFromCanvas(canvas, screens, skipped);
                }
            }
        } else if ("CANVAS".equals(root.getType())) {
            collectFromCanvas(root, screens, skipped);
        } else {
            // Single selected frame/node
            screens.add(classifyScreen(root, root.getName()));
        }

        // If every top-level frame was classified as skipped (e.g. small icon/card test),
        // promote the best candidate so preview/export still works.
        if (screens.isEmpty()) {
            DesignNode fallback = DesignRootSelector.preview(root, 1440);
            if (fallback != null && !"DOCUMENT".equals(fallback.getType())) {
                screens.add(classifyScreen(fallback, fallback.getName()));
            }
        }

        String defaultScreenId = screens.isEmpty() ? null : selectDefaultScreenId(screens);
        String overallPlatform = resolveOverallPlatform(screens);
        return new ScreenCatalogResponse(
                snapshotId,
                defaultScreenId,
                overallPlatform,
                screens.size() > 1,
                screens,
                skipped
        );
    }

    public Platform classifyNode(DesignNode node, String pageName) {
        return Platform.valueOf(classifyScreen(node, pageName).platform());
    }

    private void collectFromCanvas(DesignNode canvas, List<ScreenEntry> screens, List<SkippedFrame> skipped) {
        String pageName = canvas.getName() == null ? "Page" : canvas.getName();
        if (DesignRootSelector.continuousSections(canvas)) {
            screens.add(classifyScreen(canvas, pageName));
            return;
        }

        List<DesignNode> topFrames = childrenOf(canvas).stream()
                .filter(n -> "FRAME".equals(n.getType()) || "SECTION".equals(n.getType()))
                .toList();

        if (topFrames.isEmpty()) {
            if (!childrenOf(canvas).isEmpty()) {
                screens.add(classifyScreen(canvas, pageName));
            }
            return;
        }

        for (DesignNode frame : topFrames) {
            if ("SECTION".equals(frame.getType())) {
                List<DesignNode> innerFrames = childrenOf(frame).stream()
                        .filter(n -> "FRAME".equals(n.getType()))
                        .toList();
                if (!innerFrames.isEmpty()) {
                    for (DesignNode inner : innerFrames) {
                        inspectCandidateFrame(inner, pageName + " / " + safeName(frame), screens, skipped);
                    }
                    continue;
                }
            }
            inspectCandidateFrame(frame, pageName, screens, skipped);
        }
    }

    private void inspectCandidateFrame(DesignNode frame, String pageName, List<ScreenEntry> screens, List<SkippedFrame> skipped) {
        Bounds b = frame.getBounds();
        double width = b != null && b.width() != null ? b.width() : 0;
        double height = b != null && b.height() != null ? b.height() : 0;
        String name = safeName(frame);

        if (width <= 0 || height <= 0) {
            skipped.add(new SkippedFrame(frame.getId(), name, pageName, width, height,
                    "Frame khong co kich thuoc hop le (width/height = 0)."));
            return;
        }
        if (isNonScreenMeta(name)) {
            skipped.add(new SkippedFrame(frame.getId(), name, pageName, width, height,
                    "Frame duoc nhan dien la trang bia, style guide hoac bang component phu."));
            return;
        }
        if (width < 220 || height < 220) {
            skipped.add(new SkippedFrame(frame.getId(), name, pageName, width, height,
                    String.format(Locale.ROOT, "Kich thuoc qua nho (%.0fx%.0fpx) de xuat thanh man hinh doc lap.", width, height)));
            return;
        }
        screens.add(classifyScreen(frame, pageName));
    }

    private ScreenEntry classifyScreen(DesignNode node, String pageName) {
        Bounds b = node.getBounds();
        double width = b != null && b.width() != null ? b.width() : 1440;
        double height = b != null && b.height() != null ? b.height() : 900;
        String lowerName = (safeName(node) + " " + (pageName == null ? "" : pageName)).toLowerCase(Locale.ROOT);

        List<String> signals = new ArrayList<>();
        int mobileAppScore = 0;
        int mobileWebScore = 0;
        int tabletScore = 0;
        int desktopScore = 0;

        // 1. Dimension & aspect ratio signals (never the sole criterion for Mobile App)
        if (width >= 300 && width <= 480) {
            signals.add(String.format(Locale.ROOT, "mobile-width:%.0fpx", width));
            mobileAppScore += 2;
            mobileWebScore += 2;
            if (height >= width * 1.45 && height <= width * 3.5) {
                signals.add("phone-aspect-ratio");
                mobileAppScore += 2;
            } else if (height > width * 3.5) {
                signals.add("long-scrollable-mobile-page");
                mobileWebScore += 2;
            }
        } else if (width > 480 && width <= 1024) {
            signals.add(String.format(Locale.ROOT, "tablet-width:%.0fpx", width));
            tabletScore += 4;
        } else {
            signals.add(String.format(Locale.ROOT, "desktop-width:%.0fpx", width));
            desktopScore += 5;
        }

        // 2. Naming signals
        if (lowerName.matches(".*\\b(ios|android|iphone|pixel|mobile app|app screen|onboarding|splash|tabbar|bottom nav)\\b.*")) {
            signals.add("mobile-app-name-cue");
            mobileAppScore += 5;
        }
        if (lowerName.matches(".*\\b(mobile web|responsive mobile|m-web|landing mobile)\\b.*")) {
            signals.add("mobile-web-name-cue");
            mobileWebScore += 5;
        }
        if (lowerName.matches(".*\\b(ipad|tablet)\\b.*")) {
            signals.add("tablet-name-cue");
            tabletScore += 4;
        }
        if (lowerName.matches(".*\\b(desktop|website|landing|web|homepage|dashboard|article|shop|about|product detail)\\b.*")) {
            signals.add("web-name-cue");
            if (width <= 480) mobileWebScore += 3;
            else desktopScore += 3;
        }

        // 3. Structural mobile OS chrome heuristics inside subtree
        ChromeSignals chrome = inspectMobileChrome(node);
        if (chrome.hasStatusBar) {
            signals.add("ios-android-status-bar");
            mobileAppScore += 4;
        }
        if (chrome.hasBottomTabBar) {
            signals.add("mobile-bottom-tab-bar");
            mobileAppScore += 4;
        }
        if (chrome.hasHomeIndicator) {
            signals.add("mobile-home-indicator");
            mobileAppScore += 3;
        }
        if (chrome.hasWebNavbarOrFooter) {
            signals.add("web-navbar-or-footer");
            if (width <= 480) mobileWebScore += 3;
            else desktopScore += 2;
        }

        Platform platform;
        int bestScore;
        int totalScore = Math.max(1, mobileAppScore + mobileWebScore + tabletScore + desktopScore);
        if (mobileAppScore >= mobileWebScore && mobileAppScore >= tabletScore && mobileAppScore >= desktopScore && width <= 520) {
            platform = Platform.MOBILE_APP;
            bestScore = mobileAppScore;
        } else if (mobileWebScore >= tabletScore && mobileWebScore >= desktopScore && width <= 520) {
            platform = Platform.MOBILE_WEB;
            bestScore = mobileWebScore;
        } else if (tabletScore >= desktopScore && width <= 1080) {
            platform = Platform.TABLET_WEB;
            bestScore = tabletScore;
        } else {
            platform = Platform.DESKTOP_WEB;
            bestScore = desktopScore;
        }

        double confidence = Math.min(0.98, Math.max(0.55, (double) bestScore / totalScore + 0.25));
        return new ScreenEntry(
                node.getId(),
                safeName(node),
                pageName == null ? "Page" : pageName,
                node.getType(),
                Math.round(width),
                Math.round(height),
                platform.name(),
                Math.round(confidence * 100.0) / 100.0,
                signals,
                countNodes(node)
        );
    }

    private ChromeSignals inspectMobileChrome(DesignNode root) {
        ChromeSignals result = new ChromeSignals();
        walkChrome(root, 0, result);
        return result;
    }

    private void walkChrome(DesignNode node, int depth, ChromeSignals result) {
        if (node == null || depth > 5) return;
        String name = node.getName() == null ? "" : node.getName().toLowerCase(Locale.ROOT);
        if (name.matches(".*(status.?bar|dynamic.?island|notch|battery|signal).*")) {
            result.hasStatusBar = true;
        }
        if (name.matches(".*(tab.?bar|bottom.?nav|bottom.?bar|navigation.?bar).*")) {
            result.hasBottomTabBar = true;
        }
        if (name.matches(".*(home.?indicator|safe.?area|gesture.?bar).*")) {
            result.hasHomeIndicator = true;
        }
        if (name.matches(".*(footer|hero|navbar|mega.?menu|breadcrumb).*")) {
            result.hasWebNavbarOrFooter = true;
        }
        for (DesignNode child : childrenOf(node)) {
            walkChrome(child, depth + 1, result);
        }
    }

    private static final class ChromeSignals {
        boolean hasStatusBar;
        boolean hasBottomTabBar;
        boolean hasHomeIndicator;
        boolean hasWebNavbarOrFooter;
    }

    private String selectDefaultScreenId(List<ScreenEntry> screens) {
        return screens.stream()
                .filter(s -> s.name().toLowerCase(Locale.ROOT).matches(".*(home|landing|index|main|dashboard).*"))
                .findFirst()
                .orElse(screens.get(0))
                .id();
    }

    private String resolveOverallPlatform(List<ScreenEntry> screens) {
        if (screens.isEmpty()) return Platform.DESKTOP_WEB.name();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (ScreenEntry screen : screens) {
            counts.merge(screen.platform(), 1, Integer::sum);
        }
        return counts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(Platform.DESKTOP_WEB.name());
    }

    private boolean isNonScreenMeta(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.matches(".*\\b(cover|thumbnail|style.?guide|design.?system|component.?library|components|tokens|typography|color.?palette|mockup|dribbble|favicon)\\b.*");
    }

    private String safeName(DesignNode node) {
        return node.getName() == null || node.getName().isBlank() ? node.getType() : node.getName().trim();
    }

    private int countNodes(DesignNode node) {
        if (node == null) return 0;
        int total = 1;
        for (DesignNode child : childrenOf(node)) total += countNodes(child);
        return total;
    }

    private List<DesignNode> childrenOf(DesignNode node) {
        return node == null || node.getChildren() == null ? List.of() : node.getChildren();
    }
}
