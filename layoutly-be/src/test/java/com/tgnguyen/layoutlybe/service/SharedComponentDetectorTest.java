package com.tgnguyen.layoutlybe.service;

import com.tgnguyen.layoutlybe.model.ir.DesignNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Kiem tra viec nhan dien khoi lap lai thanh component dung chung (SharedComponentDetector + ReactGeneratorService). */
class SharedComponentDetectorTest {
    private final FigmaParserService parser = new FigmaParserService();
    private final SharedComponentDetector detector = new SharedComponentDetector();
    private final ReactGeneratorService generator = new ReactGeneratorService(false, true);

    // ------------------------------------------------------------------ tien ich dung cay JSON

    /** Trang 800x600 dat tai x = index * 1000; toa do con tinh theo trang (dx, dy). */
    private String page(int index, String... children) {
        return "{\"id\":\"page%d\",\"name\":\"Page %d\",\"type\":\"FRAME\",\"absoluteBoundingBox\":{\"x\":%d,\"y\":0,\"width\":800,\"height\":600},\"children\":[%s]}"
                .formatted(index, index, index * 1000, String.join(",", children));
    }

    private String frame(int pageIndex, String id, String name, int dx, int dy, int w, int h, String extra, String... children) {
        return box("FRAME", pageIndex, id, name, dx, dy, w, h, extra, children);
    }

    private String box(String type, int pageIndex, String id, String name, int dx, int dy, int w, int h, String extra, String... children) {
        return "{\"id\":\"%s\",\"name\":\"%s\",\"type\":\"%s\",\"absoluteBoundingBox\":{\"x\":%d,\"y\":%d,\"width\":%d,\"height\":%d}%s,\"children\":[%s]}"
                .formatted(id, name, type, pageIndex * 1000 + dx, dy, w, h, extra, String.join(",", children));
    }

    private String text(int pageIndex, String id, String name, String chars, int dx, int dy, int w, int h, String extra) {
        return "{\"id\":\"%s\",\"name\":\"%s\",\"type\":\"TEXT\",\"characters\":\"%s\",\"absoluteBoundingBox\":{\"x\":%d,\"y\":%d,\"width\":%d,\"height\":%d}%s}"
                .formatted(id, name, chars, pageIndex * 1000 + dx, dy, w, h, extra);
    }

    private String link(String destination) {
        return ",\"interactions\":[{\"trigger\":{\"type\":\"ON_CLICK\"},\"actions\":[{\"type\":\"NODE\",\"navigation\":\"NAVIGATE\",\"destinationId\":\"%s\"}]}]"
                .formatted(destination);
    }

    private DesignNode tree(String... pages) throws Exception {
        return parser.parseDesignTree("""
                {"document":{"id":"0:0","type":"DOCUMENT","children":[{"id":"1:0","name":"Screens","type":"CANVAS","children":[%s]}]}}
                """.formatted(String.join(",", pages)));
    }

    /** Header 800x80 gom 3 text; menu/logo thay doi theo tham so. */
    private String header(int p, String id, int dy, String fill, String logo, String menu, String menuLink) {
        return frame(p, id, "Header", 0, dy, 800, 80, fill,
                text(p, id + "-logo", "Logo", logo, 20, dy + 20, 100, 30, ""),
                text(p, id + "-menu", "Menu", menu, 300, dy + 20, 100, 30, menuLink == null ? "" : link(menuLink)),
                text(p, id + "-cart", "Cart", "Cart", 600, dy + 20, 100, 30, ""));
    }

    private List<SharedComponentDetector.Group> detect(DesignNode root) {
        List<DesignNode> pages = root.getChildren().get(0).getChildren();
        List<String> routes = new ArrayList<>();
        Map<String, String> routeByNodeId = new LinkedHashMap<>();
        for (int i = 0; i < pages.size(); i++) {
            routes.add(i == 0 ? "/" : "/page" + i);
            index(pages.get(i), routes.get(i), routeByNodeId);
        }
        return detector.detect(pages, routes, routeByNodeId);
    }

    private void index(DesignNode node, String route, Map<String, String> map) {
        map.put(node.getId(), route);
        node.getChildren().forEach(c -> index(c, route, map));
    }

    // ------------------------------------------------------------------ 2. signature cau truc vs noi dung

    @Test
    void ignoresRootPositionAndRootStyleButKeepsChildrenStructure() throws Exception {
        // Header trang 2 lech 20px theo chieu doc va khac mau nen: CSS cua root sinh theo id => van la 1 component.
        DesignNode root = tree(
                page(0, header(0, "ha", 0, "", "Logo", "Menu", null)),
                page(1, header(1, "hb", 20, ",\"fills\":[{\"type\":\"SOLID\",\"color\":{\"r\":1,\"g\":0,\"b\":0,\"a\":1}}]", "Logo", "Menu", null)));
        var groups = detect(root);
        assertThat(groups).hasSize(1);
        assertThat(groups.get(0).slots()).noneMatch(SharedComponentDetector.ContentSlot::varying);

        var project = generator.generateProject(root);
        assertThat(project.components()).hasSize(1);
        assertThat(project.pages().get(1).source())
                .contains("<Header rootClass=\"figma-node header node-hb\" rootId=\"node-hb\" />");
    }

    @Test
    void toleratesFigmaFloatNoiseInBounds() throws Exception {
        String noisy = frame(1, "hb", "Header", 0, 0, 800, 80, "",
                text(1, "hb-logo", "Logo", "Logo", 20, 20, 100, 30, ""),
                text(1, "hb-menu", "Menu", "Menu", 300, 20, 100, 30, ""),
                text(1, "hb-cart", "Cart", "Cart", 600, 20, 100, 30, ""))
                .replace("\"width\":800,\"height\":80", "\"width\":800.00000001,\"height\":79.99999999");
        assertThat(detect(tree(page(0, header(0, "ha", 0, "", "Logo", "Menu", null)), page(1, noisy)))).hasSize(1);
    }

    @Test
    void doesNotMergeWhenChildStyleDiffers() throws Exception {
        String other = frame(1, "hb", "Header", 0, 0, 800, 80, "",
                text(1, "hb-logo", "Logo", "Logo", 20, 20, 100, 30, ",\"opacity\":0.5"),
                text(1, "hb-menu", "Menu", "Menu", 300, 20, 100, 30, ""),
                text(1, "hb-cart", "Cart", "Cart", 600, 20, 100, 30, ""));
        assertThat(detect(tree(page(0, header(0, "ha", 0, "", "Logo", "Menu", null)), page(1, other)))).isEmpty();
    }

    @Test
    void doesNotMergeBlocksWhoseTextAllDiffers() throws Exception {
        // Cung khung nhung moi chu deu khac => 2 khoi khac nhau tinh co chung bo cuc, khong gop (nguong noi dung).
        String other = frame(1, "hb", "Header", 0, 0, 800, 80, "",
                text(1, "hb-logo", "Logo", "Alpha", 20, 20, 100, 30, ""),
                text(1, "hb-menu", "Menu", "Beta", 300, 20, 100, 30, ""),
                text(1, "hb-cart", "Cart", "Gamma", 600, 20, 100, 30, ""));
        assertThat(detect(tree(page(0, header(0, "ha", 0, "", "Logo", "Menu", null)), page(1, other)))).isEmpty();
    }

    // ------------------------------------------------------------------ 3. props

    @Test
    void mergesTextAndLinkDifferencesAsProps() throws Exception {
        DesignNode root = tree(
                page(0, header(0, "ha", 0, "", "Logo", "Menu", "page1"), frame(0, "t0", "Title", 0, 200, 10, 10, "")),
                page(1, header(1, "hb", 0, "", "Logo", "Menu 2", "page2"), frame(1, "t1", "Title", 0, 200, 10, 10, "")),
                page(2, header(2, "hc", 0, "", "Logo", "Menu", "page2"), frame(2, "t2", "Title", 0, 200, 10, 10, "")));
        var project = generator.generateProject(root);

        assertThat(project.components()).hasSize(1);
        String header = project.components().get(0).source();
        assertThat(header)
                .contains("menu = \"Menu\"", "menuLink = \"/page-1\"")
                .contains("to={menuLink}")
                .contains(">{menu}</Link>")
                .contains(">{\"Logo\"}</p>", ">{\"Cart\"}</p>");
        assertThat(project.pages().get(1).source())
                .contains("menu=\"Menu 2\"", "menuLink=\"/page-2\"");
        // Trang 3: text giong ban mau => khong truyen menu, chi truyen link khac.
        assertThat(project.pages().get(2).source())
                .contains("menuLink=\"/page-2\"")
                .doesNotContain("menu=\"Menu\"");
    }

    @Test
    void textWithAutoLayoutHugWidthCanDifferWithoutBreakingGrouping() throws Exception {
        // Trong auto-layout, bo cuc theo dong chay: chieu rong text (HUG) va vi tri x khong anh huong CSS.
        String flex = ",\"layoutMode\":\"HORIZONTAL\"";
        String hug = ",\"layoutSizingHorizontal\":\"HUG\",\"layoutSizingVertical\":\"HUG\"";
        DesignNode root = tree(
                page(0, frame(0, "ha", "Nav", 0, 0, 800, 80, flex,
                        text(0, "ha1", "Item", "Home", 0, 20, 40, 20, hug),
                        text(0, "ha2", "Item", "Shop", 60, 20, 40, 20, hug),
                        text(0, "ha3", "Item", "Cart", 120, 20, 40, 20, hug))),
                page(1, frame(1, "hb", "Nav", 0, 0, 800, 80, flex,
                        text(1, "hb1", "Item", "Home", 0, 20, 40, 20, hug),
                        text(1, "hb2", "Item", "Shopping", 60, 20, 88, 20, hug),
                        text(1, "hb3", "Item", "Cart", 170, 20, 40, 20, hug))));
        var groups = detect(root);
        assertThat(groups).hasSize(1);
        assertThat(groups.get(0).slots()).extracting(SharedComponentDetector.ContentSlot::varying)
                .containsExactly(false, true, false);
        assertThat(generator.generateProject(root).components().get(0).source()).contains("item2 = \"Shop\"");
    }

    // ------------------------------------------------------------------ 1. INSTANCE / componentId

    @Test
    void groupsInstancesOfTheSameFigmaComponentEvenWhenSmall() throws Exception {
        // Button chi co 1 node con (< MIN_DESCENDANTS) nhung la 2 INSTANCE cua cung component.
        String a = box("INSTANCE", 0, "b0", "Button", 100, 300, 120, 40, ",\"componentId\":\"c:1\"",
                text(0, "b0t", "Label", "Buy", 10, 10, 40, 20, ""));
        String b = box("INSTANCE", 1, "b1", "Button", 100, 300, 120, 40, ",\"componentId\":\"c:1\"",
                text(1, "b1t", "Label", "Pay", 10, 10, 40, 20, ""));
        var project = generator.generateProject(tree(page(0, a), page(1, b)));
        assertThat(project.components()).hasSize(1);
        assertThat(project.components().get(0).componentName()).isEqualTo("Button");
        assertThat(project.components().get(0).source()).contains("label = \"Buy\"");
        assertThat(project.pages().get(1).source()).contains("<Button ").contains("label=\"Pay\"");
    }

    @Test
    void doesNotGroupInstancesOfDifferentComponentsWithSameLook() throws Exception {
        String a = box("INSTANCE", 0, "b0", "Button", 100, 300, 120, 40, ",\"componentId\":\"c:1\"",
                text(0, "b0t", "Label", "Buy", 10, 10, 40, 20, ""));
        String b = box("INSTANCE", 1, "b1", "Button", 100, 300, 120, 40, ",\"componentId\":\"c:2\"",
                text(1, "b1t", "Label", "Buy", 10, 10, 40, 20, ""));
        assertThat(detect(tree(page(0, a), page(1, b)))).isEmpty();
    }

    @Test
    void doesNotGroupSmallPlainFrames() throws Exception {
        String a = frame(0, "s0", "Chip", 100, 300, 120, 40, "", text(0, "s0t", "Label", "Buy", 10, 10, 40, 20, ""));
        String b = frame(1, "s1", "Chip", 100, 300, 120, 40, "", text(1, "s1t", "Label", "Buy", 10, 10, 40, 20, ""));
        assertThat(detect(tree(page(0, a), page(1, b)))).isEmpty();
    }

    // ------------------------------------------------------------------ 4. moi do sau, subtree lon nhat, lap trong trang

    private String card(int p, String id, int dx, String title) {
        return frame(p, id, "Card", dx, 100, 240, 120, "",
                text(p, id + "-title", "Title", title, dx + 10, 110, 200, 30, ""),
                text(p, id + "-sub", "Subtitle", "From $10", dx + 10, 150, 200, 20, ""),
                text(p, id + "-cta", "Cta", "Buy", dx + 10, 180, 60, 20, ""));
    }

    @Test
    void turnsRepeatedCardsInsideOnePageIntoMappedComponent() throws Exception {
        DesignNode root = tree(page(0, frame(0, "grid", "Grid", 0, 90, 800, 140, "",
                card(0, "c1", 10, "Tea"), card(0, "c2", 270, "Coffee"), card(0, "c3", 530, "Juice"))));
        var groups = detect(root);
        assertThat(groups).hasSize(1);
        assertThat(groups.get(0).pageCount()).isEqualTo(1);
        assertThat(groups.get(0).repeatedInPage()).isTrue();

        var project = generator.generateProject(root);
        assertThat(project.components()).hasSize(1);
        var cardComponent = project.components().get(0);
        assertThat(cardComponent.componentName()).isEqualTo("Card");
        assertThat(cardComponent.source())
                .contains("title = \"Tea\"")
                .doesNotContain("From $10 = ")                       // Subtitle giong nhau: khong phai prop
                .doesNotContain("id=\"node-c1-title\"");             // id node con bi trung khi lap => bo
        String page = project.pages().get(0).source();
        assertThat(page).contains(".map((item) => (", "<Card key={item.rootId} {...item} />")
                .contains("rootId: \"node-c2\"", "title: \"Coffee\"", "title: \"Juice\"");
    }

    @Test
    void doesNotExtractJustTwoIdenticalBlocksInOnePage() throws Exception {
        DesignNode root = tree(page(0, frame(0, "grid", "Grid", 0, 90, 800, 140, "",
                card(0, "c1", 10, "Tea"), card(0, "c2", 270, "Coffee"))));
        assertThat(detect(root)).isEmpty();
        assertThat(generator.generateProject(root).components()).isEmpty();
    }

    @Test
    void picksLargestRepeatedSubtreeAndDoesNotNestComponents() throws Exception {
        // Footer (lap o 2 trang) chua 2 khoi con cung lap o 2 trang: chi tach Footer.
        java.util.function.IntFunction<String> footer = p -> frame(p, "f" + p, "Footer", 0, 500, 800, 100, "",
                frame(p, "f" + p + "-brand", "Brand", 20, 510, 200, 80, "",
                        text(p, "f" + p + "-b1", "B1", "Layoutly", 0, 0, 10, 10, ""),
                        text(p, "f" + p + "-b2", "B2", "Since 2026", 0, 20, 10, 10, ""),
                        text(p, "f" + p + "-b3", "B3", "Hanoi", 0, 40, 10, 10, "")),
                frame(p, "f" + p + "-links", "Links", 300, 510, 200, 80, "",
                        text(p, "f" + p + "-l1", "L1", "About", 0, 0, 10, 10, ""),
                        text(p, "f" + p + "-l2", "L2", "Help", 0, 20, 10, 10, ""),
                        text(p, "f" + p + "-l3", "L3", "Terms", 0, 40, 10, 10, "")));
        DesignNode root = tree(page(0, footer.apply(0)), page(1, footer.apply(1)));
        var groups = detect(root);
        assertThat(groups).hasSize(1);
        assertThat(groups.get(0).prototype().getName()).isEqualTo("Footer");
        var project = generator.generateProject(root);
        assertThat(project.components()).extracting(ReactGeneratorService.GeneratedComponent::componentName)
                .containsExactly("Footer");
    }

    @Test
    void findsRepeatedBlocksNestedDeepInsideThePage() throws Exception {
        // Sidebar lap o 2 trang nhung nam sau trong 1 wrapper khac nhau => van tim duoc.
        java.util.function.IntFunction<String> sidebar = p -> frame(p, "sb" + p, "Sidebar", 0, 0, 200, 400, "",
                text(p, "sb" + p + "-a", "A", "Dashboard", 0, 0, 10, 10, ""),
                text(p, "sb" + p + "-b", "B", "Orders", 0, 20, 10, 10, ""),
                text(p, "sb" + p + "-c", "C", "Users", 0, 40, 10, 10, ""));
        DesignNode root = tree(
                page(0, frame(0, "w0", "Wrapper", 0, 0, 800, 600, "", sidebar.apply(0))),
                page(1, frame(1, "w1", "Content", 0, 0, 800, 600, "", sidebar.apply(1),
                        text(1, "w1-t", "Title", "Different page", 300, 0, 100, 20, ""))));
        var groups = detect(root);
        assertThat(groups).hasSize(1);
        assertThat(groups.get(0).prototype().getName()).isEqualTo("Sidebar");
    }

    // ------------------------------------------------------------------ anh

    @Test
    void telsApartImagesWithSameLayerNameByImageRef() throws Exception {
        java.util.function.BiFunction<Integer, String, String> headerWithLogo = (p, ref) -> frame(p, "h" + p, "Header", 0, 0, 800, 80, "",
                box("RECTANGLE", p, "h" + p + "-img", "Logo", 20, 10, 60, 60,
                        ",\"fills\":[{\"type\":\"IMAGE\",\"imageRef\":\"" + ref + "\"}]"),
                text(p, "h" + p + "-menu", "Menu", "Menu", 300, 20, 100, 30, ""),
                text(p, "h" + p + "-cart", "Cart", "Cart", 600, 20, 100, 30, ""));
        assertThat(detect(tree(page(0, headerWithLogo.apply(0, "aaa")), page(1, headerWithLogo.apply(1, "bbb"))))).isEmpty();
        assertThat(detect(tree(page(0, headerWithLogo.apply(0, "aaa")), page(1, headerWithLogo.apply(1, "aaa"))))).hasSize(1);
    }

    // ------------------------------------------------------------------ 5. signature on dinh

    @Test
    void groupingDoesNotDependOnNodeIdsOrToStringOrdering() throws Exception {
        // Cung noi dung, id khac hoan toan, chay 2 lan => cung ket qua (khong phu thuoc id/hashCode/toString).
        DesignNode first = tree(page(0, header(0, "x1", 0, "", "Logo", "Menu", null)), page(1, header(1, "y1", 0, "", "Logo", "Menu", null)));
        DesignNode second = tree(page(0, header(0, "q9", 0, "", "Logo", "Menu", null)), page(1, header(1, "z7", 0, "", "Logo", "Menu", null)));
        assertThat(detect(first)).hasSize(1);
        assertThat(detect(second)).hasSize(1);
        assertThat(detect(first).get(0).slots()).hasSameSizeAs(detect(second).get(0).slots());
    }

    @Test
    void doesNotNestLinkInsideLinkWhenBlockContainsLinks() throws Exception {
        // Khoi co link nam trong 1 node cung la link tren trang => se thanh <a> long <a>: khong tach.
        java.util.function.BiFunction<Integer, String, String> wrapped = (p, id) -> frame(p, "wrap" + p, "Wrap", 0, 0, 800, 100,
                link("page1"),
                header(p, id, 0, "", "Logo", "Menu", "page1"));
        assertThat(detect(tree(page(0, wrapped.apply(0, "ha")), page(1, wrapped.apply(1, "hb"))))).extracting(g -> g.prototype().getName())
                .doesNotContain("Header");
    }
}
