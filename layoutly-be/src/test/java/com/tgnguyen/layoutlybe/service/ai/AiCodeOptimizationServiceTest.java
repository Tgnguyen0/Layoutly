package com.tgnguyen.layoutlybe.service.ai;

import com.tgnguyen.layoutlybe.model.ai.AiMessage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

class AiCodeOptimizationServiceTest {

    private final CodeValidationService validator = new CodeValidationService();

    @Test
    void returnsOriginalCodeUnchangedWhenOptimizationIsDisabled() {
        AiCodeOptimizationService service = new AiCodeOptimizationService(null, validator);
        String initial = "export default function Frame1() { return <div className=\"figma-node-1\" /> }\n";

        var result = service.optimize("REACT", "STANDARD", false, null, initial);

        assertThat(result.enabled()).isFalse();
        assertThat(result.optimizedCode()).isEqualTo(initial);
        assertThat(result.validationPassed()).isTrue();
    }

    @Test
    void deduplicatesCssAndPreservesSelectorsInLocalMode() {
        AiCodeOptimizationService service = new AiCodeOptimizationService(null, validator);
        String css = ".figma-node-1 {\n  color: #111;\n  padding: 8px;\n  color: #222;\n}\n";

        var result = service.optimize("CSS", "STANDARD", true, null, css);

        assertThat(result.validationPassed()).isTrue();
        assertThat(result.optimizedCode()).contains("color: #222;").doesNotContain("color: #111;");
        assertThat(result.changes()).anyMatch(c -> c.contains("trung lap"));
    }

    @Test
    void rejectsInvalidReactNativeOutputAndRollsBackSafely() {
        AiProvider brokenLlm = new StubProvider("{\"optimizedCode\":\"export default function Broken() { return <div className=\\\"x\\\">hi</div>; }\",\"changes\":[\"broke RN\"]}");
        AiProviderRegistry registry = new AiProviderRegistry(List.of(brokenLlm), "stub");
        AiCodeOptimizationService service = new AiCodeOptimizationService(registry, validator);

        String validRn = "import React from 'react';\nimport { SafeAreaView, StyleSheet, Text } from 'react-native';\n"
                + "export default function HomeScreen() { return <SafeAreaView style={styles.container}><Text>Hi</Text></SafeAreaView>; }\n"
                + "const styles = StyleSheet.create({ container: { flex: 1 } });\n";

        var result = service.optimize("REACT_NATIVE", "ADVANCED", true, "stub", validRn);

        assertThat(result.fallbackUsed()).isTrue();
        assertThat(result.usedLlm()).isFalse();
        assertThat(result.optimizedCode()).contains("SafeAreaView").doesNotContain("<div");
        assertThat(result.validationErrors()).isNotEmpty();
    }

    private static final class StubProvider implements AiProvider {
        private final String response;
        StubProvider(String response) { this.response = response; }
        @Override public String getProviderId() { return "stub"; }
        @Override public String getProviderDisplayName() { return "Stub"; }
        @Override public boolean isConfigured() { return true; }
        @Override public String getModelName() { return "stub-1"; }
        @Override public List<ModelOption> getAvailableModels() { return List.of(); }
        @Override public boolean supportsToolCalling(String model) { return false; }
        @Override public ProviderCompletion complete(List<AiMessage> messages, Object toolDefinitions, double temperature, String model) {
            return new ProviderCompletion(response, List.of(), 10, 10, "stop");
        }
        @Override public void stream(List<AiMessage> messages, Object toolDefinitions, double temperature, Consumer<String> chunkConsumer, String model) {}
    }
}
