package com.tgnguyen.layoutlybe.service;

import com.tgnguyen.layoutlybe.model.ir.*;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.*;

/**
 * Generates real React Native (TypeScript / Expo) source code from Layoutly's DesignNode IR.
 * Uses native primitives (SafeAreaView, ScrollView, View, Text, Image, Pressable, TextInput)
 * and StyleSheet.create(...) with proper Flexbox, typography, border, radius, shadow/elevation,
 * and reusable component extraction for repeated card/list items.
 */
@Service
public class ReactNativeGeneratorService {

    private static final Set<String> RESERVED_NAMES = Set.of("App", "View", "Text", "Image", "ScrollView", "Pressable", "SafeAreaView", "TextInput", "StyleSheet");

    public record GeneratedScreen(String componentName, String fileName, String routeName, String source, String nodeId) {
    }

    public record GeneratedComponent(String componentName, String fileName, String source) {
    }

    public record GeneratedProject(List<GeneratedScreen> screens, List<GeneratedComponent> components, String themeSource) {
    }

    public String generate(DesignNode root) {
        return generate(root, Map.of());
    }

    public String generate(DesignNode root, Map<String, String> assetPathByNodeId) {
        List<GeneratedScreen> screens = generateScreens(root, assetPathByNodeId);
        return screens.isEmpty() ? emptyScreen() : screens.get(0).source();
    }

    public GeneratedProject generateProject(DesignNode root, Map<String, String> assetPathByNodeId) {
        List<DesignNode> screenRoots = findScreenRoots(root);
        Map<String, Integer> usedNames = new LinkedHashMap<>();
        List<String> screenNames = new ArrayList<>();
        Map<String, String> routeByNodeId = new LinkedHashMap<>();
        Map<String, String> colorTokens = new LinkedHashMap<>();
        Map<Integer, Integer> fontSizes = new LinkedHashMap<>();

        for (DesignNode screenRoot : screenRoots) {
            String base = toScreenComponentName(screenRoot.getName());
            int count = usedNames.merge(base, 1, Integer::sum);
            String componentName = count == 1 ? base : base + count;
            screenNames.add(componentName);
            indexNodes(screenRoot, componentName, routeByNodeId);
            collectThemeTokens(screenRoot, colorTokens, fontSizes);
        }

        // Detect repeated structural containers (e.g. cards/items) to extract reusable components
        Map<String, ExtractedTemplate> reusableTemplates = detectReusableTemplates(screenRoots);
        List<GeneratedComponent> components = new ArrayList<>();
        for (ExtractedTemplate template : reusableTemplates.values()) {
            components.add(new GeneratedComponent(
                    template.componentName(),
                    template.componentName() + ".tsx",
                    generateReusableComponent(template, assetPathByNodeId)
            ));
        }

        List<GeneratedScreen> screens = new ArrayList<>();
        for (int i = 0; i < screenRoots.size(); i++) {
            DesignNode screenRoot = screenRoots.get(i);
            String componentName = screenNames.get(i);
            String source = generateScreen(screenRoot, componentName, routeByNodeId, assetPathByNodeId, reusableTemplates);
            screens.add(new GeneratedScreen(componentName, componentName + ".tsx", componentName, source, screenRoot.getId()));
        }

        String themeSource = generateThemeFile(colorTokens, fontSizes);
        return new GeneratedProject(screens, components, themeSource);
    }

    public List<GeneratedScreen> generateScreens(DesignNode root, Map<String, String> assetPathByNodeId) {
        return generateProject(root, assetPathByNodeId).screens();
    }

    private String generateScreen(DesignNode root,
                                  String componentName,
                                  Map<String, String> routeByNodeId,
                                  Map<String, String> assetPathByNodeId,
                                  Map<String, ExtractedTemplate> reusableTemplates) {
        RenderContext ctx = new RenderContext(routeByNodeId, componentName, assetPathByNodeId, reusableTemplates);
        Bounds rootBounds = root.getBounds();
        boolean scrollable = rootBounds == null || rootBounds.height() == null || rootBounds.height() > 740;
        if (scrollable) ctx.usesScrollView = true;

        String rootStyleName = ctx.registerContainerStyle(root, null, true);
        StringBuilder body = new StringBuilder();
        renderChildren(root, root, 4, body, ctx);

        StringBuilder out = new StringBuilder();
        out.append("import React from 'react';\n");
        out.append("import {\n");
        out.append("  SafeAreaView,\n");
        if (ctx.usesScrollView) out.append("  ScrollView,\n");
        out.append("  StyleSheet,\n");
        if (ctx.usesText) out.append("  Text,\n");
        if (ctx.usesTextInput) out.append("  TextInput,\n");
        if (ctx.usesImage) out.append("  Image,\n");
        if (ctx.usesPressable) out.append("  Pressable,\n");
        out.append("  View,\n");
        out.append("} from 'react-native';\n");

        for (String comp : ctx.usedComponents) {
            out.append("import ").append(comp).append(" from '../components/").append(comp).append("';\n");
        }
        out.append("\n");

        if (ctx.usesNavigation) {
            out.append("export interface ").append(componentName).append("Props {\n");
            out.append("  navigation?: { navigate: (screen: string) => void };\n");
            out.append("}\n\n");
            out.append("export default function ").append(componentName).append("({ navigation }: ").append(componentName).append("Props) {\n");
        } else {
            out.append("export default function ").append(componentName).append("() {\n");
        }

        out.append("  return (\n");
        out.append("    <SafeAreaView style={styles.safeArea}>\n");
        if (scrollable) {
            out.append("      <ScrollView\n");
            out.append("        style={styles.scrollView}\n");
            out.append("        contentContainerStyle={styles.").append(rootStyleName).append("}\n");
            out.append("        showsVerticalScrollIndicator={false}\n");
            out.append("      >\n");
            out.append(body);
            out.append("      </ScrollView>\n");
        } else {
            out.append("      <View style={styles.").append(rootStyleName).append("}>\n");
            out.append(body);
            out.append("      </View>\n");
        }
        out.append("    </SafeAreaView>\n");
        out.append("  );\n");
        out.append("}\n\n");

        out.append("const styles = StyleSheet.create({\n");
        out.append("  safeArea: {\n");
        out.append("    flex: 1,\n");
        String bg = root.getStyle() != null && root.getStyle().getBackgroundColor() != null
                ? root.getStyle().getBackgroundColor() : "#FFFFFF";
        out.append("    backgroundColor: ").append(tsString(bg)).append(",\n");
        out.append("  },\n");
        if (scrollable) {
            out.append("  scrollView: {\n");
            out.append("    flex: 1,\n");
            out.append("  },\n");
        }
        for (Map.Entry<String, Map<String, String>> entry : ctx.styles.entrySet()) {
            out.append("  ").append(entry.getKey()).append(": {\n");
            for (Map.Entry<String, String> prop : entry.getValue().entrySet()) {
                out.append("    ").append(prop.getKey()).append(": ").append(prop.getValue()).append(",\n");
            }
            out.append("  },\n");
        }
        out.append("});\n");
        return out.toString();
    }

    private void renderChildren(DesignNode parent, DesignNode layoutParent, int depth, StringBuilder out, RenderContext ctx) {
        for (DesignNode child : childrenOf(parent)) {
            if ("DOCUMENT".equals(child.getType()) || "CANVAS".equals(child.getType())) {
                renderChildren(child, layoutParent, depth, out, ctx);
                continue;
            }
            renderNode(child, layoutParent, depth, out, ctx);
        }
    }

    private void renderNode(DesignNode node, DesignNode parent, int depth, StringBuilder out, RenderContext ctx) {
        if (node == null) return;
        String indent = "  ".repeat(depth);

        // Reuse extracted component when matching a repeated structural template
        String signature = structuralSignature(node);
        ExtractedTemplate template = signature != null ? ctx.reusableTemplates.get(signature) : null;
        if (template != null && !ctx.insideComponent) {
            ctx.usedComponents.add(template.componentName());
            List<String> texts = collectTexts(node);
            String title = texts.isEmpty() ? safeLabel(node) : texts.get(0);
            String subtitle = texts.size() > 1 ? texts.get(1) : null;
            out.append(indent).append("<").append(template.componentName())
                    .append(" title=").append(jsxAttr(title));
            if (subtitle != null) {
                out.append(" subtitle=").append(jsxAttr(subtitle));
            }
            out.append(" />\n");
            return;
        }

        // Input field
        if (node.getRole() == NodeRole.INPUT) {
            ctx.usesTextInput = true;
            String styleKey = ctx.registerContainerStyle(node, parent, false);
            String placeholder = firstText(node);
            out.append(indent).append("<TextInput\n");
            out.append(indent).append("  style={styles.").append(styleKey).append("}\n");
            if (placeholder != null) {
                out.append(indent).append("  placeholder=").append(jsxAttr(placeholder)).append("\n");
                out.append(indent).append("  placeholderTextColor=\"#94A3B8\"\n");
            }
            out.append(indent).append("/>\n");
            return;
        }

        // Text node
        if ("TEXT".equals(node.getType())) {
            ctx.usesText = true;
            String styleKey = ctx.registerTextStyle(node, parent);
            String text = node.getText() == null ? "" : node.getText();
            out.append(indent).append("<Text style={styles.").append(styleKey).append("}>")
                    .append(escapeJsxText(text))
                    .append("</Text>\n");
            return;
        }

        // Image or exportable vector/icon asset
        String assetPath = ctx.assetPathByNodeId.get(node.getId());
        boolean isImageNode = assetPath != null
                || (node.getAsset() != null && node.getAsset().exportAsImage());
        if (isImageNode && childrenOf(node).isEmpty()) {
            ctx.usesImage = true;
            String styleKey = ctx.registerImageStyle(node, parent);
            out.append(indent).append("<Image\n");
            if (assetPath != null) {
                String relPath = assetPath.startsWith("assets/") ? "../" + assetPath : "../assets/" + assetPath;
                out.append(indent).append("  source={require(").append(tsString(relPath)).append(")}\n");
            } else {
                out.append(indent).append("  source={{ uri: 'https://placehold.co/320x200/png' }}\n");
            }
            out.append(indent).append("  style={styles.").append(styleKey).append("}\n");
            out.append(indent).append("  resizeMode=\"cover\"\n");
            out.append(indent).append("  accessibilityLabel=").append(jsxAttr(safeLabel(node))).append("\n");
            out.append(indent).append("/>\n");
            return;
        }

        // Interactive button or prototype navigation link -> Pressable
        String targetRoute = resolveRoute(node, ctx);
        boolean isButton = node.getRole() == NodeRole.BUTTON || targetRoute != null;
        String styleKey = ctx.registerContainerStyle(node, parent, false);

        if (isButton) {
            ctx.usesPressable = true;
            if (targetRoute != null) ctx.usesNavigation = true;
            out.append(indent).append("<Pressable\n");
            out.append(indent).append("  style={({ pressed }) => [styles.").append(styleKey).append(", pressed && { opacity: 0.85 }]}\n");
            if (targetRoute != null) {
                out.append(indent).append("  onPress={() => navigation?.navigate(").append(tsString(targetRoute)).append(")}\n");
            } else {
                out.append(indent).append("  onPress={() => {}}\n");
            }
            out.append(indent).append("  accessibilityRole=\"button\"\n");
            out.append(indent).append(">\n");
            renderChildren(node, node, depth + 1, out, ctx);
            out.append(indent).append("</Pressable>\n");
            return;
        }

        // Container View
        List<DesignNode> children = childrenOf(node);
        if (children.isEmpty()) {
            out.append(indent).append("<View style={styles.").append(styleKey).append("} />\n");
        } else {
            out.append(indent).append("<View style={styles.").append(styleKey).append("}>\n");
            renderChildren(node, node, depth + 1, out, ctx);
            out.append(indent).append("</View>\n");
        }
    }

    private String generateReusableComponent(ExtractedTemplate template, Map<String, String> assetPathByNodeId) {
        RenderContext ctx = new RenderContext(Map.of(), template.componentName(), assetPathByNodeId, Map.of());
        ctx.insideComponent = true;
        String containerKey = ctx.registerContainerStyle(template.sampleNode(), null, false);
        StringBuilder out = new StringBuilder();
        out.append("import React from 'react';\n");
        out.append("import { StyleSheet, Text, View } from 'react-native';\n\n");
        out.append("export interface ").append(template.componentName()).append("Props {\n");
        out.append("  title: string;\n");
        out.append("  subtitle?: string;\n");
        out.append("}\n\n");
        out.append("export default function ").append(template.componentName()).append("({ title, subtitle }: ")
                .append(template.componentName()).append("Props) {\n");
        out.append("  return (\n");
        out.append("    <View style={styles.").append(containerKey).append("}>\n");
        out.append("      <Text style={styles.title}>{title}</Text>\n");
        out.append("      {subtitle ? <Text style={styles.subtitle}>{subtitle}</Text> : null}\n");
        out.append("    </View>\n");
        out.append("  );\n");
        out.append("}\n\n");
        out.append("const styles = StyleSheet.create({\n");
        for (Map.Entry<String, Map<String, String>> entry : ctx.styles.entrySet()) {
            out.append("  ").append(entry.getKey()).append(": {\n");
            for (Map.Entry<String, String> prop : entry.getValue().entrySet()) {
                out.append("    ").append(prop.getKey()).append(": ").append(prop.getValue()).append(",\n");
            }
            out.append("  },\n");
        }
        out.append("  title: {\n");
        out.append("    fontSize: 16,\n");
        out.append("    fontWeight: '600',\n");
        out.append("    color: '#0F172A',\n");
        out.append("  },\n");
        out.append("  subtitle: {\n");
        out.append("    fontSize: 13,\n");
        out.append("    color: '#64748B',\n");
        out.append("    marginTop: 4,\n");
        out.append("  },\n");
        out.append("});\n");
        return out.toString();
    }

    private String generateThemeFile(Map<String, String> colors, Map<Integer, Integer> fontSizes) {
        StringBuilder out = new StringBuilder();
        out.append("export const colors = {\n");
        if (colors.isEmpty()) {
            out.append("  background: '#FFFFFF',\n");
            out.append("  surface: '#F8FAFC',\n");
            out.append("  textPrimary: '#0F172A',\n");
            out.append("  accent: '#2563EB',\n");
        } else {
            int idx = 1;
            for (String hex : colors.keySet()) {
                if (idx > 12) break;
                out.append("  palette").append(idx++).append(": ").append(tsString(hex)).append(",\n");
            }
        }
        out.append("} as const;\n\n");

        out.append("export const typography = {\n");
        if (fontSizes.isEmpty()) {
            out.append("  body: 15,\n");
            out.append("  heading: 22,\n");
        } else {
            List<Integer> sorted = fontSizes.keySet().stream().sorted().toList();
            for (int i = 0; i < Math.min(sorted.size(), 8); i++) {
                out.append("  size").append(sorted.get(i)).append(": ").append(sorted.get(i)).append(",\n");
            }
        }
        out.append("} as const;\n");
        return out.toString();
    }

    private Map<String, ExtractedTemplate> detectReusableTemplates(List<DesignNode> screenRoots) {
        Map<String, List<DesignNode>> groups = new LinkedHashMap<>();
        for (DesignNode screen : screenRoots) {
            collectTemplateCandidates(screen, 0, groups);
        }
        Map<String, ExtractedTemplate> result = new LinkedHashMap<>();
        Set<String> usedNames = new HashSet<>(RESERVED_NAMES);
        for (Map.Entry<String, List<DesignNode>> entry : groups.entrySet()) {
            if (entry.getValue().size() >= 3) {
                DesignNode sample = entry.getValue().get(0);
                String name = uniqueName(toPascalCase(sample.getName(), "ItemCard"), usedNames);
                result.put(entry.getKey(), new ExtractedTemplate(name, sample));
                if (result.size() >= 6) break;
            }
        }
        return result;
    }

    private void collectTemplateCandidates(DesignNode node, int depth, Map<String, List<DesignNode>> groups) {
        if (node == null) return;
        if (depth >= 1 && depth <= 5) {
            String sig = structuralSignature(node);
            if (sig != null) {
                groups.computeIfAbsent(sig, k -> new ArrayList<>()).add(node);
            }
        }
        for (DesignNode child : childrenOf(node)) {
            collectTemplateCandidates(child, depth + 1, groups);
        }
    }

    private String structuralSignature(DesignNode node) {
        if (node == null || childrenOf(node).isEmpty()) return null;
        if (!("FRAME".equals(node.getType()) || "INSTANCE".equals(node.getType()) || "COMPONENT".equals(node.getType()))) {
            return null;
        }
        List<DesignNode> children = childrenOf(node);
        if (children.size() < 2 || children.size() > 6) return null;
        // Only extract simple card-like subtrees that have text children and no deep nesting
        boolean hasText = children.stream().anyMatch(c -> "TEXT".equals(c.getType()));
        boolean flatEnough = children.stream().allMatch(c -> childrenOf(c).isEmpty());
        if (!hasText || !flatEnough) return null;

        StringBuilder sig = new StringBuilder(node.getType());
        if (node.getLayout() != null && node.getLayout().getDirection() != null) {
            sig.append(':').append(node.getLayout().getDirection());
        }
        for (DesignNode child : children) {
            sig.append('|').append(child.getType());
        }
        return sig.toString();
    }

    private List<DesignNode> findScreenRoots(DesignNode root) {
        if (root == null) return List.of();
        if (!"DOCUMENT".equals(root.getType()) && !"CANVAS".equals(root.getType())) {
            return List.of(root);
        }
        List<DesignNode> pages = DesignRootSelector.exportPages(root);
        return pages.isEmpty() ? List.of(root) : pages;
    }

    private void indexNodes(DesignNode node, String routeName, Map<String, String> routeByNodeId) {
        if (node == null) return;
        if (node.getId() != null) routeByNodeId.put(node.getId(), routeName);
        for (DesignNode child : childrenOf(node)) indexNodes(child, routeName, routeByNodeId);
    }

    private void collectThemeTokens(DesignNode node, Map<String, String> colors, Map<Integer, Integer> fontSizes) {
        if (node == null) return;
        StyleSpec style = node.getStyle();
        if (style != null) {
            if (style.getBackgroundColor() != null && !style.getBackgroundColor().isBlank()) {
                colors.putIfAbsent(style.getBackgroundColor(), style.getBackgroundColor());
            }
            if (style.getFontSize() != null && style.getFontSize() > 0) {
                fontSizes.putIfAbsent((int) Math.round(style.getFontSize()), 1);
            }
        }
        for (DesignNode child : childrenOf(node)) collectThemeTokens(child, colors, fontSizes);
    }

    private String resolveRoute(DesignNode node, RenderContext ctx) {
        if (node.getLinkTargetId() == null) return null;
        String target = ctx.routeByNodeId.get(node.getLinkTargetId());
        if (target == null || target.equals(ctx.currentRoute)) return null;
        return target;
    }

    private List<String> collectTexts(DesignNode node) {
        List<String> texts = new ArrayList<>();
        if (node == null) return texts;
        if ("TEXT".equals(node.getType()) && node.getText() != null && !node.getText().isBlank()) {
            texts.add(node.getText().trim());
        }
        for (DesignNode child : childrenOf(node)) {
            texts.addAll(collectTexts(child));
        }
        return texts;
    }

    private String firstText(DesignNode node) {
        List<String> texts = collectTexts(node);
        return texts.isEmpty() ? null : texts.get(0);
    }

    private String toScreenComponentName(String raw) {
        String base = toPascalCase(raw, "Main");
        if (!base.endsWith("Screen")) base = base + "Screen";
        if (RESERVED_NAMES.contains(base)) base = base + "View";
        return base;
    }

    private String toPascalCase(String raw, String fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        String ascii = Normalizer.normalize(raw, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        String[] parts = ascii.replaceAll("[^a-zA-Z0-9]+", " ").trim().split("\\s+");
        StringBuilder out = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            out.append(Character.toUpperCase(p.charAt(0)));
            if (p.length() > 1) out.append(p.substring(1));
        }
        if (out.isEmpty()) return fallback;
        if (Character.isDigit(out.charAt(0))) out.insert(0, 'S');
        return out.toString();
    }

    private String uniqueName(String base, Set<String> used) {
        if (used.add(base)) return base;
        int n = 2;
        while (!used.add(base + n)) n++;
        return base + n;
    }

    private String safeLabel(DesignNode node) {
        return node.getName() == null || node.getName().isBlank() ? node.getType() : node.getName().trim();
    }

    private String tsString(String value) {
        if (value == null) return "''";
        return "'" + value.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n") + "'";
    }

    private String jsxAttr(String value) {
        if (value == null) return "\"\"";
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\"";
    }

    private String escapeJsxText(String text) {
        return text.replace("{", "{'{'}").replace("}", "{'}'}");
    }

    private String emptyScreen() {
        return "import React from 'react';\n"
                + "import { SafeAreaView, StyleSheet, Text } from 'react-native';\n\n"
                + "export default function EmptyScreen() {\n"
                + "  return (\n"
                + "    <SafeAreaView style={styles.container}>\n"
                + "      <Text>No design nodes found</Text>\n"
                + "    </SafeAreaView>\n"
                + "  );\n"
                + "}\n\n"
                + "const styles = StyleSheet.create({\n"
                + "  container: { flex: 1, alignItems: 'center', justifyContent: 'center' },\n"
                + "});\n";
    }

    private List<DesignNode> childrenOf(DesignNode node) {
        return node == null || node.getChildren() == null ? List.of() : node.getChildren();
    }

    private record ExtractedTemplate(String componentName, DesignNode sampleNode) {
    }

    private final class RenderContext {
        final Map<String, String> routeByNodeId;
        final String currentRoute;
        final Map<String, String> assetPathByNodeId;
        final Map<String, ExtractedTemplate> reusableTemplates;
        final Map<String, Map<String, String>> styles = new LinkedHashMap<>();
        final Set<String> usedStyleKeys = new HashSet<>(Set.of("safeArea", "scrollView"));
        final Set<String> usedComponents = new LinkedHashSet<>();
        boolean usesText;
        boolean usesTextInput;
        boolean usesImage;
        boolean usesPressable;
        boolean usesScrollView;
        boolean usesNavigation;
        boolean insideComponent;

        RenderContext(Map<String, String> routeByNodeId,
                      String currentRoute,
                      Map<String, String> assetPathByNodeId,
                      Map<String, ExtractedTemplate> reusableTemplates) {
            this.routeByNodeId = routeByNodeId;
            this.currentRoute = currentRoute;
            this.assetPathByNodeId = assetPathByNodeId == null ? Map.of() : assetPathByNodeId;
            this.reusableTemplates = reusableTemplates == null ? Map.of() : reusableTemplates;
        }

        String registerContainerStyle(DesignNode node, DesignNode parent, boolean isRoot) {
            String key = makeStyleKey(node, isRoot ? "container" : "section");
            Map<String, String> props = new LinkedHashMap<>();
            LayoutSpec layout = node.getLayout();
            Bounds bounds = node.getBounds();
            SizingSpec sizing = node.getSizing();
            StyleSpec style = node.getStyle();

            if (isRoot) {
                props.put("flexGrow", "1");
                props.put("width", "'100%'");
            } else {
                applyPositionAndSize(node, parent, bounds, sizing, props);
            }

            if (layout != null) {
                if (layout.getDirection() == Direction.ROW) {
                    props.put("flexDirection", "'row'");
                } else {
                    props.put("flexDirection", "'column'");
                }
                if (layout.isWrap()) {
                    props.put("flexWrap", "'wrap'");
                }
                if (layout.getGap() != null && layout.getGap() > 0) {
                    props.put("gap", num(layout.getGap()));
                }
                applyPadding(layout.getPadding(), props);
                String justify = mapMainAxis(layout.getMainAxisAlignment());
                if (justify != null) props.put("justifyContent", tsString(justify));
                String align = mapCrossAxis(layout.getCrossAxisAlignment());
                if (align != null) props.put("alignItems", tsString(align));
            }

            applyVisualStyle(style, props);
            styles.put(key, props);
            return key;
        }

        String registerTextStyle(DesignNode node, DesignNode parent) {
            String key = makeStyleKey(node, "text");
            Map<String, String> props = new LinkedHashMap<>();
            StyleSpec style = node.getStyle();
            applyPositionAndSize(node, parent, node.getBounds(), node.getSizing(), props);
            if (style != null) {
                if (style.getBackgroundColor() != null) props.put("color", tsString(style.getBackgroundColor()));
                if (style.getFontFamily() != null && !style.getFontFamily().isBlank()) {
                    props.put("fontFamily", tsString(style.getFontFamily()));
                }
                if (style.getFontSize() != null && style.getFontSize() > 0) {
                    props.put("fontSize", num(style.getFontSize()));
                }
                if (style.getFontWeight() != null) {
                    props.put("fontWeight", tsString(String.valueOf((int) Math.round(style.getFontWeight()))));
                }
                if (style.getLineHeight() != null && style.getLineHeight() > 0) {
                    props.put("lineHeight", num(style.getLineHeight()));
                }
                if (style.getLetterSpacing() != null && Math.abs(style.getLetterSpacing()) > 0.01) {
                    props.put("letterSpacing", num(style.getLetterSpacing()));
                }
                if (style.getTextAlign() != null) {
                    String mapped = switch (style.getTextAlign().toUpperCase(Locale.ROOT)) {
                        case "CENTER" -> "center";
                        case "RIGHT" -> "right";
                        case "JUSTIFIED" -> "justify";
                        default -> "left";
                    };
                    if (!"left".equals(mapped)) props.put("textAlign", tsString(mapped));
                }
                if (style.getOpacity() != null && style.getOpacity() < 0.999) {
                    props.put("opacity", num(style.getOpacity()));
                }
            }
            styles.put(key, props);
            return key;
        }

        String registerImageStyle(DesignNode node, DesignNode parent) {
            String key = makeStyleKey(node, "image");
            Map<String, String> props = new LinkedHashMap<>();
            applyPositionAndSize(node, parent, node.getBounds(), node.getSizing(), props);
            StyleSpec style = node.getStyle();
            if (style != null) {
                if (style.getCornerRadius() != null && style.getCornerRadius() > 0) {
                    props.put("borderRadius", num(style.getCornerRadius()));
                }
                if (style.getOpacity() != null && style.getOpacity() < 0.999) {
                    props.put("opacity", num(style.getOpacity()));
                }
            }
            styles.put(key, props);
            return key;
        }

        private void applyPositionAndSize(DesignNode node, DesignNode parent, Bounds bounds, SizingSpec sizing, Map<String, String> props) {
            boolean parentAbsolute = parent != null && parent.getLayout() != null
                    && parent.getLayout().getType() == LayoutType.ABSOLUTE;
            boolean nodeAbsolute = node.getLayout() != null
                    && node.getLayout().getPositioning() == Positioning.ABSOLUTE;

            if ((parentAbsolute || nodeAbsolute) && bounds != null && parent != null && parent.getBounds() != null) {
                props.put("position", "'absolute'");
                if (bounds.x() != null && parent.getBounds().x() != null) {
                    props.put("left", num(bounds.x() - parent.getBounds().x()));
                }
                if (bounds.y() != null && parent.getBounds().y() != null) {
                    props.put("top", num(bounds.y() - parent.getBounds().y()));
                }
            }

            if (sizing != null && sizing.getHorizontal() == SizingMode.FILL) {
                props.put("alignSelf", "'stretch'");
                props.put("flexShrink", "1");
            } else if (bounds != null && bounds.width() != null && bounds.width() > 0 && !"TEXT".equals(node.getType())) {
                props.put("width", num(bounds.width()));
            }

            if (sizing != null && sizing.getVertical() == SizingMode.FILL) {
                props.put("flex", "1");
            } else if (bounds != null && bounds.height() != null && bounds.height() > 0 && !"TEXT".equals(node.getType())) {
                props.put("minHeight", num(bounds.height()));
            }
        }

        private void applyPadding(EdgeInsets padding, Map<String, String> props) {
            if (padding == null) return;
            Double top = padding.top(), right = padding.right(), bottom = padding.bottom(), left = padding.left();
            if (top != null && top.equals(bottom) && right != null && right.equals(left)) {
                if (top > 0 && top.equals(right)) {
                    props.put("padding", num(top));
                    return;
                }
                if (top > 0) props.put("paddingVertical", num(top));
                if (right > 0) props.put("paddingHorizontal", num(right));
                return;
            }
            if (top != null && top > 0) props.put("paddingTop", num(top));
            if (right != null && right > 0) props.put("paddingRight", num(right));
            if (bottom != null && bottom > 0) props.put("paddingBottom", num(bottom));
            if (left != null && left > 0) props.put("paddingLeft", num(left));
        }

        private void applyVisualStyle(StyleSpec style, Map<String, String> props) {
            if (style == null) return;
            if (style.getBackgroundColor() != null && !style.getBackgroundColor().isBlank()) {
                props.put("backgroundColor", tsString(style.getBackgroundColor()));
            }
            if (style.getBorderColor() != null && style.getBorderWidth() != null && style.getBorderWidth() > 0) {
                props.put("borderWidth", num(style.getBorderWidth()));
                props.put("borderColor", tsString(style.getBorderColor()));
            }
            if (style.getCornerRadius() != null && style.getCornerRadius() > 0) {
                props.put("borderRadius", num(style.getCornerRadius()));
            }
            if (style.getOpacity() != null && style.getOpacity() < 0.999) {
                props.put("opacity", num(style.getOpacity()));
            }
            if (Boolean.TRUE.equals(style.getClipsContent())) {
                props.put("overflow", "'hidden'");
            }
            if (style.getShadows() != null && !style.getShadows().isEmpty()) {
                ShadowSpec s = style.getShadows().get(0);
                if (!s.inset()) {
                    props.put("shadowColor", tsString(s.color() != null ? s.color() : "#000000"));
                    props.put("shadowOffset", String.format(Locale.ROOT, "{ width: %s, height: %s }",
                            num(s.x()),
                            num(s.y())));
                    props.put("shadowOpacity", "0.14");
                    props.put("shadowRadius", num(Math.max(1.0, s.blur() / 2.0)));
                    props.put("elevation", String.valueOf(Math.max(1, (int) Math.round(s.blur() / 3.0))));
                }
            }
        }

        private String mapMainAxis(Alignment alignment) {
            if (alignment == null) return null;
            return switch (alignment) {
                case CENTER -> "center";
                case END -> "flex-end";
                case SPACE_BETWEEN -> "space-between";
                default -> null;
            };
        }

        private String mapCrossAxis(Alignment alignment) {
            if (alignment == null) return null;
            return switch (alignment) {
                case CENTER -> "center";
                case END -> "flex-end";
                case STRETCH -> "stretch";
                default -> null;
            };
        }

        private String makeStyleKey(DesignNode node, String fallback) {
            String raw = toPascalCase(node.getName(), fallback);
            String camel = Character.toLowerCase(raw.charAt(0)) + raw.substring(1);
            if (camel.length() > 28) camel = camel.substring(0, 28);
            if (usedStyleKeys.add(camel)) return camel;
            int idx = 2;
            while (!usedStyleKeys.add(camel + idx)) idx++;
            return camel + idx;
        }

        private String num(double value) {
            double rounded = Math.round(value * 100.0) / 100.0;
            if (rounded == Math.rint(rounded)) return Long.toString((long) rounded);
            return String.format(Locale.ROOT, "%.2f", rounded);
        }
    }
}
