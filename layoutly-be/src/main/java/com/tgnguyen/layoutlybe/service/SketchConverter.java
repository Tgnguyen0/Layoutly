package com.tgnguyen.layoutlybe.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Chuyen file .sketch (ZIP chua JSON) sang JSON co hinh dang giong Figma REST API,
 * de FigmaParserService va toan bo generator dung lai duoc.
 */
public class SketchConverter {
    private static final int MAX_ENTRIES = 5000;
    private static final int MAX_ENTRY_BYTES = 25 * 1024 * 1024;
    private static final long MAX_TOTAL_BYTES = 200L * 1024 * 1024;
    private static final int MAX_NODES = 20000;
    private static final int MAX_DEPTH = 40;

    private final ObjectMapper mapper = new ObjectMapper();

    public record Result(String rawJson, Map<String, String> assetPathsByNodeId,
                         Map<String, byte[]> files, List<String> warnings) {}

    /** Trang thai cua MOT lan convert (converter khong giu state nen dung chung duoc). */
    private static final class Context {
        final Map<String, byte[]> entries;
        final Map<String, JsonNode> symbols = new HashMap<>();
        final Set<String> artboardIds = new HashSet<>();
        final Map<String, String> paths = new LinkedHashMap<>();
        final Map<String, byte[]> files = new LinkedHashMap<>();
        final Set<String> warnings = new LinkedHashSet<>();
        int nodes;
        Context(Map<String, byte[]> entries) { this.entries = entries; }
    }

    public Result convert(InputStream input, String fileName) throws IOException {
        Context ctx = new Context(unzip(input));
        JsonNode document = json(ctx, "document.json");

        List<JsonNode> pages = new ArrayList<>();
        for (JsonNode ref : document.path("pages")) pages.add(json(ctx, ref.path("_ref").asText() + ".json"));
        for (JsonNode foreign : document.path("foreignSymbols")) indexSymbols(ctx, foreign.path("symbolMaster"), 0);
        for (JsonNode page : pages) {
            indexSymbols(ctx, page, 0);
            for (JsonNode layer : page.path("layers")) {
                if (isScreen(layer)) ctx.artboardIds.add(layer.path("do_objectID").asText());
            }
        }

        ObjectNode root = mapper.createObjectNode();
        root.put("name", fileName);
        root.put("version", "sketch");
        ObjectNode doc = node(root.putObject("document"), "0:0", fileName, "DOCUMENT");
        ArrayNode canvases = doc.putArray("children");
        for (JsonNode page : pages) {
            List<JsonNode> layers = new ArrayList<>();
            for (JsonNode layer : page.path("layers")) {
                if (!"symbolMaster".equals(layer.path("_class").asText())) layers.add(layer);
            }
            if (layers.isEmpty()) continue;
            ObjectNode canvas = node(canvases.addObject(), page.path("do_objectID").asText(),
                    page.path("name").asText("Page"), "CANVAS");
            ArrayNode children = canvas.putArray("children");
            for (JsonNode layer : layers) convertLayer(ctx, layer, children, 0, 0, 1, 1, "", Map.of(), 0);
        }
        if (canvases.isEmpty()) throw new IllegalArgumentException("File Sketch khong co layer nao de chuyen doi.");
        return new Result(mapper.writeValueAsString(root), ctx.paths, ctx.files, List.copyOf(ctx.warnings));
    }

    private void convertLayer(Context ctx, JsonNode layer, ArrayNode siblings, double originX, double originY,
                              double scaleX, double scaleY, String idPrefix,
                              Map<String, String> overrides, int depth) {
        String kind = layer.path("_class").asText();
        if (!layer.path("isVisible").asBoolean(true) || "slice".equals(kind)) return;
        if (++ctx.nodes > MAX_NODES || depth > MAX_DEPTH) {
            throw new IllegalArgumentException("Thiet ke qua lon hoac symbol long nhau qua sau.");
        }

        JsonNode frame = layer.path("frame");
        double x = originX + frame.path("x").asDouble() * scaleX;
        double y = originY + frame.path("y").asDouble() * scaleY;
        double width = frame.path("width").asDouble() * scaleX;
        double height = frame.path("height").asDouble() * scaleY;
        String sourceId = layer.path("do_objectID").asText();
        String id = idPrefix + sourceId;
        String name = layer.path("name").asText(kind);
        JsonNode style = layer.path("style");

        if (layer.path("rotation").asDouble() != 0 || layer.path("isFlippedHorizontal").asBoolean()
                || layer.path("isFlippedVertical").asBoolean()) {
            ctx.warnings.add("Chua ho tro xoay/lat layer: " + name);
        }
        if (layer.path("hasClippingMask").asBoolean()) ctx.warnings.add("Chua ho tro mask: " + name);
        if (style.path("blur").path("isEnabled").asBoolean()) ctx.warnings.add("Chua ho tro blur: " + name);

        ObjectNode out = node(siblings.addObject(), id, name, "RECTANGLE");
        box(out, "absoluteBoundingBox", x, y, width, height);
        double opacity = style.path("contextSettings").path("opacity").asDouble(1);
        if (opacity < 1) out.put("opacity", opacity);
        addFlow(ctx, layer, out);

        switch (kind) {
            case "text" -> convertText(ctx, layer, out, sourceId, overrides);
            case "bitmap" -> {
                if (!addImage(ctx, out, id, layer.path("image").path("_ref").asText())) {
                    ctx.warnings.add("Khong tim thay anh cua layer: " + name);
                }
            }
            case "artboard", "symbolMaster", "group", "frame", "symbolInstance" ->
                    convertContainer(ctx, layer, out, kind, x, y, width, height, scaleX, scaleY,
                            idPrefix, overrides, depth);
            case "rectangle" -> convertBox(ctx, layer, out, id, radiiOf(layer));
            case "hotspot", "MSImmutableHotspotLayer" -> { /* vung bam trong suot */ }
            case "oval", "shapePath", "shapeGroup", "triangle", "star", "polygon" -> {
                JsonNode imageFill = enabledFill(style, 4);
                if ("oval".equals(kind) && imageFill != null) {
                    convertBox(ctx, layer, out, id, null);
                    out.put("cornerRadius", Math.min(width, height) / 2);
                } else {
                    convertVector(ctx, layer, out, id, width, height, scaleX, scaleY);
                }
            }
            default -> ctx.warnings.add("Layer chua ho tro (" + kind + "): " + name);
        }
    }

    private void convertContainer(Context ctx, JsonNode layer, ObjectNode out, String kind, double x, double y,
                                  double width, double height, double scaleX, double scaleY,
                                  String idPrefix, Map<String, String> overrides, int depth) {
        JsonNode source = layer;
        String childPrefix = idPrefix;
        Map<String, String> childOverrides = overrides;
        String type = "group".equals(kind) && layer.path("groupBehavior").asInt() == 0 ? "GROUP" : "FRAME";

        if ("symbolInstance".equals(kind)) {
            Map<String, String> merged = new HashMap<>();
            for (JsonNode value : layer.path("overrideValues")) {
                if (value.path("value").isTextual()) {
                    merged.put(value.path("overrideName").asText(), value.path("value").asText());
                }
            }
            // Override cua instance ngoai cung duoc uu tien hon override luu trong master.
            String own = layer.path("do_objectID").asText() + "/";
            overrides.forEach((key, value) -> { if (key.startsWith(own)) merged.put(key.substring(own.length()), value); });
            String symbolId = overrides.getOrDefault(layer.path("do_objectID").asText() + "_symbolID",
                    layer.path("symbolID").asText());
            source = ctx.symbols.get(symbolId);
            if (source == null) {
                ctx.warnings.add("Khong tim thay symbol cua instance: " + layer.path("name").asText());
                return;
            }
            type = "INSTANCE";
            out.put("componentId", symbolId);
            double masterWidth = source.path("frame").path("width").asDouble(width);
            double masterHeight = source.path("frame").path("height").asDouble(height);
            scaleX = masterWidth > 0 ? width / masterWidth : 1;
            scaleY = masterHeight > 0 ? height / masterHeight : 1;
            if (Math.abs(scaleX - 1) > .01 || Math.abs(scaleY - 1) > .01) {
                ctx.warnings.add("Instance doi kich thuoc duoc co gian theo ti le: " + layer.path("name").asText());
            }
            childPrefix = out.path("id").asText() + ";";
            childOverrides = merged;
        }
        out.put("type", type);

        boolean screen = "artboard".equals(kind) || "symbolMaster".equals(kind) || "INSTANCE".equals(type);
        if (screen) {
            boolean colored = source.path("hasBackgroundColor").asBoolean()
                    && (!"INSTANCE".equals(type) || source.path("includeBackgroundColorInInstance").asBoolean());
            if (colored) solid(out.putArray("fills"), source.path("backgroundColor"));
            else if ("artboard".equals(kind)) solid(out.putArray("fills"), null);
            if ("artboard".equals(kind)) out.put("clipsContent", true);
        }
        if (!out.has("fills") && !"GROUP".equals(type)) {
            addPaints(ctx, layer.path("style"), out);
            if (layer.path("groupBehavior").asInt() == 1) out.put("clipsContent", true);
        }

        ArrayNode children = out.putArray("children");
        for (JsonNode child : source.path("layers")) {
            convertLayer(ctx, child, children, x, y, scaleX, scaleY, childPrefix, childOverrides, depth + 1);
        }
    }

    private void convertBox(Context ctx, JsonNode layer, ObjectNode out, String id, double[] radii) {
        JsonNode style = layer.path("style");
        addPaints(ctx, style, out);
        if (radii != null) {
            if (radii[0] == radii[1] && radii[1] == radii[2] && radii[2] == radii[3]) {
                if (radii[0] > 0) out.put("cornerRadius", radii[0]);
            } else {
                ArrayNode array = out.putArray("rectangleCornerRadii");
                for (double radius : radii) array.add(radius);
            }
        }
        JsonNode imageFill = enabledFill(style, 4);
        if (imageFill != null && !addImage(ctx, out, id, imageFill.path("image").path("_ref").asText())) {
            ctx.warnings.add("Khong tim thay anh fill cua layer: " + layer.path("name").asText());
        }
    }

    /** Fill, border, shadow cua layer dang hop. */
    private void addPaints(Context ctx, JsonNode style, ObjectNode out) {
        ArrayNode fills = out.putArray("fills");
        for (JsonNode fill : style.path("fills")) {
            if (!fill.path("isEnabled").asBoolean(true)) continue;
            int fillType = fill.path("fillType").asInt();
            if (fillType == 0) {
                solid(fills, fill.path("color"));
            } else if (fillType == 1) {
                JsonNode gradient = fill.path("gradient");
                if (gradient.path("gradientType").asInt() != 0) {
                    ctx.warnings.add("Gradient radial/angular duoc thay bang linear.");
                }
                ObjectNode paint = fills.addObject().put("type", "GRADIENT_LINEAR");
                ArrayNode handles = paint.putArray("gradientHandlePositions");
                for (String key : new String[]{"from", "to"}) {
                    double[] point = point(gradient.path(key).asText());
                    handles.addObject().put("x", point[0]).put("y", point[1]);
                }
                ArrayNode stops = paint.putArray("gradientStops");
                for (JsonNode stop : gradient.path("stops")) {
                    ObjectNode target = stops.addObject().put("position", stop.path("position").asDouble());
                    color(target.putObject("color"), stop.path("color"));
                }
            }
        }
        for (JsonNode border : style.path("borders")) {
            if (!border.path("isEnabled").asBoolean(true) || border.path("fillType").asInt() != 0) continue;
            solid(out.putArray("strokes"), border.path("color"));
            out.put("strokeWeight", border.path("thickness").asDouble(1));
            break;
        }
        ArrayNode effects = out.putArray("effects");
        addShadows(effects, style.path("shadows"), "DROP_SHADOW");
        addShadows(effects, style.path("innerShadows"), "INNER_SHADOW");
    }

    private void addShadows(ArrayNode effects, JsonNode shadows, String type) {
        for (JsonNode shadow : shadows) {
            if (!shadow.path("isEnabled").asBoolean(true)) continue;
            ObjectNode effect = effects.addObject().put("type", type)
                    .put("radius", shadow.path("blurRadius").asDouble())
                    .put("spread", shadow.path("spread").asDouble());
            effect.putObject("offset").put("x", shadow.path("offsetX").asDouble())
                    .put("y", shadow.path("offsetY").asDouble());
            color(effect.putObject("color"), shadow.path("color"));
        }
    }

    private void convertText(Context ctx, JsonNode layer, ObjectNode out, String sourceId,
                             Map<String, String> overrides) {
        out.put("type", "TEXT");
        JsonNode attributed = layer.path("attributedString");
        out.put("characters", overrides.getOrDefault(sourceId + "_stringValue", attributed.path("string").asText()));
        JsonNode runs = attributed.path("attributes");
        if (runs.size() > 1) ctx.warnings.add("Text nhieu kieu chu chi lay kieu dau tien: " + layer.path("name").asText());
        JsonNode attributes = runs.path(0).path("attributes");
        JsonNode font = attributes.path("MSAttributedStringFontAttribute").path("attributes");
        String postScript = font.path("name").asText("Arial");
        String[] parts = postScript.split("-", 2);
        String variant = parts.length == 2 ? parts[1].toLowerCase(Locale.ROOT) : "";

        ObjectNode text = out.putObject("style");
        text.put("fontFamily", parts[0].replaceAll("(?<=[a-z])(?=[A-Z])", " ").replaceAll("( MT| PS)+$", ""));
        text.put("fontSize", font.path("size").asDouble(14));
        text.put("fontWeight", weightOf(variant));
        if (variant.contains("italic") || variant.contains("oblique")) text.put("fontStyle", "Italic");
        JsonNode paragraph = attributes.path("paragraphStyle");
        text.put("textAlignHorizontal", switch (paragraph.path("alignment").asInt()) {
            case 1 -> "RIGHT";
            case 2 -> "CENTER";
            case 3 -> "JUSTIFIED";
            default -> "LEFT";
        });
        double lineHeight = paragraph.path("maximumLineHeight").asDouble();
        if (lineHeight > 0) text.put("lineHeightPx", lineHeight);
        if (attributes.has("kerning")) text.put("letterSpacing", attributes.path("kerning").asDouble());
        int transform = attributes.path("MSAttributedStringTextTransformAttribute").asInt();
        if (transform == 1) text.put("textCase", "UPPER");
        if (transform == 2) text.put("textCase", "LOWER");
        text.put("textAutoResize", switch (layer.path("textBehaviour").asInt()) {
            case 0 -> "WIDTH_AND_HEIGHT";
            case 1 -> "HEIGHT";
            default -> "NONE";
        });

        // Fill cua layer (neu co) de len mau chu trong attributedString.
        JsonNode fill = enabledFill(layer.path("style"), 0);
        solid(out.putArray("fills"), fill != null ? fill.path("color")
                : attributes.has("MSAttributedStringColorAttribute")
                ? attributes.path("MSAttributedStringColorAttribute") : black());
    }

    private void convertVector(Context ctx, JsonNode layer, ObjectNode out, String id, double width, double height,
                               double scaleX, double scaleY) {
        out.put("type", "VECTOR");
        JsonNode style = layer.path("style");
        StringBuilder path = new StringBuilder();
        if ("shapeGroup".equals(layer.path("_class").asText())) {
            for (JsonNode child : layer.path("layers")) {
                JsonNode frame = child.path("frame");
                appendPath(path, child, frame.path("x").asDouble() * scaleX, frame.path("y").asDouble() * scaleY,
                        frame.path("width").asDouble() * scaleX, frame.path("height").asDouble() * scaleY);
            }
            ctx.warnings.add("Boolean shape duoc ve gan dung (even-odd): " + layer.path("name").asText());
        } else {
            appendPath(path, layer, 0, 0, width, height);
        }

        String defs = "";
        String fill = "none";
        JsonNode solidFill = enabledFill(style, 0);
        JsonNode gradientFill = enabledFill(style, 1);
        if (solidFill != null) fill = css(solidFill.path("color"));
        if (gradientFill != null) {
            double[] from = point(gradientFill.path("gradient").path("from").asText());
            double[] to = point(gradientFill.path("gradient").path("to").asText());
            StringBuilder stops = new StringBuilder();
            for (JsonNode stop : gradientFill.path("gradient").path("stops")) {
                stops.append(String.format(Locale.ROOT, "<stop offset=\"%.4f\" stop-color=\"%s\"/>",
                        stop.path("position").asDouble(), css(stop.path("color"))));
            }
            defs = String.format(Locale.ROOT,
                    "<defs><linearGradient id=\"g\" x1=\"%.4f\" y1=\"%.4f\" x2=\"%.4f\" y2=\"%.4f\">%s</linearGradient></defs>",
                    from[0], from[1], to[0], to[1], stops);
            fill = "url(#g)";
        }
        String stroke = "";
        double pad = 0;
        for (JsonNode border : style.path("borders")) {
            if (!border.path("isEnabled").asBoolean(true)) continue;
            double thickness = border.path("thickness").asDouble(1);
            stroke = String.format(Locale.ROOT, " stroke=\"%s\" stroke-width=\"%.2f\"", css(border.path("color")), thickness);
            pad = thickness / 2;
            break;
        }
        if (style.path("shadows").size() > 0) ctx.warnings.add("Chua ve shadow cho vector: " + layer.path("name").asText());

        // Duong thang co chieu rong/cao = 0 nen can no khung de net ve khong bi cat.
        double boxWidth = Math.max(width, 1) + pad * 2;
        double boxHeight = Math.max(height, 1) + pad * 2;
        JsonNode bounds = out.path("absoluteBoundingBox");
        box(out, "absoluteRenderBounds", bounds.path("x").asDouble() - pad, bounds.path("y").asDouble() - pad,
                boxWidth, boxHeight);
        String svg = String.format(Locale.ROOT,
                "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"%.2f\" height=\"%.2f\" viewBox=\"%.2f %.2f %.2f %.2f\">"
                        + "%s<path d=\"%s\" fill=\"%s\" fill-rule=\"evenodd\"%s/></svg>",
                boxWidth, boxHeight, -pad, -pad, boxWidth, boxHeight, defs, path, fill, stroke);
        putAsset(ctx, id, "svg", svg.getBytes(StandardCharsets.UTF_8));
    }

    private void appendPath(StringBuilder d, JsonNode shape, double offsetX, double offsetY, double width, double height) {
        JsonNode points = shape.path("points");
        if (points.size() < 2) return;
        boolean closed = shape.path("isClosed").asBoolean(true);
        move(d, "M", place(points.get(0).path("point"), offsetX, offsetY, width, height));
        int segments = closed ? points.size() : points.size() - 1;
        for (int i = 0; i < segments; i++) {
            JsonNode a = points.get(i);
            JsonNode b = points.get((i + 1) % points.size());
            boolean curveFrom = a.path("hasCurveFrom").asBoolean();
            boolean curveTo = b.path("hasCurveTo").asBoolean();
            if (curveFrom || curveTo) {
                move(d, "C", place(a.path(curveFrom ? "curveFrom" : "point"), offsetX, offsetY, width, height));
                move(d, " ", place(b.path(curveTo ? "curveTo" : "point"), offsetX, offsetY, width, height));
                move(d, " ", place(b.path("point"), offsetX, offsetY, width, height));
            } else {
                move(d, "L", place(b.path("point"), offsetX, offsetY, width, height));
            }
        }
        if (closed) d.append('Z');
    }

    private double[] place(JsonNode value, double offsetX, double offsetY, double width, double height) {
        double[] point = point(value.asText());
        return new double[]{offsetX + point[0] * width, offsetY + point[1] * height};
    }

    private void move(StringBuilder d, String command, double[] point) {
        d.append(command).append(String.format(Locale.ROOT, "%.3f,%.3f", point[0], point[1]));
    }

    private void addFlow(Context ctx, JsonNode layer, ObjectNode out) {
        JsonNode flow = layer.path("flow");
        String destination = flow.path("destinationArtboardID").asText();
        if (destination.isEmpty()) return;
        if (!ctx.artboardIds.contains(destination)) {
            ctx.warnings.add("Lien ket 'Back' hoac toi artboard khong ton tai bi bo qua.");
            return;
        }
        ObjectNode interaction = out.putArray("interactions").addObject();
        interaction.putObject("trigger").put("type", "ON_CLICK");
        ObjectNode action = interaction.putArray("actions").addObject()
                .put("type", "NODE").put("navigation", "NAVIGATE").put("destinationId", destination);
        boolean slide = flow.path("animationType").asInt() > 0;
        action.putObject("transition").put("type", slide ? "SLIDE_IN" : "DISSOLVE").put("duration", 0.3)
                .putObject("easing").put("type", "EASE_IN_AND_OUT");
    }

    private boolean addImage(Context ctx, ObjectNode out, String id, String ref) {
        for (String candidate : new String[]{ref, ref + ".png", ref + ".jpg", ref + ".jpeg", ref + ".webp"}) {
            byte[] bytes = ctx.entries.get(candidate);
            if (bytes == null || bytes.length < 4) continue;
            String extension = (bytes[0] & 0xff) == 0xff ? "jpg"
                    : bytes[0] == 'R' ? "webp" : (bytes[0] & 0xff) == 0x89 ? "png" : null;
            if (extension == null) return false; // PDF/TIFF: trinh duyet khong hien duoc
            ArrayNode fills = out.has("fills") ? (ArrayNode) out.get("fills") : out.putArray("fills");
            fills.addObject().put("type", "IMAGE").put("imageRef", ref);
            putAsset(ctx, id, extension, bytes);
            return true;
        }
        return false;
    }

    private void putAsset(Context ctx, String id, String extension, byte[] bytes) {
        // Ten file sinh tu so thu tu: khong phu thuoc du lieu trong file upload.
        String path = "assets/sketch-" + (ctx.files.size() + 1) + "." + extension;
        ctx.paths.put(id, path);
        ctx.files.put(path, bytes);
    }

    private void indexSymbols(Context ctx, JsonNode layer, int depth) {
        if (depth > MAX_DEPTH) return;
        if ("symbolMaster".equals(layer.path("_class").asText())) {
            ctx.symbols.put(layer.path("symbolID").asText(), layer);
        }
        for (JsonNode child : layer.path("layers")) indexSymbols(ctx, child, depth + 1);
    }

    private boolean isScreen(JsonNode layer) {
        String kind = layer.path("_class").asText();
        return "artboard".equals(kind) || "frame".equals(kind)
                || ("group".equals(kind) && layer.path("groupBehavior").asInt() == 1);
    }

    private double[] radiiOf(JsonNode layer) {
        double[] radii = new double[4];
        double fixed = layer.path("fixedRadius").asDouble();
        JsonNode points = layer.path("points");
        for (int i = 0; i < 4; i++) radii[i] = points.path(i).path("cornerRadius").asDouble(fixed);
        return radii;
    }

    private JsonNode enabledFill(JsonNode style, int fillType) {
        for (JsonNode fill : style.path("fills")) {
            if (fill.path("isEnabled").asBoolean(true) && fill.path("fillType").asInt() == fillType) return fill;
        }
        return null;
    }

    private static int weightOf(String variant) {
        if (variant.contains("thin")) return 100;
        if (variant.contains("extralight") || variant.contains("ultralight")) return 200;
        if (variant.contains("light")) return 300;
        if (variant.contains("medium")) return 500;
        if (variant.contains("semibold") || variant.contains("demibold")) return 600;
        if (variant.contains("extrabold") || variant.contains("ultrabold")) return 800;
        if (variant.contains("black") || variant.contains("heavy")) return 900;
        if (variant.contains("bold")) return 700;
        return 400;
    }

    private ObjectNode node(ObjectNode target, String id, String name, String type) {
        return target.put("id", id).put("name", name).put("type", type);
    }

    private void box(ObjectNode out, String field, double x, double y, double width, double height) {
        out.putObject(field).put("x", x).put("y", y).put("width", width).put("height", height);
    }

    /** color == null nghia la mau trang (artboard khong dat mau nen). */
    private void solid(ArrayNode paints, JsonNode color) {
        ObjectNode target = paints.addObject().put("type", "SOLID").putObject("color");
        if (color == null) target.put("r", 1).put("g", 1).put("b", 1).put("a", 1);
        else color(target, color);
    }

    private void color(ObjectNode target, JsonNode color) {
        target.put("r", color.path("red").asDouble()).put("g", color.path("green").asDouble())
                .put("b", color.path("blue").asDouble()).put("a", color.path("alpha").asDouble(1));
    }

    private JsonNode black() {
        return mapper.createObjectNode().put("alpha", 1);
    }

    private String css(JsonNode color) {
        return String.format(Locale.ROOT, "rgba(%d,%d,%d,%.3f)",
                Math.round(color.path("red").asDouble() * 255), Math.round(color.path("green").asDouble() * 255),
                Math.round(color.path("blue").asDouble() * 255), color.path("alpha").asDouble(1));
    }

    /** "{0.5, 1}" -> [0.5, 1] */
    private static double[] point(String value) {
        String[] parts = value.replaceAll("[{}\\s]", "").split(",");
        try {
            return new double[]{Double.parseDouble(parts[0]), Double.parseDouble(parts[1])};
        } catch (RuntimeException exception) {
            return new double[]{0, 0};
        }
    }

    private JsonNode json(Context ctx, String entry) throws IOException {
        byte[] bytes = ctx.entries.get(entry);
        if (bytes == null) throw new IllegalArgumentException("File .sketch thieu " + entry);
        return mapper.readTree(bytes);
    }

    /** Doc ZIP vao bo nho (khong ghi ra dia nen khong co zip-slip), co gioi han chong zip bomb. */
    private Map<String, byte[]> unzip(InputStream input) throws IOException {
        Map<String, byte[]> entries = new HashMap<>();
        long total = 0;
        int count = 0;
        try (ZipInputStream zip = new ZipInputStream(input)) {
            byte[] buffer = new byte[8192];
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (++count > MAX_ENTRIES) throw new IllegalArgumentException("File .sketch co qua nhieu entry.");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                for (int read = zip.read(buffer); read != -1; read = zip.read(buffer)) {
                    total += read;
                    if (out.size() + read > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES) {
                        throw new IllegalArgumentException("File .sketch giai nen qua lon.");
                    }
                    out.write(buffer, 0, read);
                }
                entries.put(entry.getName(), out.toByteArray());
            }
        }
        if (entries.isEmpty()) {
            throw new IllegalArgumentException("Khong phai file .sketch hop le (can Sketch 43 tro len).");
        }
        return entries;
    }
}
