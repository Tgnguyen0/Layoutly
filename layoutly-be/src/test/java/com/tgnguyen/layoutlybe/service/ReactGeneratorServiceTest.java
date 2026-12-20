package com.tgnguyen.layoutlybe.service;

import com.tgnguyen.layoutlybe.model.ir.DesignNode;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ReactGeneratorServiceTest {
    private final FigmaParserService parser = new FigmaParserService();
    private final ReactGeneratorService generator = new ReactGeneratorService();

    @Test void optInPagePolicySplitsCanvasAndPreservesRealPrototypeRoutes() throws Exception {
        var canvas=parser.parseDesignTree("""
          {"document":{"id":"canvas","name":"Screens","type":"CANVAS","children":[
           {"id":"home","name":"Home","type":"FRAME","absoluteBoundingBox":{"x":0,"y":0,"width":800,"height":600},"children":[
            {"id":"next","type":"RECTANGLE","interactions":[{"trigger":{"type":"ON_CLICK"},"actions":[{"type":"NODE","navigation":"NAVIGATE","destinationId":"cart"}]}]}]},
           {"id":"cart","name":"Cart","type":"FRAME","absoluteBoundingBox":{"x":1000,"y":0,"width":800,"height":600}}]}}
          """);
        assertThat(generator.generatePages(canvas)).hasSize(1);
        var pages=new ReactGeneratorService(true).generatePages(canvas);
        assertThat(pages).hasSize(2);
        assertThat(pages).extracting(ReactGeneratorService.GeneratedPage::route).containsExactly("/","/cart");
        assertThat(pages.get(0).source()).contains("to=\"/cart\"").doesNotContain("node-cart");
        assertThat(new HtmlGeneratorService().generateAuto(canvas)).hasSize(pages.size());
    }

    @Test void pagePolicyKeepsContinuousSectionsTogetherAndLegacyModeUnchanged() throws Exception {
        var canvas=parser.parseDesignTree("""
          {"document":{"id":"canvas","name":"Landing","type":"CANVAS","children":[
           {"id":"hero","type":"FRAME","absoluteBoundingBox":{"x":0,"y":0,"width":800,"height":200}},
           {"id":"footer","type":"FRAME","absoluteBoundingBox":{"x":0,"y":200,"width":800,"height":200}}]}}
          """);
        assertThat(new ReactGeneratorService(true).generatePages(canvas)).hasSize(1);
        assertThat(new ReactGeneratorService(true).generatePages(canvas).get(0).source()).contains("node-hero","node-footer");
    }

    @Test
    void createsNamedPageComponentAndEscapesText() throws Exception {
        DesignNode tree = sampleTree();
        var pages = generator.generatePages(tree);

        assertThat(pages).hasSize(1);
        assertThat(pages.get(0).componentName()).isEqualTo("Page01Home");
        assertThat(pages.get(0).fileName()).isEqualTo("page-01-home.jsx");
        assertThat(pages.get(0).source())
                .contains("export default function Page01Home()")
                .contains("className=\"figma-node")
                .contains("{\"Hello \\\"Layoutly\\\"\"}");
    }

    @Test
    void buildsRunnableViteProjectWithReusableAssets() throws Exception {
        DesignNode tree = sampleTree();
        ReactProjectExportService exporter = new ReactProjectExportService(generator, new CssGeneratorService());
        AssetExportService.AssetBundle assets = new AssetExportService.AssetBundle(
                Map.of("4:0", "assets/4-0.png"),
                Map.of("assets/4-0.png", new byte[]{1, 2, 3}));

        Map<String, byte[]> files = exporter.buildProject(tree, assets);
        assertThat(files.keySet()).contains(
                "package.json", "vite.config.js", "index.html", "src/main.jsx", "src/App.jsx",
                "src/pages/page-01-home.jsx", "src/styles/layoutly.css", "src/assets/4-0.png");
        assertThat(text(files, "src/App.jsx")).contains("import Page01Home").contains("<Page01Home />");
        assertThat(text(files, "src/styles/layoutly.css")).contains("url(\"../assets/4-0.png\")");
    }

    @Test
    void extractsHeaderRepeatedAcrossPagesIntoSharedComponent() throws Exception {
        DesignNode tree = twoPageTree("Home", "Shop", "Welcome home", "Our products");
        var project = new ReactGeneratorService(false, true).generateProject(tree);

        assertThat(project.pages()).hasSize(2);
        assertThat(project.components()).hasSize(1);
        var header = project.components().get(0);
        assertThat(header.componentName()).isEqualTo("Header");
        assertThat(header.fileName()).isEqualTo("header.jsx");
        assertThat(header.source())
                .contains("export default function Header({")
                .contains("rootClass = \"figma-node header node-hdr-a\"")
                .contains("rootId = \"node-hdr-a\"")
                .contains("Logo", "Menu")
                .contains("import { Link } from 'react-router-dom'")
                .contains("to=\"/shop\"")
                .doesNotContain("menu =");               // text giong nhau o moi trang => khong phai prop

        for (var page : project.pages()) {
            assertThat(page.source())
                    .contains("import Header from '../components/header.jsx'")
                    .doesNotContain("Logo");         // noi dung header da nam trong component
        }
        // Lan dung dau = ban mau; trang con lai truyen class/id cua root rieng cua no (CSS root sinh theo id).
        assertThat(project.pages().get(0).source()).contains("<Header />").doesNotContain("node-hdr");
        assertThat(project.pages().get(1).source())
                .contains("<Header rootClass=\"figma-node header node-hdr-b\" rootId=\"node-hdr-b\" />");
        // Noi dung rieng cua tung trang van o lai trang
        assertThat(project.pages().get(0).source()).contains("Welcome home");
        assertThat(project.pages().get(1).source()).contains("Our products");
    }

    @Test
    void turnsTextThatDiffersBetweenPagesIntoProp() throws Exception {
        DesignNode tree = twoPageTree("Home", "Shop", "Welcome home", "Our products", "Menu", "Menu 2");
        var project = new ReactGeneratorService(false, true).generateProject(tree);
        assertThat(project.components()).hasSize(1);
        assertThat(project.components().get(0).source())
                .contains("menu = \"Menu\"")           // mac dinh = gia tri cua ban mau
                .contains(">{menu}</Link>")
                .contains(">{\"Logo\"}</p>");          // text khong doi van nam nguyen trong component
        assertThat(project.pages().get(0).source()).contains("<Header />");
        assertThat(project.pages().get(1).source()).contains("menu=\"Menu 2\"");
    }

    @Test
    void doesNotShareBlocksWhoseStructureDiffers() throws Exception {
        // Header trang 2 cao hon 1px => khac cau truc (CSS khac), khong duoc gop.
        DesignNode tree = parser.parseDesignTree("""
                {"document":{"id":"0:0","type":"DOCUMENT","children":[{"id":"1:0","type":"CANVAS","children":[
                  {"id":"p1","name":"A","type":"FRAME","absoluteBoundingBox":{"x":0,"y":0,"width":800,"height":600},"children":[
                    {"id":"h1","name":"Header","type":"FRAME","absoluteBoundingBox":{"x":0,"y":0,"width":800,"height":80},"children":[
                      {"id":"h1a","type":"TEXT","characters":"a","absoluteBoundingBox":{"x":0,"y":0,"width":10,"height":10}},
                      {"id":"h1b","type":"TEXT","characters":"b","absoluteBoundingBox":{"x":20,"y":0,"width":10,"height":10}},
                      {"id":"h1c","type":"TEXT","characters":"c","absoluteBoundingBox":{"x":40,"y":0,"width":10,"height":10}}]}]},
                  {"id":"p2","name":"B","type":"FRAME","absoluteBoundingBox":{"x":1000,"y":0,"width":800,"height":600},"children":[
                    {"id":"h2","name":"Header","type":"FRAME","absoluteBoundingBox":{"x":1000,"y":0,"width":800,"height":81},"children":[
                      {"id":"h2a","type":"TEXT","characters":"a","absoluteBoundingBox":{"x":1000,"y":0,"width":10,"height":10}},
                      {"id":"h2b","type":"TEXT","characters":"b","absoluteBoundingBox":{"x":1020,"y":0,"width":10,"height":10}},
                      {"id":"h2c","type":"TEXT","characters":"c","absoluteBoundingBox":{"x":1040,"y":0,"width":10,"height":10}}]}]}
                ]}]}}
                """);
        var project = new ReactGeneratorService(false, true).generateProject(tree);
        assertThat(project.components()).isEmpty();
        assertThat(project.pages().get(0).source()).doesNotContain("<Header");
    }

    @Test
    void sharedComponentsAreOffForLegacyConstructors() throws Exception {
        DesignNode tree = twoPageTree("Home", "Shop", "Welcome home", "Our products");
        assertThat(new ReactGeneratorService().generateProject(tree).components()).isEmpty();
        assertThat(new ReactGeneratorService(false, false).generateProject(tree).components()).isEmpty();
    }

    @Test
    void exportsSharedComponentsIntoSrcComponents() throws Exception {
        DesignNode tree = twoPageTree("Home", "Shop", "Welcome home", "Our products");
        ReactProjectExportService exporter = new ReactProjectExportService(
                new ReactGeneratorService(false, true), new CssGeneratorService());
        Map<String, byte[]> files = exporter.buildProject(tree,
                new AssetExportService.AssetBundle(Map.of(), Map.of()));
        assertThat(files.keySet()).contains("src/components/header.jsx", "src/pages/home.jsx", "src/pages/shop.jsx");
        assertThat(text(files, "src/pages/shop.jsx")).contains("import Header from '../components/header.jsx'");
    }

    /** Hai trang 800x600, moi trang co "Header" 800x80 giong het nhau + 1 doan noi dung rieng. */
    private DesignNode twoPageTree(String pageA, String pageB, String bodyA, String bodyB) throws Exception {
        return twoPageTree(pageA, pageB, bodyA, bodyB, "Menu", "Menu");
    }

    private DesignNode twoPageTree(String pageA, String pageB, String bodyA, String bodyB,
                                   String menuA, String menuB) throws Exception {
        return parser.parseDesignTree("""
                {"document":{"id":"0:0","type":"DOCUMENT","children":[
                  {"id":"1:0","name":"Screens","type":"CANVAS","children":[
                    %s,
                    %s
                  ]}]}}
                """.formatted(
                pageJson("home", pageA, 0, "hdr-a", bodyA, menuA, "shop"),
                pageJson("shop", pageB, 1000, "hdr-b", bodyB, menuB, "shop")));
    }

    private String pageJson(String id, String name, int x, String headerId, String body, String menu, String linkTo) {
        return """
                {"id":"%1$s","name":"%2$s","type":"FRAME","absoluteBoundingBox":{"x":%3$d,"y":0,"width":800,"height":600},"children":[
                  {"id":"%4$s","name":"Header","type":"FRAME","absoluteBoundingBox":{"x":%3$d,"y":0,"width":800,"height":80},"children":[
                    {"id":"%4$s-logo","name":"Logo","type":"TEXT","characters":"Logo","absoluteBoundingBox":{"x":%5$d,"y":20,"width":100,"height":30}},
                    {"id":"%4$s-menu","name":"Menu","type":"TEXT","characters":"%6$s","absoluteBoundingBox":{"x":%7$d,"y":20,"width":100,"height":30},
                     "interactions":[{"trigger":{"type":"ON_CLICK"},"actions":[{"type":"NODE","navigation":"NAVIGATE","destinationId":"%8$s"}]}]},
                    {"id":"%4$s-cart","name":"Cart","type":"TEXT","characters":"Cart","absoluteBoundingBox":{"x":%9$d,"y":20,"width":100,"height":30}}
                  ]},
                  {"id":"%1$s-body","name":"Body","type":"TEXT","characters":"%10$s","absoluteBoundingBox":{"x":%11$d,"y":200,"width":400,"height":40}}
                ]}
                """.formatted(id, name, x, headerId, x + 20, menu, x + 300, linkTo, x + 600, body, x + 40);
    }

    private DesignNode sampleTree() throws Exception {
        return parser.parseDesignTree("""
                {"document":{"id":"0:0","type":"DOCUMENT","children":[
                  {"id":"1:0","name":"Page","type":"CANVAS","children":[
                    {"id":"2:0","name":"01 / Home","type":"FRAME","layoutMode":"VERTICAL",
                     "absoluteBoundingBox":{"x":0,"y":0,"width":375,"height":812},"children":[
                       {"id":"3:0","name":"Title","type":"TEXT","characters":"Hello \\\"Layoutly\\\"",
                        "absoluteBoundingBox":{"x":20,"y":20,"width":200,"height":30}},
                       {"id":"4:0","name":"Photo","type":"RECTANGLE","fills":[{"type":"IMAGE"}],
                        "absoluteBoundingBox":{"x":20,"y":70,"width":200,"height":120}}
                     ]}
                  ]}
                ]}}
                """);
    }

    private String text(Map<String, byte[]> files, String path) {
        return new String(files.get(path), StandardCharsets.UTF_8);
    }
}
