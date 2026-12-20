package com.tgnguyen.layoutlybe.service;

import com.tgnguyen.layoutlybe.model.ir.Bounds;
import com.tgnguyen.layoutlybe.model.ir.DesignNode;
import com.tgnguyen.layoutlybe.model.ir.EdgeInsets;
import com.tgnguyen.layoutlybe.model.ir.LayoutSpec;
import com.tgnguyen.layoutlybe.model.ir.LayoutType;
import com.tgnguyen.layoutlybe.model.ir.NodeRole;
import com.tgnguyen.layoutlybe.model.ir.Positioning;
import com.tgnguyen.layoutlybe.model.ir.ShadowSpec;
import com.tgnguyen.layoutlybe.model.ir.SizingMode;
import com.tgnguyen.layoutlybe.model.ir.SizingSpec;
import com.tgnguyen.layoutlybe.model.ir.StyleSpec;
import com.tgnguyen.layoutlybe.model.ir.TransitionSpec;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tim cac khoi UI lap lai de ReactGeneratorService tach thanh component dung chung.
 *
 * <ul>
 *   <li><b>Pham vi</b>: moi do sau cua cay (khong chi con truc tiep cua page root); lap lai o &gt;= 2 trang
 *       (Header/Footer...) hoac &gt;= {@value #MIN_REPEATS_IN_PAGE} lan trong cung mot trang (card, list item).
 *       Chon <b>subtree lon nhat</b> lap lai: khoi con nam trong khoi da duoc chon thi khong tach nua.</li>
 *   <li><b>Signature cau truc</b> (quyet dinh co gop hay khong) = moi thu anh huong CSS cua phan con:
 *       type, role, layout, style, sizing, vi tri TUONG DOI so voi cha, anh, loai link. KHONG gom id,
 *       vi tri tuyet doi, text, dich cua link. Rieng root cua khoi: chi lay kich thuoc + layout con, vi CSS cua root
 *       duoc sinh theo id tung lan dung (generator truyen class/id cua tung lan dung vao component).</li>
 *   <li><b>Noi dung</b> (text, dich cua link) khong nam trong signature: no thanh props. Cac vi tri co noi dung
 *       khac nhau giua cac lan dung la {@link ContentSlot#varying()}.</li>
 *   <li>Neu root la INSTANCE cung {@code componentId} (Figma main component) thi duoc gop voi nguong nhe hon.</li>
 * </ul>
 * Class chi phan tich, khong sinh code.
 */
public class SharedComponentDetector {

    public enum Slot { TOP, MIDDLE, BOTTOM }

    public enum ContentKind {
        /** Noi dung chu cua node TEXT. */
        TEXT,
        /** Link sang trang khac (value = route). */
        NAVIGATE,
        /** Cuon toi node cung trang (value = id node dich). */
        SCROLL
    }

    /**
     * Mot vi tri noi dung trong khoi (theo thu tu duyet cay). {@code node} la node cua ban mau;
     * {@code layerName} dung de dat ten prop.
     */
    public record ContentSlot(ContentKind kind, DesignNode node, String layerName, boolean varying) {
    }

    /** Mot lan xuat hien cua khoi. {@code values} cung thu tu/do dai voi {@link Group#slots()}. */
    public record Occurrence(int page, DesignNode node, List<String> values) {
    }

    /**
     * Mot nhom khoi giong nhau. prototype = lan xuat hien dau tien, dung de sinh file component.
     *
     * @param componentId Figma main component id neu ca nhom la INSTANCE cua cung 1 component, nguoc lai null
     */
    public record Group(DesignNode prototype, List<Occurrence> occurrences, int pageCount, Slot slot,
                        String componentId, List<ContentSlot> slots) {

        public List<DesignNode> nodes() {
            return occurrences.stream().map(Occurrence::node).toList();
        }

        /** true neu co trang chua khoi nay tu 2 lan tro len (list/card lap). */
        public boolean repeatedInPage() {
            Map<Integer, Integer> perPage = new LinkedHashMap<>();
            for (Occurrence o : occurrences) perPage.merge(o.page(), 1, Integer::sum);
            return perPage.values().stream().anyMatch(n -> n >= 2);
        }
    }

    static final int MIN_PAGES = 2;
    /** Cung 1 trang: can it nhat bay nhieu khoi giong nhau moi coi la list lap (2 khoi giong nhau co the chi la tinh co). */
    static final int MIN_REPEATS_IN_PAGE = 3;
    static final int MIN_DESCENDANTS = 3;
    /** INSTANCE cua cung 1 Figma component: chi can co it nhat 1 node con. */
    static final int MIN_INSTANCE_DESCENDANTS = 1;
    /**
     * Khoi chi lap lai giua cac trang (khong phai list/instance): neu hon ngan nay so vi tri noi dung doi
     * giua cac lan dung thi do la 2 khoi khac nhau tinh co chung khung, khong gop.
     */
    static final double MAX_CONTENT_VARIATION = 0.5;

    private static final Set<String> CONTAINER_TYPES =
            Set.of("FRAME", "GROUP", "INSTANCE", "COMPONENT", "COMPONENT_SET", "SECTION");

    /** Mot node ung vien trong 1 trang, da tinh san signature + noi dung. */
    private static final class Candidate {
        final int seq;
        final int page;
        final DesignNode node;
        final Slot slot;
        final String key;
        final int descendants;
        final List<ContentKind> kinds;
        final List<DesignNode> slotNodes;
        final List<String> values;

        Candidate(int seq, int page, DesignNode node, Slot slot, String key, int descendants,
                  List<ContentKind> kinds, List<DesignNode> slotNodes, List<String> values) {
            this.seq = seq;
            this.page = page;
            this.node = node;
            this.slot = slot;
            this.key = key;
            this.descendants = descendants;
            this.kinds = kinds;
            this.slotNodes = slotNodes;
            this.values = values;
        }
    }

    /**
     * @param pageRoots     cac page root, cung thu tu voi routes
     * @param routes        route cua tung trang (vd "/", "/cart")
     * @param routeByNodeId node id -> route cua trang chua node do (de biet link tro toi trang nao)
     */
    public List<Group> detect(List<DesignNode> pageRoots, List<String> routes, Map<String, String> routeByNodeId) {
        if (pageRoots == null || pageRoots.isEmpty()) return List.of();

        List<Candidate> all = new ArrayList<>();
        for (int page = 0; page < pageRoots.size(); page++) {
            DesignNode pageRoot = pageRoots.get(page);
            if (pageRoot == null || "CANVAS".equals(pageRoot.getType()) || "DOCUMENT".equals(pageRoot.getType())) continue;
            Bounds pageBounds = pageRoot.getBounds();
            if (!hasSize(pageBounds)) continue;
            String ownRoute = routes.get(page);
            for (DesignNode child : childrenOf(pageRoot)) {
                collect(child, page, pageBounds, ownRoute, routeByNodeId,
                        isPageLink(pageRoot, ownRoute, routeByNodeId), all);
            }
        }

        Map<String, List<Candidate>> byKey = new LinkedHashMap<>();
        for (Candidate c : all) byKey.computeIfAbsent(c.key, k -> new ArrayList<>()).add(c);

        // Chon subtree lon nhat truoc; khoi con nam trong khoi da chon bi loai khoi cac nhom con lai.
        List<List<Candidate>> ordered = new ArrayList<>(byKey.values());
        ordered.sort(Comparator
                .comparingInt((List<Candidate> g) -> -g.get(0).descendants)
                .thenComparingInt(g -> -g.size())
                .thenComparingInt(g -> g.get(0).seq));

        Set<DesignNode> claimed = Collections.newSetFromMap(new IdentityHashMap<>());
        List<List<Candidate>> selected = new ArrayList<>();
        for (List<Candidate> group : ordered) {
            List<Candidate> free = group.stream().filter(c -> !claimed.contains(c.node)).toList();
            if (!qualifies(free)) continue;
            selected.add(free);
            for (Candidate c : free) claimSubtree(c.node, claimed);
        }
        selected.sort(Comparator.comparingInt(g -> g.get(0).seq));

        List<Group> groups = new ArrayList<>();
        for (List<Candidate> members : selected) groups.add(toGroup(members));
        return groups;
    }

    // ------------------------------------------------------------------ chon ung vien

    private void collect(DesignNode node, int page, Bounds pageBounds, String ownRoute,
                         Map<String, String> routeByNodeId, boolean ancestorLinked, List<Candidate> out) {
        if (node == null) return;
        boolean linkedHere = ancestorLinked || isPageLink(node, ownRoute, routeByNodeId);

        if (isCandidate(node)) {
            Description d = describe(node, ownRoute, routeByNodeId);
            // Component co link ben trong ma lai nam trong 1 <Link> cua trang => <a> long <a>. Bo qua.
            if (!(ancestorLinked && d.hasLink)) {
                out.add(new Candidate(out.size(), page, node, slotOf(node, pageBounds), sha256(d.signature.toString()),
                        countDescendants(node), d.kinds, d.slotNodes, d.values));
            }
        }
        for (DesignNode child : childrenOf(node)) {
            collect(child, page, pageBounds, ownRoute, routeByNodeId, linkedHere, out);
        }
    }

    private boolean isCandidate(DesignNode node) {
        if (!CONTAINER_TYPES.contains(node.getType())) return false;
        if (!hasSize(node.getBounds())) return false;
        if (node.getStyle() != null && Boolean.FALSE.equals(node.getStyle().getVisible())) return false;
        return countDescendants(node) >= minDescendants(node);
    }

    private int minDescendants(DesignNode node) {
        return isInstance(node) ? MIN_INSTANCE_DESCENDANTS : MIN_DESCENDANTS;
    }

    private boolean isInstance(DesignNode node) {
        return "INSTANCE".equals(node.getType()) && node.getComponentId() != null;
    }

    private int countDescendants(DesignNode node) {
        int count = 0;
        for (DesignNode child : childrenOf(node)) count += 1 + countDescendants(child);
        return count;
    }

    private void claimSubtree(DesignNode node, Set<DesignNode> claimed) {
        claimed.add(node);
        for (DesignNode child : childrenOf(node)) claimSubtree(child, claimed);
    }

    private boolean qualifies(List<Candidate> members) {
        if (members.size() < 2) return false;
        DesignNode proto = members.get(0).node;
        int pages = (int) members.stream().map(c -> c.page).distinct().count();
        Map<Integer, Integer> perPage = new LinkedHashMap<>();
        for (Candidate c : members) perPage.merge(c.page, 1, Integer::sum);
        int maxPerPage = perPage.values().stream().mapToInt(Integer::intValue).max().orElse(0);

        if (isInstance(proto)) return true;                           // cung Figma component: luon dang gop
        boolean list = maxPerPage >= MIN_REPEATS_IN_PAGE;
        if (!list && pages < MIN_PAGES) return false;
        if (list) return true;                                        // list/card: noi dung khac nhau la binh thuong
        return contentVariation(members) <= MAX_CONTENT_VARIATION;    // lap giua cac trang: noi dung phai gan nhu giu nguyen
    }

    /** Ti le vi tri noi dung (text/link) co gia tri khac nhau giua cac lan dung, 0..1. */
    private double contentVariation(List<Candidate> members) {
        int slots = members.get(0).values.size();
        if (slots == 0) return 0;
        int varying = 0;
        for (int i = 0; i < slots; i++) {
            if (isVarying(members, i)) varying++;
        }
        return (double) varying / slots;
    }

    private boolean isVarying(List<Candidate> members, int slot) {
        String first = members.get(0).values.get(slot);
        for (Candidate c : members) {
            if (!java.util.Objects.equals(first, c.values.get(slot))) return true;
        }
        return false;
    }

    private Group toGroup(List<Candidate> members) {
        Candidate first = members.get(0);
        List<ContentSlot> slots = new ArrayList<>();
        for (int i = 0; i < first.kinds.size(); i++) {
            DesignNode slotNode = first.slotNodes.get(i);
            slots.add(new ContentSlot(first.kinds.get(i), slotNode, slotNode.getName(), isVarying(members, i)));
        }
        List<Occurrence> occurrences = members.stream()
                .map(c -> new Occurrence(c.page, c.node, List.copyOf(c.values))).toList();
        int pageCount = (int) members.stream().map(c -> c.page).distinct().count();
        String componentId = isInstance(first.node) ? first.node.getComponentId() : null;
        return new Group(first.node, occurrences, pageCount, first.slot, componentId, slots);
    }

    private Slot slotOf(DesignNode node, Bounds page) {
        double centerY = (node.getBounds().y() - page.y()) + node.getBounds().height() / 2;
        double ratio = centerY / page.height();
        if (ratio < 0.2) return Slot.TOP;
        if (ratio > 0.8) return Slot.BOTTOM;
        return Slot.MIDDLE;
    }

    // ------------------------------------------------------------------ signature + noi dung

    /** Ket qua mo ta 1 khoi: chuoi signature cau truc + danh sach vi tri noi dung theo thu tu duyet. */
    private static final class Description {
        final StringBuilder signature = new StringBuilder();
        final List<ContentKind> kinds = new ArrayList<>();
        final List<DesignNode> slotNodes = new ArrayList<>();
        final List<String> values = new ArrayList<>();
        boolean hasLink;
    }

    private Description describe(DesignNode root, String ownRoute, Map<String, String> routeByNodeId) {
        Description d = new Description();
        describeNode(root, null, true, false, ownRoute, routeByNodeId, false, d);
        return d;
    }

    /**
     * @param insideLink  node nam trong 1 node da la link: node nay se khong thanh link nua
     *                    (khop voi ReactGeneratorService.renderNode: khong long link trong link)
     * @param pinText     TEXT dung truoc 1 input cung cap la label/placeholder cua input => la cau truc, khong phai prop
     */
    private void describeNode(DesignNode node, DesignNode parent, boolean isRoot, boolean insideLink,
                              String ownRoute, Map<String, String> routeByNodeId, boolean pinText, Description d) {
        StringBuilder sb = d.signature;
        boolean parentFlex = parent != null && layoutOf(parent).getType() == LayoutType.AUTO_FLEX
                && layoutOf(node).getPositioning() != Positioning.ABSOLUTE;

        sb.append('(').append(node.getType()).append('|').append(node.getRole());
        if (isInstance(node)) sb.append("|c=").append(node.getComponentId());

        Bounds b = node.getBounds();
        if (isRoot) {
            // CSS cua root sinh theo id tung lan dung; chi kich thuoc root anh huong CSS cua phan con (% theo cha).
            sb.append("|size=").append(num(b == null ? null : b.width())).append('x').append(num(b == null ? null : b.height()));
        } else {
            appendPlacement(node, parent, parentFlex, sb);
            appendStyle(node.getStyle(), sb);
        }
        appendLayout(node.getLayout(), isRoot, sb);
        appendAsset(node, sb);

        // Noi dung: text.
        boolean isText = "TEXT".equals(node.getType()) && node.getText() != null;
        sb.append("|txt=").append(isText ? 1 : 0);
        if (isText) {
            if (pinText) sb.append("|pinned=").append(node.getText());
            else addSlot(ContentKind.TEXT, node, node.getText(), d);
        }

        // Noi dung: link.
        ContentKind linkKind = insideLink ? null : linkKindOf(node, ownRoute, routeByNodeId);
        sb.append("|link=").append(linkKind == null ? "none" : linkKind.name());
        boolean linked = linkKind != null;
        if (linked) {
            d.hasLink = true;
            String target = node.getLinkTargetId();
            addSlot(linkKind, node, linkKind == ContentKind.SCROLL ? target : routeByNodeId.get(target), d);
            appendTransition(node.getTransition(), sb);
        }

        // Input/checkbox: placeholder lay tu TEXT con dau tien, label tu TEXT dung truoc nen phai nam trong signature.
        boolean input = node.getRole() == NodeRole.INPUT || node.getRole() == NodeRole.CHECKBOX;
        if (input) {
            sb.append("|ph=").append(firstText(node));
            // renderInput khong dung node con: bo qua con de khong tao prop khong ai doc.
            sb.append(')');
            return;
        }

        List<DesignNode> children = childrenOf(node);
        boolean hasInputChild = children.stream()
                .anyMatch(c -> c.getRole() == NodeRole.INPUT || c.getRole() == NodeRole.CHECKBOX);
        for (DesignNode child : children) {
            describeNode(child, node, false, insideLink || linked, ownRoute, routeByNodeId, hasInputChild, d);
        }
        sb.append(')');
    }

    private void addSlot(ContentKind kind, DesignNode node, String value, Description d) {
        d.kinds.add(kind);
        d.slotNodes.add(node);
        d.values.add(value);
    }

    /**
     * Cung quy tac voi ReactGeneratorService khi render trong component (khong co "trang hien tai"):
     * moi link toi mot trang deu la Link; chi SCROLL_TO ve chinh trang chua khoi moi la anchor.
     * null = khong phai link (khong co dich, hoac dich khong thuoc trang nao duoc xuat).
     */
    private ContentKind linkKindOf(DesignNode node, String ownRoute, Map<String, String> routeByNodeId) {
        String target = node.getLinkTargetId();
        if (target == null) return null;
        String route = routeByNodeId.get(target);
        if (route == null) return null;
        if ("SCROLL_TO".equals(node.getLinkNavigation()) && route.equals(ownRoute)) return ContentKind.SCROLL;
        return ContentKind.NAVIGATE;
    }

    /** Node co duoc render thanh the link (<Link>/<a>) khi dat trong trang cua no hay khong. */
    private boolean isPageLink(DesignNode node, String ownRoute, Map<String, String> routeByNodeId) {
        String target = node.getLinkTargetId();
        if (target == null) return false;
        String route = routeByNodeId.get(target);
        if (route == null) return false;
        if ("SCROLL_TO".equals(node.getLinkNavigation()) && route.equals(ownRoute)) return true;
        return !route.equals(ownRoute);
    }

    private String firstText(DesignNode node) {
        if ("TEXT".equals(node.getType()) && node.getText() != null) return node.getText();
        for (DesignNode child : childrenOf(node)) {
            String t = firstText(child);
            if (t != null) return t;
        }
        return null;
    }

    /**
     * Vi tri/kich thuoc theo cach CssGeneratorService dung:
     * con cua auto-layout (flex) xep theo dong chay => chi sizing; nguoc lai absolute => offset + kich thuoc theo cha.
     */
    private void appendPlacement(DesignNode node, DesignNode parent, boolean parentFlex, StringBuilder sb) {
        if (parentFlex) {
            sb.append("|flow");
            appendSizing(node.getSizing(), sb);
            return;
        }
        Bounds b = node.getBounds();
        Bounds p = parent == null ? null : parent.getBounds();
        sb.append("|abs=").append(num(b == null ? null : b.width())).append('x').append(num(b == null ? null : b.height()));
        if (b != null && p != null) {
            sb.append('@').append(num(sub(b.x(), p.x()))).append(',').append(num(sub(b.y(), p.y())));
        }
        appendSizing(node.getSizing(), sb);
    }

    private void appendSizing(SizingSpec s, StringBuilder sb) {
        if (s == null) {
            sb.append("|sz=?");
            return;
        }
        sb.append("|sz=").append(mode(s.getHorizontal())).append('/').append(mode(s.getVertical()));
        // Chieu co gia tri px co dinh moi quan trong; HUG/FILL/STRETCH khong dung gia tri do (vd text tu co gian).
        if (usesFixedValue(s.getHorizontal())) sb.append("|w=").append(num(s.getWidth()));
        if (usesFixedValue(s.getVertical())) sb.append("|h=").append(num(s.getHeight()));
        sb.append("|min=").append(num(s.getMinWidth())).append(',').append(num(s.getMinHeight()))
                .append("|max=").append(num(s.getMaxWidth())).append(',').append(num(s.getMaxHeight()));
    }

    private boolean usesFixedValue(SizingMode mode) {
        return mode != SizingMode.HUG && mode != SizingMode.FILL && mode != SizingMode.STRETCH;
    }

    private void appendLayout(LayoutSpec l, boolean isRoot, StringBuilder sb) {
        if (l == null) {
            sb.append("|lay=?");
            return;
        }
        sb.append("|lay=").append(l.getType()).append('/').append(l.getDirection())
                .append('/').append(l.getMainAxisAlignment()).append('/').append(l.getCrossAxisAlignment())
                .append('/').append(l.isWrap() ? "wrap" : "nowrap")
                .append("|gap=").append(num(l.getGap()));
        EdgeInsets p = l.getPadding();
        if (p != null) {
            sb.append("|pad=").append(num(p.top())).append(',').append(num(p.right()))
                    .append(',').append(num(p.bottom())).append(',').append(num(p.left()));
        }
        if (!isRoot) {   // vi tri cua chinh root so voi trang do generator xu ly theo tung lan dung
            sb.append("|pos=").append(l.getPositioning());
            if (l.getConstraints() != null) {
                sb.append("|cons=").append(l.getConstraints().horizontal()).append(',').append(l.getConstraints().vertical());
            }
        }
    }

    private void appendStyle(StyleSpec s, StringBuilder sb) {
        if (s == null) {
            sb.append("|st=?");
            return;
        }
        sb.append("|bg=").append(s.getBackgroundColor()).append('/').append(s.getBackgroundGradient())
                .append("|bd=").append(s.getBorderColor()).append('/').append(num2(s.getBorderWidth()))
                .append("|op=").append(num2(s.getOpacity()))
                .append("|r=").append(num2(s.getCornerRadius())).append(radii(s.getCornerRadii()))
                .append("|font=").append(s.getFontFamily()).append('/').append(num2(s.getFontSize()))
                .append('/').append(num2(s.getFontWeight())).append('/').append(num2(s.getLineHeight()))
                .append('/').append(num2(s.getLetterSpacing())).append('/').append(s.getTextAlign())
                .append('/').append(s.getTextAutoResize()).append('/').append(s.getFontStyle()).append('/').append(s.getTextCase())
                .append("|sh=").append(shadows(s.getShadows()))
                .append("|clip=").append(s.getClipsContent())
                .append("|vis=").append(s.getVisible());
    }

    private String radii(List<Double> radii) {
        if (radii == null || radii.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("[");
        for (Double r : radii) sb.append(num2(r)).append(',');
        return sb.append(']').toString();
    }

    private String shadows(List<ShadowSpec> shadows) {
        if (shadows == null || shadows.isEmpty()) return "-";
        StringBuilder sb = new StringBuilder();
        for (ShadowSpec sh : shadows) {
            sb.append(sh.inset() ? "in" : "out").append(':').append(num2(sh.x())).append(',').append(num2(sh.y()))
                    .append(',').append(num2(sh.blur())).append(',').append(num2(sh.spread()))
                    .append(',').append(sh.color()).append(';');
        }
        return sb.toString();
    }

    /**
     * Anh: IR khong giu noi dung anh, nen dung imageRef (hash anh cua Figma) neu co, khong thi ten layer.
     * Anh anh huong CSS (background theo id node) nen phai thuoc cau truc, khong the thanh prop.
     */
    private void appendAsset(DesignNode node, StringBuilder sb) {
        if (node.getAsset() == null || !node.getAsset().exportAsImage()) return;
        String ref = node.getStyle() != null ? node.getStyle().getImageRef() : null;
        sb.append("|img=").append(ref != null ? "ref:" + ref : "name:" + node.getName())
                .append('/').append(node.getAsset().kind());
        Bounds render = node.getAsset().renderBounds();
        Bounds b = node.getBounds();
        if (render != null && b != null) {
            sb.append("|rb=").append(num(sub(render.x(), b.x()))).append(',').append(num(sub(render.y(), b.y())))
                    .append(',').append(num(render.width())).append(',').append(num(render.height()));
        }
    }

    private void appendTransition(TransitionSpec t, StringBuilder sb) {
        if (t == null) return;
        sb.append("|tr=").append(t.type()).append('/').append(t.durationMs()).append('/').append(t.easing());
    }

    // ------------------------------------------------------------------ tien ich

    private String mode(SizingMode mode) {
        return mode == null ? "?" : mode.name();
    }

    private LayoutSpec layoutOf(DesignNode node) {
        return node.getLayout() != null ? node.getLayout() : LayoutSpec.builder().build();
    }

    private boolean hasSize(Bounds b) {
        return b != null && b.x() != null && b.y() != null
                && b.width() != null && b.height() != null && b.width() > 0 && b.height() > 0;
    }

    private Double sub(Double a, Double b) {
        return a == null || b == null ? null : a - b;
    }

    /** Lam tron 1 chu so thap phan de bo nhieu so thuc cua Figma (1440 vs 1440.0000001). */
    private String num(Double value) {
        if (value == null) return "?";
        return String.valueOf(Math.round(value * 10.0) / 10.0);
    }

    /** Lam tron 2 chu so thap phan cho gia tri style (opacity, radius, shadow...). */
    private String num2(Double value) {
        if (value == null) return "?";
        return String.valueOf(Math.round(value * 100.0) / 100.0);
    }

    private String num2(double value) {
        return num2(Double.valueOf(value));
    }

    private List<DesignNode> childrenOf(DesignNode node) {
        return node.getChildren() != null ? node.getChildren() : List.of();
    }

    private String sha256(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
