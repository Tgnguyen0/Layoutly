package com.tgnguyen.layoutlybe.service;

import com.tgnguyen.layoutlybe.model.ir.Bounds;
import com.tgnguyen.layoutlybe.model.ir.DesignNode;
import com.tgnguyen.layoutlybe.model.ir.NodeRole;
import com.tgnguyen.layoutlybe.model.ir.TransitionSpec;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class ReactGeneratorService {

    @org.springframework.beans.factory.annotation.Value("${layoutly.renderer.page-consistency:false}")
    private boolean pageConsistency;
    // Tach Header/Footer... lap lai o nhieu trang thanh src/components/*.jsx (mac dinh bat khi chay Spring).
    @org.springframework.beans.factory.annotation.Value("${layoutly.renderer.shared-components:true}")
    private boolean sharedComponents;
    public ReactGeneratorService() { }
    public ReactGeneratorService(boolean pageConsistency) { this.pageConsistency = pageConsistency; }
    public ReactGeneratorService(boolean pageConsistency, boolean sharedComponents) {
        this.pageConsistency = pageConsistency;
        this.sharedComponents = sharedComponents;
    }

    private final SharedComponentDetector sharedComponentDetector = new SharedComponentDetector();

    // Ten component khong duoc trung voi ten da dung trong App.jsx (export default function App).
    private static final Set<String> RESERVED_COMPONENT_NAMES = Set.of("App");
    // Them cac identifier ma file sinh ra da import san (Link, TransitionLink) cho component dung chung.
    private static final Set<String> RESERVED_SHARED_NAMES = Set.of("App", "Link", "TransitionLink");
    private static final java.util.regex.Pattern GENERIC_LAYER_NAME = java.util.regex.Pattern.compile(
            "(?i)^(frame|group|instance|component|section|container|rectangle|auto layout)?\\s*\\d*$");

    public String generate(DesignNode root) {
        List<GeneratedPage> pages = generatePages(root);
        return pages.isEmpty() ? emptyComponent() : pages.get(0).source();
    }

    public List<GeneratedPage> generatePages(DesignNode root) {
        return generateProject(root).pages();
    }

    public GeneratedProject generateProject(DesignNode root) {
        List<DesignNode> pageRoots = findPageRoots(root);
        Map<String, Integer> usedNames = new LinkedHashMap<>();
        List<String> componentNames = new ArrayList<>();
        List<String> routes = new ArrayList<>();
        Map<String, String> routeByNodeId = new LinkedHashMap<>();

        // Luot 1: chot ten component + route cho tung trang, va ghi nho node nao thuoc trang nao
        // (de resolve linkTargetId cua Figma prototype sang route).
        for (int i = 0; i < pageRoots.size(); i++) {
            DesignNode pageRoot = pageRoots.get(i);
            String baseName = toComponentName(pageRoot.getName());
            if (RESERVED_COMPONENT_NAMES.contains(baseName)) baseName = baseName + "Page";
            int count = usedNames.merge(baseName, 1, Integer::sum);
            String componentName = count == 1 ? baseName : baseName + count;
            String route = i == 0 ? "/" : "/" + toFileName(componentName);
            componentNames.add(componentName);
            routes.add(route);
            indexNodes(pageRoot, route, routeByNodeId);
        }

        // Luot 1.5: tim cac khoi lap lai nguyen xi o >= 2 trang (Header, Footer...) => component dung chung.
        // Map theo identity (khong theo equals) vi DesignNode la @Value, equals so sanh ca cay.
        Map<DesignNode, Usage> usageByNode = new IdentityHashMap<>();
        List<GeneratedComponent> components = new ArrayList<>();
        if (sharedComponents) {
            Set<String> takenNames = new HashSet<>(componentNames);
            takenNames.addAll(RESERVED_SHARED_NAMES);
            for (SharedComponentDetector.Group group
                    : sharedComponentDetector.detect(pageRoots, routes, routeByNodeId)) {
                ComponentSpec spec = buildSpec(sharedComponentName(group, takenNames), group);
                for (SharedComponentDetector.Occurrence occurrence : group.occurrences()) {
                    usageByNode.put(occurrence.node(), new Usage(spec, occurrence));
                }
                components.add(generateComponent(spec, routeByNodeId));
            }
        }

        // Luot 2: sinh JSX, node co link sang trang khac se thanh <Link to="...">.
        List<GeneratedPage> pages = new ArrayList<>();
        for (int i = 0; i < pageRoots.size(); i++) {
            String componentName = componentNames.get(i);
            RenderContext ctx = new RenderContext(routeByNodeId, routes.get(i), usageByNode);
            String source = generatePage(pageRoots.get(i), componentName, ctx);
            pages.add(new GeneratedPage(componentName, toFileName(componentName) + ".jsx", source, routes.get(i)));
        }
        return new GeneratedProject(pages, components);
    }

    /** Ten component dung chung: theo ten layer Figma; layer vo danh ("Frame 12") thi dat theo vi tri. */
    private String sharedComponentName(SharedComponentDetector.Group group, Set<String> takenNames) {
        String layerName = group.prototype().getName();
        String base = layerName == null || GENERIC_LAYER_NAME.matcher(layerName.trim()).matches()
                ? null : toComponentName(layerName);
        if (base == null || "LayoutlyPage".equals(base)) {
            // Chi lap trong 1 trang (card, list item): dat theo vai tro lap, khong theo vi tri tren trang.
            if (group.pageCount() == 1) {
                base = "RepeatedItem";
            } else {
                base = switch (group.slot()) {
                    case TOP -> "SiteHeader";
                    case BOTTOM -> "SiteFooter";
                    case MIDDLE -> "SharedSection";
                };
            }
        }
        String name = base;
        for (int n = 2; !takenNames.add(name); n++) name = base + n;
        return name;
    }

    // ---------------------------------------------------------------- component dung chung (props)

    /** Mot vi tri noi dung cua component: prop = null neu gia tri giong nhau o moi lan dung (giu nguyen trong JSX). */
    private record SlotBinding(SharedComponentDetector.ContentKind kind, String prop, String literal) {
    }

    /** Mot node ban mau co the vua la text vua la link. */
    private static final class NodeBinding {
        private SlotBinding text;
        private SlotBinding link;
    }

    private record PropDef(String name, int slotIndex) {
    }

    private static final class ComponentSpec {
        private final String name;
        private final SharedComponentDetector.Group group;
        private final Map<DesignNode, NodeBinding> bindings = new IdentityHashMap<>();
        private final List<PropDef> props = new ArrayList<>();   // chi cac vi tri co gia tri khac nhau giua cac lan dung
        /** Khoi lap trong cung 1 trang thi id node con se bi trung => bo id (chi giu id root, moi lan dung mot id). */
        private final boolean keepDescendantIds;

        private ComponentSpec(String name, SharedComponentDetector.Group group) {
            this.name = name;
            this.group = group;
            this.keepDescendantIds = !group.repeatedInPage();
        }

        private DesignNode root() {
            return group.prototype();
        }
    }

    private record Usage(ComponentSpec spec, SharedComponentDetector.Occurrence occurrence) {
    }

    private static final Set<String> RESERVED_PROP_NAMES = Set.of(
            "rootClass", "rootId", "key", "ref", "children", "props",
            "break", "case", "catch", "class", "const", "continue", "default", "delete", "do", "else", "export",
            "extends", "finally", "for", "function", "if", "import", "in", "instanceof", "let", "new", "return",
            "static", "super", "switch", "this", "throw", "try", "typeof", "var", "void", "while", "with", "yield");

    /** Tu 3 khoi giong nhau lien tiep (cung cha, cung component) tro len thi sinh .map() thay vi lap lai tung the. */
    private static final int MIN_MAP_RUN = 3;

    private ComponentSpec buildSpec(String name, SharedComponentDetector.Group group) {
        ComponentSpec spec = new ComponentSpec(name, group);
        Set<String> takenProps = new HashSet<>(RESERVED_PROP_NAMES);
        List<SharedComponentDetector.ContentSlot> slots = group.slots();
        List<String> defaults = group.occurrences().get(0).values();
        // Layer trung ten ("Item" x3) thi danh so theo thu tu trong khoi (item1, item2, item3), du chi mot cai doi.
        Map<String, Integer> sameNameTotal = new LinkedHashMap<>();
        for (int i = 0; i < slots.size(); i++) sameNameTotal.merge(propBase(slots.get(i), i), 1, Integer::sum);
        Map<String, Integer> sameNameSeen = new LinkedHashMap<>();
        for (int i = 0; i < slots.size(); i++) {
            SharedComponentDetector.ContentSlot slot = slots.get(i);
            String prop = null;
            if (slot.varying()) {
                String base = propBase(slot, i);
                int ordinal = sameNameSeen.getOrDefault(base, 0) + 1;
                prop = uniquePropName(sameNameTotal.get(base) > 1 ? base + ordinal : base, takenProps);
                spec.props.add(new PropDef(prop, i));
            }
            sameNameSeen.merge(propBase(slot, i), 1, Integer::sum);
            NodeBinding binding = spec.bindings.computeIfAbsent(slot.node(), k -> new NodeBinding());
            SlotBinding slotBinding = new SlotBinding(slot.kind(), prop, defaults.get(i));
            if (slot.kind() == SharedComponentDetector.ContentKind.TEXT) binding.text = slotBinding;
            else binding.link = slotBinding;
        }
        return spec;
    }

    /** Ten goc cua prop theo ten layer Figma (toi da 3 tu); layer vo danh/qua dai thi "text2", "link3"... theo vi tri. */
    private String propBase(SharedComponentDetector.ContentSlot slot, int index) {
        boolean text = slot.kind() == SharedComponentDetector.ContentKind.TEXT;
        String base = camelCase(slot.layerName());
        if (base == null || GENERIC_LAYER_NAME.matcher(slot.layerName().trim()).matches()) {
            return (text ? "text" : "link") + (index + 1);
        }
        return text ? base : base + "Link";
    }

    private String uniquePropName(String base, Set<String> taken) {
        String name = base;
        for (int n = 2; !taken.add(name); n++) name = base + n;
        return name;
    }

    private String camelCase(String value) {
        if (value == null || value.isBlank()) return null;
        String[] parts = ascii(value).split("[^a-zA-Z0-9]+");
        StringBuilder name = new StringBuilder();
        int words = 0;
        for (String part : parts) {
            if (part.isBlank()) continue;
            if (words++ == 3) break;
            String lower = part.toLowerCase();
            if (name.isEmpty()) name.append(lower);
            else name.append(Character.toUpperCase(lower.charAt(0))).append(lower.substring(1));
        }
        if (name.isEmpty() || name.length() > 24) return null;
        if (!Character.isLetter(name.charAt(0))) return null;
        return name.toString();
    }

    private String propValueLiteral(SharedComponentDetector.ContentKind kind, String value) {
        return jsxString(kind == SharedComponentDetector.ContentKind.SCROLL ? "#" + anchorId(value) : value);
    }

    /** {@code <Header />} cho lan dung dau tien (= ban mau), con lai chi truyen class/id root + prop khac mac dinh. */
    private String usageElement(Usage usage) {
        ComponentSpec spec = usage.spec();
        SharedComponentDetector.Occurrence occurrence = usage.occurrence();
        StringBuilder tag = new StringBuilder("<").append(spec.name);
        if (occurrence.node() != spec.root()) {
            tag.append(" rootClass=").append(jsxString(classFor(occurrence.node())));
            tag.append(" rootId=").append(jsxString(anchorId(occurrence.node().getId())));
        }
        List<String> defaults = spec.group.occurrences().get(0).values();
        for (PropDef prop : spec.props) {
            String value = occurrence.values().get(prop.slotIndex());
            if (value.equals(defaults.get(prop.slotIndex()))) continue;
            tag.append(' ').append(prop.name()).append('=')
                    .append(propValueLiteral(spec.group.slots().get(prop.slotIndex()).kind(), value));
        }
        return tag.append(" />").toString();
    }

    /** Phan tu du lieu cua 1 lan dung trong mang .map(): dua day du rootClass, rootId va moi prop. */
    private String usageDataObject(Usage usage) {
        ComponentSpec spec = usage.spec();
        SharedComponentDetector.Occurrence occurrence = usage.occurrence();
        StringBuilder data = new StringBuilder("{ rootClass: ").append(jsxString(classFor(occurrence.node())))
                .append(", rootId: ").append(jsxString(anchorId(occurrence.node().getId())));
        for (PropDef prop : spec.props) {
            data.append(", ").append(prop.name()).append(": ").append(propValueLiteral(
                    spec.group.slots().get(prop.slotIndex()).kind(), occurrence.values().get(prop.slotIndex())));
        }
        return data.append(" }").toString();
    }

    private void renderUsageList(ComponentSpec spec, List<DesignNode> nodes, RenderContext ctx, int depth, StringBuilder jsx) {
        String indent = "  ".repeat(depth);
        jsx.append(indent).append("{[\n");
        for (DesignNode node : nodes) jsx.append(indent).append("  ").append(usageDataObject(ctx.sharedByNode.get(node))).append(",\n");
        jsx.append(indent).append("].map((item) => (\n");
        jsx.append(indent).append("  <").append(spec.name).append(" key={item.rootId} {...item} />\n");
        jsx.append(indent).append("))}\n");
    }

    /**
     * Sinh file src/components/<ten>.jsx tu ban mau cua nhom. currentRoute = null: component dung chung
     * o nhieu trang nen moi link toi mot trang deu thanh <Link> (ke ca "ve chinh trang hien tai").
     * Class/id cua root, text va dich link thay doi giua cac lan dung la props, mac dinh = gia tri cua ban mau.
     */
    private GeneratedComponent generateComponent(ComponentSpec spec, Map<String, String> routeByNodeId) {
        String name = spec.name;
        DesignNode prototype = spec.root();
        RenderContext ctx = new RenderContext(routeByNodeId, null, Map.of());
        ctx.component = spec;
        StringBuilder jsx = new StringBuilder();
        jsx.append("export default function ").append(name).append("({\n");
        jsx.append("  rootClass = ").append(jsxString(classFor(prototype))).append(",\n");
        jsx.append("  rootId = ").append(jsxString(anchorId(prototype.getId()))).append(",\n");
        List<String> defaults = spec.group.occurrences().get(0).values();
        for (PropDef prop : spec.props) {
            jsx.append("  ").append(prop.name()).append(" = ").append(propValueLiteral(
                    spec.group.slots().get(prop.slotIndex()).kind(), defaults.get(prop.slotIndex()))).append(",\n");
        }
        jsx.append("}) {\n");
        jsx.append("  return (\n");
        renderNode(prototype, 2, jsx, ctx);
        jsx.append("  )\n");
        jsx.append("}\n");
        StringBuilder imports = new StringBuilder();
        if (ctx.usesLink) imports.append("import { Link } from 'react-router-dom'\n");
        if (ctx.usesTransitionLink) imports.append("import TransitionLink from '../lib/TransitionLink.jsx'\n");
        if (imports.length() > 0) imports.append("\n");
        return new GeneratedComponent(name, toFileName(name) + ".jsx", imports + jsx.toString());
    }

    private String generatePage(DesignNode node, String componentName, RenderContext ctx) {
        RenderBounds bounds = findRenderableBounds(node);
        double width = bounds != null ? bounds.width() : fallback(node.getBounds(), true, 1440);
        double height = bounds != null ? bounds.height() : fallback(node.getBounds(), false, 900);
        double offsetX = bounds != null ? bounds.minX : 0;
        double offsetY = bounds != null ? bounds.minY : 0;

        StringBuilder jsx = new StringBuilder();
        jsx.append("export default function ").append(componentName).append("() {\n");
        jsx.append("  return (\n");
        jsx.append("    <main className=\"figma-page\" style={{\n");
        jsx.append("      '--figma-width': ").append(round(width)).append(",\n");
        jsx.append("      '--figma-height': ").append(round(height)).append(",\n");
        jsx.append("      '--figma-offset-x': ").append(round(offsetX)).append(",\n");
        jsx.append("      '--figma-offset-y': ").append(round(offsetY)).append(",\n");
        jsx.append("    }}>\n");
        jsx.append("      <section className=\"figma-canvas\">\n");
        renderNode(node, 4, jsx, ctx);
        jsx.append("      </section>\n");
        jsx.append("    </main>\n");
        jsx.append("  )\n");
        jsx.append("}\n");
        StringBuilder imports = new StringBuilder();
        if (ctx.usesLink) imports.append("import { Link } from 'react-router-dom'\n");
        if (ctx.usesTransitionLink) imports.append("import TransitionLink from '../lib/TransitionLink.jsx'\n");
        for (String shared : ctx.usedComponents) {
            imports.append("import ").append(shared).append(" from '../components/")
                    .append(toFileName(shared)).append(".jsx'\n");
        }
        if (imports.length() > 0) imports.append("\n");
        return imports + jsx.toString();
    }

    private void renderNode(DesignNode node, int depth, StringBuilder jsx, RenderContext ctx) {
        if (node == null) return;
        if ("DOCUMENT".equals(node.getType()) || "CANVAS".equals(node.getType())) {
            for (DesignNode child : childrenOf(node)) renderNode(child, depth, jsx, ctx);
            return;
        }

        String indent = "  ".repeat(depth);
        Usage usage = ctx.sharedByNode.get(node);
        if (usage != null) {
            ctx.usedComponents.add(usage.spec().name);
            jsx.append(indent).append(usageElement(usage)).append("\n");
            return;
        }
        if (node.getRole() == NodeRole.INPUT || node.getRole() == NodeRole.CHECKBOX) {
            renderInput(node, depth, jsx, ctx);
            return;
        }
        // Node co Figma prototype NAVIGATE sang trang khac => <Link>. Khong long <Link> trong <Link>
        // (<a> long <a> la HTML khong hop le).
        LinkTarget link = ctx.linkDepth == 0 ? resolveLinkFor(node, ctx) : null;
        String tag = link != null ? link.tag() : ("TEXT".equals(node.getType()) ? "p" : "div");
        if (link != null) {
            if ("Link".equals(link.tag())) ctx.usesLink = true;
            if ("TransitionLink".equals(link.tag())) ctx.usesTransitionLink = true;
        }

        jsx.append(indent).append("<").append(tag)
                .append(link != null ? " " + link.attr() + "=" + (link.expr() != null ? "{" + link.expr() + "}" : jsxString(link.value())) : "")
                .append(classAttr(node, ctx))
                .append(idAttr(node, ctx))
                .append(" data-figma-type=").append(jsxString(node.getType()))
                .append(" data-figma-name={").append(jsxString(node.getName())).append("}");

        if (link != null && link.css() != null) {
            TransitionSpec spec = node.getTransition();
            if (spec.type() != null) jsx.append(" data-transition=").append(jsxString(spec.type()));
            jsx.append(" data-duration=").append(jsxString(String.valueOf(link.css().durationMs())))
                    .append(" data-easing=").append(jsxString(link.css().easing()));
        }

        if ("TEXT".equals(node.getType()) && node.getText() != null) {
            NodeBinding binding = ctx.component == null ? null : ctx.component.bindings.get(node);
            String textExpr = binding != null && binding.text != null ? binding.text.prop() : null;
            jsx.append(">{").append(textExpr != null ? textExpr : jsxString(node.getText()))
                    .append("}</").append(tag).append(">\n");
            return;
        }

        List<DesignNode> children = childrenOf(node);
        if (children.isEmpty()) {
            jsx.append(" />\n");
            return;
        }

        jsx.append(">\n");
        if (link != null) ctx.linkDepth++;
        String prevLabel = null; // TEXT dung truoc <input> cung cap = label cua no
        for (int i = 0; i < children.size(); i++) {
            DesignNode child = children.get(i);
            Usage childUsage = ctx.sharedByNode.get(child);
            if (childUsage != null) {
                int end = i;
                while (end + 1 < children.size() && isSameComponent(ctx.sharedByNode.get(children.get(end + 1)), childUsage)) end++;
                if (end - i + 1 >= MIN_MAP_RUN) {
                    ctx.usedComponents.add(childUsage.spec().name);
                    renderUsageList(childUsage.spec(), children.subList(i, end + 1), ctx, depth + 1, jsx);
                    i = end;
                    continue;
                }
            }
            ctx.label = prevLabel;
            renderNode(child, depth + 1, jsx, ctx);
            if ("TEXT".equals(child.getType()) && child.getText() != null) prevLabel = child.getText();
        }
        if (link != null) ctx.linkDepth--;
        jsx.append(indent).append("</").append(tag).append(">\n");
    }

    private boolean isSameComponent(Usage a, Usage b) {
        return a != null && b != null && a.spec() == b.spec();
    }

    private String classAttr(DesignNode node, RenderContext ctx) {
        if (ctx.component != null && node == ctx.component.root()) return " className={rootClass}";
        return " className=\"" + classFor(node) + "\"";
    }

    private String idAttr(DesignNode node, RenderContext ctx) {
        if (ctx.component != null) {
            if (node == ctx.component.root()) return " id={rootId}";
            if (!ctx.component.keepDescendantIds) return "";
        }
        return " id=" + jsxString(anchorId(node.getId()));
    }

    private void renderInput(DesignNode node, int depth, StringBuilder jsx, RenderContext ctx) {
        String label = ctx.label;
        boolean checkbox = node.getRole() == NodeRole.CHECKBOX;
        String placeholder = checkbox ? null : firstText(node);
        String type = checkbox ? "checkbox" : InputSupport.inferType(node.getName(), placeholder, label);
        jsx.append("  ".repeat(depth)).append("<input type=").append(jsxString(type))
                .append(classAttr(node, ctx))
                .append(idAttr(node, ctx))
                .append(" data-figma-type=").append(jsxString(node.getType()))
                .append(" data-figma-name={").append(jsxString(node.getName())).append("}");
        String fieldName = InputSupport.fieldName(label != null ? label : placeholder, node.getName());
        if (fieldName != null) jsx.append(" name=").append(jsxString(fieldName));
        if (placeholder != null) jsx.append(" placeholder=").append(jsxString(placeholder));
        String aria = label != null ? label : placeholder;
        if (aria != null) jsx.append(" aria-label=").append(jsxString(aria));
        jsx.append(" />\n");
    }

    private String firstText(DesignNode node) {
        if ("TEXT".equals(node.getType()) && node.getText() != null) return node.getText();
        for (DesignNode child : childrenOf(node)) {
            String t = firstText(child);
            if (t != null) return t;
        }
        return null;
    }

    /** Route cua trang ma node nay dieu huong toi; null neu khong co link hoac link ve chinh trang hien tai. */
    private record LinkTarget(String tag, String attr, String value, TransitionCssMapper.CssTransition css, String expr) {}

    /** Trong component: dua vao binding cua ban mau (dich link co the la prop); ngoai trang: resolveLink nhu cu. */
    private LinkTarget resolveLinkFor(DesignNode node, RenderContext ctx) {
        if (ctx.component == null) return resolveLink(node, ctx);
        NodeBinding binding = ctx.component.bindings.get(node);
        if (binding == null || binding.link == null) return null;
        SlotBinding link = binding.link;
        if (link.kind() == SharedComponentDetector.ContentKind.SCROLL) {
            return new LinkTarget("a", "href", "#" + anchorId(link.literal()), null, link.prop());
        }
        TransitionCssMapper.CssTransition css = TransitionCssMapper.toCss(node.getTransition());
        return new LinkTarget(css != null ? "TransitionLink" : "Link", "to", link.literal(), css, link.prop());
    }

    private LinkTarget resolveLink(DesignNode node, RenderContext ctx) {
        String target = node.getLinkTargetId();
        if (target == null) return null;
        String route = ctx.routeByNodeId.get(target);
        if (route == null) return null;

        boolean samePage = route.equals(ctx.currentRoute);
        // SCROLL_TO cung trang: <a href="#node-x">, trinh duyet tu cuon (html { scroll-behavior: smooth })
        if ("SCROLL_TO".equals(node.getLinkNavigation()) && samePage) {
            return new LinkTarget("a", "href", "#" + anchorId(target), null, null);
        }
        if (samePage) return null;

        TransitionCssMapper.CssTransition css = TransitionCssMapper.toCss(node.getTransition());
        return new LinkTarget(css != null ? "TransitionLink" : "Link", "to", route, css, null);
    }

    private String anchorId(String nodeId) {
        return "node-" + toCssClassName(nodeId);   // phai giong HtmlGeneratorService.anchorId
    }

    private void indexNodes(DesignNode node, String route, Map<String, String> routeByNodeId) {
        if (node == null) return;
        if (node.getId() != null) routeByNodeId.put(node.getId(), route);
        for (DesignNode child : childrenOf(node)) indexNodes(child, route, routeByNodeId);
    }

    private List<DesignNode> findPageRoots(DesignNode root) {
        if (pageConsistency) return DesignRootSelector.exportPages(root);
        if (root == null) return List.of();
        List<DesignNode> pages = new ArrayList<>();
        for (DesignNode child : childrenOf(root)) {
            if (!"CANVAS".equals(child.getType())) continue;
            List<DesignNode> topFrames = childrenOf(child).stream()
                    .filter(node -> "FRAME".equals(node.getType()))
                    .toList();
            if (topFrames.isEmpty()) pages.add(child);
            else pages.addAll(topFrames);
        }
        if (pages.isEmpty()) pages.add(root);
        return pages;
    }

    private RenderBounds findRenderableBounds(DesignNode root) {
        MutableBounds result = new MutableBounds();
        collectBounds(root, result);
        return result.hasValue
                ? new RenderBounds(result.minX, result.minY, result.maxX, result.maxY)
                : null;
    }

    private void collectBounds(DesignNode node, MutableBounds result) {
        if (node == null) return;
        Bounds bounds = node.getBounds();
        boolean renderable = !"DOCUMENT".equals(node.getType()) && !"CANVAS".equals(node.getType());
        if (renderable && bounds != null && bounds.x() != null && bounds.y() != null
                && bounds.width() != null && bounds.height() != null) {
            result.include(bounds.x(), bounds.y(), bounds.x() + bounds.width(), bounds.y() + bounds.height());
            if (node.getStyle() != null && Boolean.TRUE.equals(node.getStyle().getClipsContent())) return;
        }
        for (DesignNode child : childrenOf(node)) collectBounds(child, result);
    }

    private double fallback(Bounds bounds, boolean horizontal, double fallback) {
        if (bounds == null) return fallback;
        Double value = horizontal ? bounds.width() : bounds.height();
        return value != null ? value : fallback;
    }

    private List<DesignNode> childrenOf(DesignNode node) {
        return node.getChildren() != null ? node.getChildren() : List.of();
    }

    private String classFor(DesignNode node) {
        return "figma-node " + toFileName(node.getName()) + " node-" + toCssClassName(node.getId());
    }

    String toComponentName(String value) {
        if (value == null || value.isBlank()) return "LayoutlyPage";
        StringBuilder name = new StringBuilder();
        for (String part : ascii(value).split("[^a-zA-Z0-9]+")) {
            if (part.isBlank()) continue;
            name.append(Character.toUpperCase(part.charAt(0)));
            if (part.length() > 1) name.append(part.substring(1));
        }
        if (name.isEmpty()) return "LayoutlyPage";
        if (!Character.isJavaIdentifierStart(name.charAt(0))) name.insert(0, "Page");
        return name.toString();
    }

    private String toFileName(String value) {
        if (value == null || value.isBlank()) return "node";
        String slug = ascii(value).replaceAll("([a-z0-9])([A-Z])", "$1-$2")
                .replaceAll("([a-zA-Z])([0-9])", "$1-$2")
                .replaceAll("([0-9])([a-zA-Z])", "$1-$2")
                .toLowerCase()
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-|-$)", "");
        return slug.isBlank() ? "node" : slug;
    }

    /**
     * PHAI giong het CssGeneratorService.toClassName / HtmlGeneratorService.toClassName,
     * neu khong class "node-<id>" trong JSX se khong khop selector trong layoutly.css
     * (vd. id instance "I1:578;53923:27930").
     */
    private String toCssClassName(String value) {
        if (value == null || value.isBlank()) return "node";
        String slug = value.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return slug.isBlank() ? "node" : slug;
    }

    private String ascii(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('\u0111', 'd')
                .replace('\u0110', 'D');
    }

    private String jsxString(String value) {
        if (value == null) return "\"\"";
        return "\"" + value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\r", "\\r")
                .replace("\n", "\\n")
                .replace("\t", "\\t") + "\"";
    }

    private String emptyComponent() {
        return "export default function LayoutlyPage() {\n  return <main />\n}\n";
    }

    private double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    public record GeneratedPage(String componentName, String fileName, String source, String route) {
    }

    /** Component dung chung -> src/components/<fileName>. */
    public record GeneratedComponent(String componentName, String fileName, String source) {
    }

    public record GeneratedProject(List<GeneratedPage> pages, List<GeneratedComponent> components) {
    }

    private static class RenderContext {
        private final Map<String, String> routeByNodeId;
        private final String currentRoute;
        private final Map<DesignNode, Usage> sharedByNode;   // identity map: node -> lan dung cua component dung chung
        private ComponentSpec component;                      // != null khi dang sinh file component (render ban mau)
        private final Set<String> usedComponents = new LinkedHashSet<>();
        private boolean usesLink;
        private boolean usesTransitionLink;
        private String label;
        private int linkDepth;

        private RenderContext(Map<String, String> routeByNodeId, String currentRoute,
                              Map<DesignNode, Usage> sharedByNode) {
            this.routeByNodeId = routeByNodeId;
            this.currentRoute = currentRoute;
            this.sharedByNode = sharedByNode;
        }
    }

    private record RenderBounds(double minX, double minY, double maxX, double maxY) {
        double width() {
            return Math.max(1, maxX - minX);
        }

        double height() {
            return Math.max(1, maxY - minY);
        }
    }

    private static class MutableBounds {
        private boolean hasValue;
        private double minX;
        private double minY;
        private double maxX;
        private double maxY;

        private void include(double x1, double y1, double x2, double y2) {
            if (!hasValue) {
                minX = x1;
                minY = y1;
                maxX = x2;
                maxY = y2;
                hasValue = true;
                return;
            }
            minX = Math.min(minX, x1);
            minY = Math.min(minY, y1);
            maxX = Math.max(maxX, x2);
            maxY = Math.max(maxY, y2);
        }
    }
}
