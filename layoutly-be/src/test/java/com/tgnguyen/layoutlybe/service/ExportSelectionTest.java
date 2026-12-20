package com.tgnguyen.layoutlybe.service;

import com.tgnguyen.layoutlybe.model.ir.DesignNode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExportSelectionTest {
    private final FigmaParserService parser = new FigmaParserService();

    private DesignNode tree() throws Exception {
        return parser.parseDesignTree("""
                {"document":{"id":"0:0","type":"DOCUMENT","children":[
                  {"id":"1:0","name":"Screens","type":"CANVAS","children":[
                    {"id":"2:0","name":"Home","type":"FRAME","absoluteBoundingBox":{"x":0,"y":0,"width":800,"height":600}},
                    {"id":"3:0","name":"Cart","type":"FRAME","absoluteBoundingBox":{"x":1000,"y":0,"width":800,"height":600}},
                    {"id":"4:0","name":"Pay","type":"FRAME","absoluteBoundingBox":{"x":2000,"y":0,"width":800,"height":600}}]}]}}
                """);
    }

    @Test
    void noSelectionKeepsLegacyBehaviourAndExportsEverything() throws Exception {
        DesignNode root = tree();
        assertThat(ExportSelection.resolve(root, null).getId()).isEqualTo("1:0");
        assertThat(ExportSelection.resolve(root, List.of()).getChildren()).hasSize(3);
        assertThat(ExportSelection.resolve(root, List.of(" ", "")).getChildren()).hasSize(3);
    }

    @Test
    void selectedFramesBecomeSeparatePagesInTreeOrder() throws Exception {
        DesignNode picked = ExportSelection.resolve(tree(), List.of("4:0", "2:0"));
        assertThat(picked.getType()).isEqualTo("DOCUMENT");
        DesignNode canvas = picked.getChildren().get(0);
        assertThat(canvas.getChildren()).extracting(DesignNode::getId).containsExactly("2:0", "4:0");

        var pages = new ReactGeneratorService().generatePages(picked);
        assertThat(pages).hasSize(2);
        assertThat(pages).extracting(ReactGeneratorService.GeneratedPage::componentName).containsExactly("Home", "Pay");
        assertThat(new HtmlGeneratorService().generateAuto(picked)).hasSize(2);
    }

    @Test
    void acceptsUrlStyleDashIdsAndRejectsUnknownFrames() throws Exception {
        assertThat(ExportSelection.resolve(tree(), List.of("3-0")).getChildren().get(0).getChildren())
                .extracting(DesignNode::getId).containsExactly("3:0");
        assertThatThrownBy(() -> ExportSelection.resolve(tree(), List.of("9:9")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
