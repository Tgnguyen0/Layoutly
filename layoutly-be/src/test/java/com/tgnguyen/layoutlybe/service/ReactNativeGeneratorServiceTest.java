package com.tgnguyen.layoutlybe.service;

import com.tgnguyen.layoutlybe.model.ir.*;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

class ReactNativeGeneratorServiceTest {

    private final ReactNativeGeneratorService generator = new ReactNativeGeneratorService();
    private final ReactNativeProjectExportService exportService = new ReactNativeProjectExportService(generator);

    @Test
    void generatesIdiomaticReactNativeWithFlexboxTypographyPressableAndExtractedComponents() {
        DesignNode card1 = productCard("10:1", "Card 1", "Sneaker A", "$120");
        DesignNode card2 = productCard("10:2", "Card 2", "Sneaker B", "$140");
        DesignNode card3 = productCard("10:3", "Card 3", "Sneaker C", "$160");

        DesignNode cta = DesignNode.builder()
                .id("10:4")
                .name("Checkout Button")
                .type("FRAME")
                .role(NodeRole.BUTTON)
                .bounds(new Bounds(16.0, 620.0, 358.0, 52.0))
                .layout(LayoutSpec.builder().type(LayoutType.AUTO_FLEX).direction(Direction.ROW)
                        .mainAxisAlignment(Alignment.CENTER).crossAxisAlignment(Alignment.CENTER).build())
                .style(StyleSpec.builder().backgroundColor("#2563EB").cornerRadius(12.0).build())
                .children(List.of(
                        DesignNode.builder().id("10:5").name("CTA Text").type("TEXT").text("Buy Now")
                                .style(StyleSpec.builder().backgroundColor("#FFFFFF").fontSize(16.0).fontWeight(600.0).build())
                                .build()
                ))
                .build();

        DesignNode homeScreen = DesignNode.builder()
                .id("1:1")
                .name("Shop Home")
                .type("FRAME")
                .bounds(new Bounds(0.0, 0.0, 390.0, 844.0))
                .layout(LayoutSpec.builder().type(LayoutType.AUTO_FLEX).direction(Direction.COLUMN)
                        .gap(16.0).padding(new EdgeInsets(24.0, 16.0, 24.0, 16.0)).build())
                .style(StyleSpec.builder().backgroundColor("#F8FAFC").build())
                .children(List.of(card1, card2, card3, cta))
                .build();

        ReactNativeGeneratorService.GeneratedProject project = generator.generateProject(homeScreen, Map.of());
        assertThat(project.screens()).hasSize(1);
        assertThat(project.components()).isNotEmpty();

        String source = project.screens().get(0).source();
        assertThat(source)
                .contains("from 'react-native'")
                .contains("SafeAreaView")
                .contains("ScrollView")
                .contains("Pressable")
                .contains("StyleSheet.create")
                .contains("paddingVertical: 24")
                .contains("paddingHorizontal: 16")
                .doesNotContain("<div")
                .doesNotContain("className=");
    }

    @Test
    void exportsCompleteExpoZipArchiveWithScreensAndTheme() throws Exception {
        DesignNode s1 = DesignNode.builder().id("1:1").name("Home").type("FRAME")
                .bounds(new Bounds(0.0, 0.0, 390.0, 844.0))
                .children(List.of(DesignNode.builder().id("1:2").name("Title").type("TEXT").text("Welcome").build()))
                .build();
        DesignNode s2 = DesignNode.builder().id("2:1").name("Profile").type("FRAME")
                .bounds(new Bounds(450.0, 0.0, 390.0, 844.0))
                .children(List.of(DesignNode.builder().id("2:2").name("Heading").type("TEXT").text("Profile").build()))
                .build();
        DesignNode canvas = DesignNode.builder().id("0:1").name("Mobile").type("CANVAS").children(List.of(s1, s2)).build();
        DesignNode doc = DesignNode.builder().id("0:0").name("App").type("DOCUMENT").children(List.of(canvas)).build();

        byte[] zip = exportService.export(doc, null);
        List<String> entries = new ArrayList<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entries.add(entry.getName());
            }
        }

        assertThat(entries).contains(
                "package.json",
                "app.json",
                "tsconfig.json",
                "App.tsx",
                "src/styles/theme.ts",
                "src/screens/HomeScreen.tsx",
                "src/screens/ProfileScreen.tsx"
        );
    }

    private DesignNode productCard(String id, String name, String title, String price) {
        return DesignNode.builder()
                .id(id)
                .name(name)
                .type("FRAME")
                .bounds(new Bounds(16.0, 100.0, 358.0, 120.0))
                .layout(LayoutSpec.builder().type(LayoutType.AUTO_FLEX).direction(Direction.COLUMN).gap(8.0).build())
                .style(StyleSpec.builder().backgroundColor("#FFFFFF").cornerRadius(16.0).build())
                .children(List.of(
                        DesignNode.builder().id(id + ":t").name("Title").type("TEXT").text(title).build(),
                        DesignNode.builder().id(id + ":p").name("Price").type("TEXT").text(price).build()
                ))
                .build();
    }
}
