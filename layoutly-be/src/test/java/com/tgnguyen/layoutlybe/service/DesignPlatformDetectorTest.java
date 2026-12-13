package com.tgnguyen.layoutlybe.service;

import com.tgnguyen.layoutlybe.dto.ScreenCatalogResponse;
import com.tgnguyen.layoutlybe.model.ir.Bounds;
import com.tgnguyen.layoutlybe.model.ir.DesignNode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DesignPlatformDetectorTest {

    private final DesignPlatformDetector detector = new DesignPlatformDetector();

    @Test
    void detectsMultipleIndependentScreensAndReportsSkippedMetaFrames() {
        DesignNode landing = frame("1:1", "Landing Page", 1440, 2400, List.of());
        DesignNode article = frame("1:2", "Article", 1440, 1800, List.of());
        DesignNode shop = frame("1:3", "Shop", 1440, 2000, List.of());
        DesignNode product = frame("1:4", "Product Detail", 1440, 1600, List.of());
        DesignNode about = frame("1:5", "About", 1440, 1200, List.of());
        DesignNode cover = frame("1:6", "Cover Thumbnail", 1600, 900, List.of());
        DesignNode tiny = frame("1:7", "Badge", 80, 32, List.of());

        DesignNode canvas = DesignNode.builder().id("0:1").name("Website").type("CANVAS")
                .children(List.of(landing, article, shop, product, about, cover, tiny)).build();
        DesignNode doc = DesignNode.builder().id("0:0").name("MultiScreenDoc").type("DOCUMENT")
                .children(List.of(canvas)).build();

        ScreenCatalogResponse catalog = detector.catalog("snap-1", doc);

        assertThat(catalog.multiScreen()).isTrue();
        assertThat(catalog.screens()).extracting(ScreenCatalogResponse.ScreenEntry::name)
                .containsExactly("Landing Page", "Article", "Shop", "Product Detail", "About");
        assertThat(catalog.defaultScreenId()).isEqualTo("1:1");
        assertThat(catalog.detectedPlatform()).isEqualTo("DESKTOP_WEB");
        assertThat(catalog.skippedFrames()).hasSize(2);
        assertThat(catalog.skippedFrames()).extracting(ScreenCatalogResponse.SkippedFrame::name)
                .containsExactly("Cover Thumbnail", "Badge");
    }

    @Test
    void distinguishesMobileAppFromMobileWebUsingStructureAndNaming() {
        DesignNode statusBar = frame("2:1", "iOS Status Bar", 390, 44, List.of());
        DesignNode tabBar = frame("2:2", "Bottom Tab Bar", 390, 80, List.of());
        DesignNode mobileAppScreen = frame("2:0", "Home Screen iOS", 390, 844, List.of(statusBar, tabBar));

        DesignNode navbar = frame("3:1", "Navbar", 390, 60, List.of());
        DesignNode footer = frame("3:2", "Footer", 390, 300, List.of());
        DesignNode mobileWebScreen = frame("3:0", "Landing Mobile Web", 390, 2400, List.of(navbar, footer));

        assertThat(detector.classifyNode(mobileAppScreen, "Mobile App"))
                .isEqualTo(DesignPlatformDetector.Platform.MOBILE_APP);
        assertThat(detector.classifyNode(mobileWebScreen, "Website"))
                .isEqualTo(DesignPlatformDetector.Platform.MOBILE_WEB);
    }

    private DesignNode frame(String id, String name, double w, double h, List<DesignNode> children) {
        return DesignNode.builder()
                .id(id)
                .name(name)
                .type("FRAME")
                .bounds(new Bounds(0.0, 0.0, w, h))
                .children(children)
                .build();
    }
}
