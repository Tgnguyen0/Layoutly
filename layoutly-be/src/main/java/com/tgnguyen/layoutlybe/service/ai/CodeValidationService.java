package com.tgnguyen.layoutlybe.service.ai;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validates generated or AI-optimized code before accepting it.
 * Prevents broken syntax, invalid React Native web tags, or visual fidelity regressions.
 */
@Service
public class CodeValidationService {

    private static final Pattern RN_FORBIDDEN_HTML = Pattern.compile("<(div|span|p|section|main|header|footer|h[1-6]|a|img)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern RN_FORBIDDEN_PROPS = Pattern.compile("\\b(className|box-shadow|display:\\s*['\"]?grid)\\b");
    private static final Pattern FIGMA_NODE_CLASS = Pattern.compile("figma-node-[a-zA-Z0-9_-]+");

    public record ValidationReport(boolean valid, List<String> errors, List<String> warnings) {
    }

    public ValidationReport validate(String framework, String initialCode, String candidateCode) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        if (candidateCode == null || candidateCode.isBlank()) {
            errors.add("Optimized code is empty.");
            return new ValidationReport(false, errors, warnings);
        }

        String fw = framework == null ? "REACT" : framework.toUpperCase(Locale.ROOT);

        // 1. Balanced delimiters check for JS/JSX/TSX/CSS
        if (!"HTML".equals(fw)) {
            checkBalanced(candidateCode, '{', '}', "curly braces {}", errors);
            checkBalanced(candidateCode, '(', ')', "parentheses ()", errors);
            checkBalanced(candidateCode, '[', ']', "square brackets []", errors);
        }

        // 2. Framework-specific rules
        switch (fw) {
            case "REACT" -> {
                if (!candidateCode.contains("export default") && !candidateCode.contains("export function")) {
                    errors.add("React output must export a component.");
                }
                if (!candidateCode.contains("return")) {
                    errors.add("React component is missing a return statement.");
                }
                checkFigmaBindingsPreserved(initialCode, candidateCode, errors, warnings);
            }
            case "REACT_NATIVE" -> {
                if (!candidateCode.contains("react-native")) {
                    errors.add("React Native output must import from 'react-native'.");
                }
                if (!candidateCode.contains("StyleSheet.create")) {
                    warnings.add("React Native output does not use StyleSheet.create.");
                }
                if (RN_FORBIDDEN_HTML.matcher(candidateCode).find()) {
                    errors.add("React Native output contains invalid HTML tags (div/span/p/etc.).");
                }
                if (RN_FORBIDDEN_PROPS.matcher(candidateCode).find()) {
                    errors.add("React Native output contains unsupported web props or CSS (className/box-shadow/grid).");
                }
            }
            case "HTML" -> {
                String lower = candidateCode.toLowerCase(Locale.ROOT);
                if (initialCode != null && initialCode.toLowerCase(Locale.ROOT).contains("<html") && !lower.contains("<html")) {
                    errors.add("HTML document root <html> was removed during optimization.");
                }
                checkFigmaBindingsPreserved(initialCode, candidateCode, errors, warnings);
            }
            case "CSS" -> {
                checkFigmaBindingsPreserved(initialCode, candidateCode, errors, warnings);
            }
            default -> {
            }
        }

        return new ValidationReport(errors.isEmpty(), errors, warnings);
    }

    private void checkFigmaBindingsPreserved(String initialCode, String candidateCode, List<String> errors, List<String> warnings) {
        if (initialCode == null || initialCode.isBlank()) return;
        List<String> initialNodes = extractNodeTokens(initialCode);
        if (initialNodes.isEmpty()) return;

        int kept = 0;
        for (String token : initialNodes) {
            if (candidateCode.contains(token)) kept++;
        }
        double ratio = (double) kept / initialNodes.size();
        if (ratio < 0.85) {
            errors.add(String.format(Locale.ROOT,
                    "Visual fidelity guard: only %.0f%% of figma-node selectors/bindings were preserved (minimum 85%%).",
                    ratio * 100.0));
        } else if (ratio < 1.0) {
            warnings.add(String.format(Locale.ROOT,
                    "%.0f%% of figma-node bindings preserved after optimization.", ratio * 100.0));
        }
    }

    private List<String> extractNodeTokens(String code) {
        List<String> tokens = new ArrayList<>();
        Matcher m = FIGMA_NODE_CLASS.matcher(code);
        while (m.find()) {
            String t = m.group();
            if (!tokens.contains(t)) tokens.add(t);
            if (tokens.size() >= 60) break;
        }
        return tokens;
    }

    private void checkBalanced(String code, char open, char close, String label, List<String> errors) {
        int depth = 0;
        boolean inSingle = false;
        boolean inDouble = false;
        boolean inTemplate = false;
        boolean escaped = false;

        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\' && (inSingle || inDouble || inTemplate)) {
                escaped = true;
                continue;
            }
            if (!inDouble && !inTemplate && c == '\'') {
                inSingle = !inSingle;
                continue;
            }
            if (!inSingle && !inTemplate && c == '"') {
                inDouble = !inDouble;
                continue;
            }
            if (!inSingle && !inDouble && c == '`') {
                inTemplate = !inTemplate;
                continue;
            }
            if (inSingle || inDouble || inTemplate) continue;

            if (c == open) depth++;
            else if (c == close) {
                depth--;
                if (depth < 0) {
                    errors.add("Unbalanced " + label + ": unexpected closing '" + close + "'.");
                    return;
                }
            }
        }
        if (depth != 0) {
            errors.add("Unbalanced " + label + ": missing " + depth + " closing '" + close + "'.");
        }
    }
}
