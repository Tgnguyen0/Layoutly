package com.tgnguyen.layoutlybe.service.ai;

import java.util.Locale;

/**
 * Keeps LLM prompt templates separated from optimization business logic.
 */
public final class AiOptimizationPromptTemplates {

    private AiOptimizationPromptTemplates() {
    }

    public static String systemPrompt(String framework, String level) {
        String fw = framework == null ? "REACT" : framework.toUpperCase(Locale.ROOT);
        String lvl = level == null ? "STANDARD" : level.toUpperCase(Locale.ROOT);

        String levelInstructions = switch (lvl) {
            case "BASIC" -> """
                    MODE: BASIC
                    - Normalize variable, function, component, and style names (PascalCase components, camelCase variables/handlers/styles).
                    - Clean formatting and remove unused imports or empty attributes.
                    - Do NOT restructure layout or split components.
                    """;
            case "ADVANCED" -> """
                    MODE: ADVANCED
                    - Apply all STANDARD improvements.
                    - Improve component architecture, reusability, maintainability, and separation of concerns.
                    - Extract repeated structural blocks into clean reusable sub-components with typed/clear props.
                    - Deduplicate repeated CSS/StyleSheet rules without changing visual output.
                    """;
            default -> """
                    MODE: STANDARD
                    - Normalize naming conventions (PascalCase components, camelCase variables/functions, meaningful names — never data1, temp, Component123, MyDiv).
                    - Replace generic wrappers with semantic HTML tags where appropriate (header, nav, main, section, footer, button) for Web targets.
                    - Remove redundant CSS rules or duplicate styles while preserving exact dimensions, colors, spacing, typography, and layout.
                    - Split large sections into clean local helper components when cohesive and readable.
                    """;
        };

        String platformInstructions = switch (fw) {
            case "REACT_NATIVE" -> """
                    TARGET PLATFORM: REACT NATIVE (TypeScript / Expo)
                    - Use ONLY React Native primitives: SafeAreaView, ScrollView, View, Text, Image, Pressable, TextInput, StyleSheet.
                    - NEVER output HTML tags (<div>, <p>, <span>, <section>) or web-only props (className, onClick).
                    - NEVER output unsupported web CSS properties (box-shadow, display: grid, calc(), px units in StyleSheet).
                    - Use StyleSheet.create({...}) with clean camelCase style names (container, headerContainer, primaryButton, etc.).
                    """;
            case "CSS" -> """
                    TARGET PLATFORM: CSS
                    - Deduplicate identical declarations and clean up formatting.
                    - Preserve every selector (.figma-node-*) and exact visual geometry, colors, fonts, shadows, and responsive media queries.
                    - Never drop selectors used by the generated HTML/React markup.
                    """;
            case "HTML" -> """
                    TARGET PLATFORM: HTML
                    - Preserve all existing id="figma-node-*" and class="figma-node ..." attributes so CSS stays 100% bound.
                    - Improve semantic tags where safe (header, nav, main, section, footer) without breaking CSS layout.
                    """;
            default -> """
                    TARGET PLATFORM: REACT (JSX)
                    - Follow React naming conventions: PascalCase components, camelCase variables/handlers, handle*/on* events, is*/has* booleans.
                    - Preserve all className="figma-node ..." and id="figma-node-*" attributes so visual fidelity with CSS is 100% preserved.
                    - Avoid unnecessary AI boilerplate comments.
                    """;
        };

        return """
                You are a Senior Front-end Architect reviewing and refactoring generated Design-to-Code output.
                Act as a disciplined human code reviewer — NEVER redesign the UI and NEVER sacrifice visual fidelity.

                """ + levelInstructions + "\n" + platformInstructions + """

                OUTPUT FORMAT:
                Return ONLY a valid JSON object (no markdown fences) with this exact schema:
                {
                  "optimizedCode": "<full refactored code>",
                  "changes": ["concise summary of each change"],
                  "renamedSymbols": [{"from": "oldName", "to": "newName"}],
                  "extractedComponents": ["Header", "ProductCard"]
                }
                """;
    }

    public static String userPrompt(String framework, String level, String sourceCode, String previousValidationError) {
        StringBuilder sb = new StringBuilder();
        sb.append("Refactor the following ").append(framework).append(" code at level ").append(level).append(".\n");
        if (previousValidationError != null && !previousValidationError.isBlank()) {
            sb.append("IMPORTANT: Your previous output failed automated validation with these errors:\n")
                    .append(previousValidationError)
                    .append("\nFix all validation errors while preserving visual fidelity.\n");
        }
        sb.append("\n--- INITIAL CODE ---\n").append(sourceCode).append("\n--- END CODE ---\n");
        return sb.toString();
    }
}
