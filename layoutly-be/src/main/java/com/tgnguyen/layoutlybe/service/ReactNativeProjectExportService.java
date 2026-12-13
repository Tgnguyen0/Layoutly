package com.tgnguyen.layoutlybe.service;

import com.tgnguyen.layoutlybe.model.ir.DesignNode;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Packages a complete, runnable Expo + React Native (TypeScript) project as a ZIP archive.
 */
@Service
public class ReactNativeProjectExportService {

    private final ReactNativeGeneratorService generator;

    public ReactNativeProjectExportService(ReactNativeGeneratorService generator) {
        this.generator = generator;
    }

    public byte[] export(DesignNode root, AssetExportService.AssetBundle assets) {
        Map<String, String> assetUrls = assets == null ? Map.of() : assets.cssUrlByNodeId();
        ReactNativeGeneratorService.GeneratedProject project = generator.generateProject(root, assetUrls);

        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {

            writeText(zos, "package.json", packageJson());
            writeText(zos, "app.json", appJson(root == null ? "LayoutlyMobile" : root.getName()));
            writeText(zos, "tsconfig.json", tsConfigJson());
            writeText(zos, "babel.config.js", babelConfigJs());
            writeText(zos, "App.tsx", appTsx(project.screens()));
            writeText(zos, "src/styles/theme.ts", project.themeSource());

            for (ReactNativeGeneratorService.GeneratedComponent comp : project.components()) {
                writeText(zos, "src/components/" + comp.fileName(), comp.source());
            }

            for (ReactNativeGeneratorService.GeneratedScreen screen : project.screens()) {
                writeText(zos, "src/screens/" + screen.fileName(), screen.source());
            }

            if (assets != null && assets.zipAssetByPath() != null) {
                for (Map.Entry<String, byte[]> entry : assets.zipAssetByPath().entrySet()) {
                    String path = entry.getKey().startsWith("assets/")
                            ? "src/" + entry.getKey()
                            : "src/assets/" + entry.getKey();
                    writeBytes(zos, path, entry.getValue());
                }
            }

            writeText(zos, "README.md", readmeMd(project.screens()));
            zos.finish();
            return baos.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Khong the dong goi du an React Native ZIP: " + e.getMessage(), e);
        }
    }

    private String appTsx(List<ReactNativeGeneratorService.GeneratedScreen> screens) {
        if (screens.isEmpty()) {
            return "import React from 'react';\nimport { SafeAreaView, Text } from 'react-native';\n\n"
                    + "export default function App() {\n  return <SafeAreaView><Text>Empty Layoutly App</Text></SafeAreaView>;\n}\n";
        }
        if (screens.size() == 1) {
            ReactNativeGeneratorService.GeneratedScreen only = screens.get(0);
            return "import React from 'react';\n"
                    + "import { StatusBar } from 'expo-status-bar';\n"
                    + "import " + only.componentName() + " from './src/screens/" + only.componentName() + "';\n\n"
                    + "export default function App() {\n"
                    + "  return (\n"
                    + "    <>\n"
                    + "      <StatusBar style=\"auto\" />\n"
                    + "      <" + only.componentName() + " />\n"
                    + "    </>\n"
                    + "  );\n"
                    + "}\n";
        }
        StringBuilder out = new StringBuilder();
        out.append("import React from 'react';\n");
        out.append("import { StatusBar } from 'expo-status-bar';\n");
        out.append("import { NavigationContainer } from '@react-navigation/native';\n");
        out.append("import { createNativeStackNavigator } from '@react-navigation/native-stack';\n");
        for (ReactNativeGeneratorService.GeneratedScreen screen : screens) {
            out.append("import ").append(screen.componentName())
                    .append(" from './src/screens/").append(screen.componentName()).append("';\n");
        }
        out.append("\nconst Stack = createNativeStackNavigator();\n\n");
        out.append("export default function App() {\n");
        out.append("  return (\n");
        out.append("    <NavigationContainer>\n");
        out.append("      <StatusBar style=\"auto\" />\n");
        out.append("      <Stack.Navigator initialRouteName=\"").append(screens.get(0).routeName()).append("\" screenOptions={{ headerShown: false }}>\n");
        for (ReactNativeGeneratorService.GeneratedScreen screen : screens) {
            out.append("        <Stack.Screen name=\"").append(screen.routeName())
                    .append("\" component={").append(screen.componentName()).append("} />\n");
        }
        out.append("      </Stack.Navigator>\n");
        out.append("    </NavigationContainer>\n");
        out.append("  );\n");
        out.append("}\n");
        return out.toString();
    }

    private String packageJson() {
        return """
                {
                  "name": "layoutly-mobile-app",
                  "version": "1.0.0",
                  "main": "node_modules/expo/AppEntry.js",
                  "scripts": {
                    "start": "expo start",
                    "android": "expo start --android",
                    "ios": "expo start --ios",
                    "web": "expo start --web"
                  },
                  "dependencies": {
                    "@react-navigation/native": "^6.1.18",
                    "@react-navigation/native-stack": "^6.11.0",
                    "expo": "~51.0.28",
                    "expo-status-bar": "~1.12.1",
                    "react": "18.2.0",
                    "react-native": "0.74.5",
                    "react-native-safe-area-context": "4.10.5",
                    "react-native-screens": "3.31.1"
                  },
                  "devDependencies": {
                    "@babel/core": "^7.24.0",
                    "@types/react": "~18.2.45",
                    "typescript": "~5.3.3"
                  },
                  "private": true
                }
                """;
    }

    private String appJson(String name) {
        String safe = (name == null || name.isBlank() ? "LayoutlyMobile" : name).replace("\"", "");
        return "{\n"
                + "  \"expo\": {\n"
                + "    \"name\": \"" + safe + "\",\n"
                + "    \"slug\": \"layoutly-mobile-app\",\n"
                + "    \"version\": \"1.0.0\",\n"
                + "    \"orientation\": \"portrait\",\n"
                + "    \"userInterfaceStyle\": \"light\"\n"
                + "  }\n"
                + "}\n";
    }

    private String tsConfigJson() {
        return "{\n  \"extends\": \"expo/tsconfig.base\",\n  \"compilerOptions\": {\n    \"strict\": true\n  }\n}\n";
    }

    private String babelConfigJs() {
        return "module.exports = function (api) {\n  api.cache(true);\n  return {\n    presets: ['babel-preset-expo'],\n  };\n};\n";
    }

    private String readmeMd(List<ReactNativeGeneratorService.GeneratedScreen> screens) {
        StringBuilder sb = new StringBuilder("# Layoutly React Native / Expo Export\n\n");
        sb.append("## Run locally\n\n```bash\nnpm install\nnpx expo start\n```\n\n");
        sb.append("## Generated Screens\n\n");
        for (ReactNativeGeneratorService.GeneratedScreen s : screens) {
            sb.append("- `src/screens/").append(s.fileName()).append("` (").append(s.routeName()).append(")\n");
        }
        return sb.toString();
    }

    private void writeText(ZipOutputStream zos, String path, String content) throws IOException {
        writeBytes(zos, path, content.getBytes(StandardCharsets.UTF_8));
    }

    private void writeBytes(ZipOutputStream zos, String path, byte[] bytes) throws IOException {
        zos.putNextEntry(new ZipEntry(path));
        zos.write(bytes);
        zos.closeEntry();
    }
}
