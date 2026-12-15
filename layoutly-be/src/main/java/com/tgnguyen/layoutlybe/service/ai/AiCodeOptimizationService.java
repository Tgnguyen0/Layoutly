package com.tgnguyen.layoutlybe.service.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tgnguyen.layoutlybe.model.ai.AiMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dedicated AI-Powered Code Optimization Service.
 * Runs deterministic rule-based refactoring + optional LLM enhancement (via AiProviderRegistry)
 * followed by mandatory CodeValidationService verification and safe rollback on failure.
 */
@Service
public class AiCodeOptimizationService {

    private static final int MAX_LLM_CODE_CHARS = 18_000;
    private static final Pattern CSS_RULE_PATTERN = Pattern.compile("([^{}]+)\\{([^{}]*)\\}", Pattern.DOTALL);
    private static final Pattern GENERIC_COMP_PATTERN = Pattern.compile("export default function\\s+(Component\\d*|Frame\\d*|Page\\d*)\\s*\\(");

    private final AiProviderRegistry providerRegistry;
    private final CodeValidationService validationService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public AiCodeOptimizationService(AiProviderRegistry providerRegistry, CodeValidationService validationService) {
        this.providerRegistry = providerRegistry;
        this.validationService = validationService;
    }

    public record RenamedSymbol(String from, String to) {
    }

    public record OptimizationRequest(
            String framework,
            String level,
            String nodeId,
            boolean enabled,
            String provider
    ) {
    }

    public record OptimizationResult(
            String framework,
            String level,
            boolean enabled,
            String provider,
            boolean usedLlm,
            boolean fallbackUsed,
            boolean validationPassed,
            List<String> validationErrors,
            List<String> validationWarnings,
            List<String> changes,
            List<RenamedSymbol> renamedSymbols,
            List<String> extractedComponents,
            String initialCode,
            String optimizedCode
    ) {
    }

    public OptimizationResult optimize(String framework, String level, boolean enabled, String requestedProvider, String initialCode) {
        String fw = normalizeFramework(framework);
        String lvl = normalizeLevel(level);
        String safeInitial = initialCode == null ? "" : initialCode;

        if (!enabled || safeInitial.isBlank()) {
            return new OptimizationResult(
                    fw, lvl, false, "disabled", false, false, true,
                    List.of(), List.of(),
                    List.of("AI Optimization dang tat — giu nguyen ma nguon ban dau."),
                    List.of(), List.of(), safeInitial, safeInitial
            );
        }

        // Step 1: Deterministic local optimization pass (fast, safe, preserves 100% visual fidelity)
        LocalPassResult local = runLocalOptimizationPass(fw, lvl, safeInitial);
        CodeValidationService.ValidationReport localReport = validationService.validate(fw, safeInitial, local.code());

        String workingCode = localReport.valid() ? local.code() : safeInitial;
        List<String> changes = new ArrayList<>(local.changes());
        List<RenamedSymbol> renamed = new ArrayList<>(local.renamedSymbols());
        List<String> extracted = new ArrayList<>(local.extractedComponents());

        // Step 2: Optional LLM pass if a provider is configured and code fits context budget
        AiProvider activeProvider = resolveConfiguredProvider(requestedProvider);
        if (activeProvider != null && safeInitial.length() <= MAX_LLM_CODE_CHARS) {
            String previousErrors = null;
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    LlmOutcome llm = invokeLlm(activeProvider, fw, lvl, workingCode, previousErrors);
                    if (llm != null && llm.code() != null && !llm.code().isBlank()) {
                        CodeValidationService.ValidationReport report = validationService.validate(fw, safeInitial, llm.code());
                        if (report.valid()) {
                            changes.addAll(llm.changes());
                            renamed.addAll(llm.renamedSymbols());
                            extracted.addAll(llm.extractedComponents());
                            return new OptimizationResult(
                                    fw, lvl, true, activeProvider.getProviderId(), true, false,
                                    true, List.of(), report.warnings(),
                                    dedup(changes), renamed, dedup(extracted),
                                    safeInitial, llm.code()
                            );
                        }
                        previousErrors = String.join("; ", report.errors());
                    }
                } catch (Exception ex) {
                    previousErrors = "LLM provider error: " + ex.getMessage();
                    break;
                }
            }

            // LLM output failed validation -> safe fallback to validated local pass or initial code
            List<String> errs = previousErrors == null ? List.of("LLM output did not pass validation.") : List.of(previousErrors);
            changes.add("Da khoi phuc ban toi uu an toan do ket qua LLM khong vuot qua kiem tra.");
            return new OptimizationResult(
                    fw, lvl, true, activeProvider.getProviderId(), false, true,
                    localReport.valid(), errs, localReport.warnings(),
                    dedup(changes), renamed, dedup(extracted),
                    safeInitial, workingCode
            );
        }

        return new OptimizationResult(
                fw, lvl, true, "rule-based-local", false, !localReport.valid(),
                localReport.valid(), localReport.errors(), localReport.warnings(),
                dedup(changes), renamed, dedup(extracted),
                safeInitial, workingCode
        );
    }

    private AiProvider resolveConfiguredProvider(String requestedProvider) {
        if (providerRegistry == null) return null;
        try {
            AiProvider provider = providerRegistry.getProvider(requestedProvider);
            return provider != null && provider.isConfigured() ? provider : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private LlmOutcome invokeLlm(AiProvider provider, String framework, String level, String code, String previousError) throws Exception {
        List<AiMessage> messages = List.of(
                AiMessage.system(AiOptimizationPromptTemplates.systemPrompt(framework, level)),
                AiMessage.user(AiOptimizationPromptTemplates.userPrompt(framework, level, code, previousError))
        );
        AiProvider.ProviderCompletion completion = provider.complete(messages, null, 0.15);
        if (completion == null || completion.content() == null) return null;

        String raw = stripCodeFences(completion.content().trim());
        JsonNode json = objectMapper.readTree(raw);
        String optimizedCode = json.path("optimizedCode").asText(null);
        List<String> changes = new ArrayList<>();
        if (json.has("changes") && json.get("changes").isArray()) {
            json.get("changes").forEach(n -> changes.add(n.asText()));
        }
        List<RenamedSymbol> renamed = new ArrayList<>();
        if (json.has("renamedSymbols") && json.get("renamedSymbols").isArray()) {
            json.get("renamedSymbols").forEach(n -> {
                String from = n.path("from").asText("");
                String to = n.path("to").asText("");
                if (!from.isBlank() && !to.isBlank()) renamed.add(new RenamedSymbol(from, to));
            });
        }
        List<String> extracted = new ArrayList<>();
        if (json.has("extractedComponents") && json.get("extractedComponents").isArray()) {
            json.get("extractedComponents").forEach(n -> extracted.add(n.asText()));
        }
        return new LlmOutcome(optimizedCode, changes, renamed, extracted);
    }

    private LocalPassResult runLocalOptimizationPass(String framework, String level, String code) {
        List<String> changes = new ArrayList<>();
        List<RenamedSymbol> renamed = new ArrayList<>();
        List<String> extracted = new ArrayList<>();
        String result = code;

        // 1. Normalize line endings and trim trailing whitespace
        String normalized = result.replace("\r\n", "\n").replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{3,}", "\n\n").trim() + "\n";
        if (!normalized.equals(result)) {
            result = normalized;
            changes.add("Chuan hoa dinh dang dong va loai bo khoang trang thua.");
        }

        if ("CSS".equals(framework)) {
            String dedupedCss = deduplicateCssDeclarations(result, changes);
            result = dedupedCss;
        } else if ("REACT".equals(framework)) {
            Matcher m = GENERIC_COMP_PATTERN.matcher(result);
            if (m.find()) {
                String oldName = m.group(1);
                String newName = "DesignScreen";
                result = result.replace("export default function " + oldName + "(", "export default function " + newName + "(");
                renamed.add(new RenamedSymbol(oldName, newName));
                changes.add("Chuan hoa ten component mac dinh " + oldName + " -> " + newName + " theo PascalCase.");
            }
            if (!"BASIC".equals(level)) {
                String semantic = upgradeSemanticLandmarks(result, changes);
                result = semantic;
            }
        } else if ("HTML".equals(framework)) {
            if (!"BASIC".equals(level)) {
                result = upgradeSemanticLandmarks(result, changes);
            }
        } else if ("REACT_NATIVE".equals(framework)) {
            // Detect already-extracted local component imports for reporting
            Matcher compImport = Pattern.compile("import\\s+(\\w+)\\s+from\\s+'\\.\\./components/\\w+'").matcher(result);
            while (compImport.find()) {
                extracted.add(compImport.group(1));
            }
            if (!extracted.isEmpty()) {
                changes.add("Tai su dung " + extracted.size() + " component React Native tu thu muc src/components/.");
            }
            if (!result.contains("StyleSheet.create")) {
                changes.add("Kiem tra cau truc StyleSheet React Native.");
            }
        }

        if (changes.isEmpty()) {
            changes.add("Ma nguon da dat chuan dat ten va dinh dang co ban o muc " + level + ".");
        }
        return new LocalPassResult(result, changes, renamed, extracted);
    }

    private String deduplicateCssDeclarations(String css, List<String> changes) {
        Matcher m = CSS_RULE_PATTERN.matcher(css);
        StringBuffer sb = new StringBuffer();
        int removedDuplicates = 0;
        while (m.find()) {
            String selector = m.group(1);
            String body = m.group(2);
            if (selector.trim().startsWith("@media") || body.contains("{")) {
                m.appendReplacement(sb, Matcher.quoteReplacement(m.group(0)));
                continue;
            }
            Map<String, String> decls = new LinkedHashMap<>();
            int originalCount = 0;
            for (String rawDecl : body.split(";")) {
                String trimmed = rawDecl.trim();
                if (trimmed.isEmpty()) continue;
                int colon = trimmed.indexOf(':');
                if (colon <= 0) continue;
                originalCount++;
                String prop = trimmed.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String val = trimmed.substring(colon + 1).trim();
                decls.put(prop, val);
            }
            if (decls.size() < originalCount) {
                removedDuplicates += (originalCount - decls.size());
                StringBuilder rebuilt = new StringBuilder(selector).append("{\n");
                for (Map.Entry<String, String> entry : decls.entrySet()) {
                    rebuilt.append("  ").append(entry.getKey()).append(": ").append(entry.getValue()).append(";\n");
                }
                rebuilt.append("}");
                m.appendReplacement(sb, Matcher.quoteReplacement(rebuilt.toString()));
            } else {
                m.appendReplacement(sb, Matcher.quoteReplacement(m.group(0)));
            }
        }
        m.appendTail(sb);
        if (removedDuplicates > 0) {
            changes.add("Loai bo " + removedDuplicates + " thuoc tinh CSS trung lap ma van bao toan bo cuc goc.");
        }
        return sb.toString();
    }

    private String upgradeSemanticLandmarks(String markup, List<String> changes) {
        // Safely add semantic ARIA roles to named header/nav/footer landmarks without breaking tag-based CSS
        int annotated = 0;
        String updated = markup;
        String[][] landmarks = {
                {"header", "banner"},
                {"navbar", "navigation"},
                {"footer", "contentinfo"}
        };
        for (String[] pair : landmarks) {
            Pattern p = Pattern.compile("(data-figma-name=\\{?[\"'][^\"']*" + pair[0] + "[^\"']*[\"']\\}?)(?![^>]*role=)", Pattern.CASE_INSENSITIVE);
            Matcher m = p.matcher(updated);
            if (m.find()) {
                updated = m.replaceAll("$1 role=\"" + pair[1] + "\"");
                annotated++;
            }
        }
        if (annotated > 0) {
            changes.add("Bo sung ngu nghia truy cap (ARIA landmark roles) cho cac khoi header/nav/footer.");
        }
        return updated;
    }

    private String stripCodeFences(String raw) {
        if (raw.startsWith("```")) {
            int firstNewline = raw.indexOf('\n');
            int lastFence = raw.lastIndexOf("```");
            if (firstNewline > 0 && lastFence > firstNewline) {
                return raw.substring(firstNewline + 1, lastFence).trim();
            }
        }
        return raw;
    }

    private String normalizeFramework(String fw) {
        if (fw == null || fw.isBlank()) return "REACT";
        String upper = fw.trim().toUpperCase(Locale.ROOT);
        if ("RN".equals(upper) || "REACT-NATIVE".equals(upper)) return "REACT_NATIVE";
        return upper;
    }

    private String normalizeLevel(String level) {
        if (level == null || level.isBlank()) return "STANDARD";
        String upper = level.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "BASIC", "STANDARD", "ADVANCED" -> upper;
            default -> "STANDARD";
        };
    }

    private List<String> dedup(List<String> list) {
        return new ArrayList<>(new LinkedHashSet<>(list));
    }

    private record LocalPassResult(String code, List<String> changes, List<RenamedSymbol> renamedSymbols, List<String> extractedComponents) {
    }

    private record LlmOutcome(String code, List<String> changes, List<RenamedSymbol> renamedSymbols, List<String> extractedComponents) {
    }
}
