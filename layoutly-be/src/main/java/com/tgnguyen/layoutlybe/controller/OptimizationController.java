package com.tgnguyen.layoutlybe.controller;

import com.tgnguyen.layoutlybe.model.ir.DesignNode;
import com.tgnguyen.layoutlybe.model.snapshot.FigmaSnapshot;
import com.tgnguyen.layoutlybe.model.snapshot.ImportSource;
import com.tgnguyen.layoutlybe.service.*;
import com.tgnguyen.layoutlybe.service.ai.AiCodeOptimizationService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Locale;

@RestController
@RequestMapping("/api/snapshots/{snapshotId}")
public class OptimizationController {

    private final FigmaSnapshotService snapshotService;
    private final HtmlGeneratorService htmlGeneratorService;
    private final CssGeneratorService cssGeneratorService;
    private final ReactGeneratorService reactGeneratorService;
    private final ReactNativeGeneratorService reactNativeGeneratorService;
    private final AiCodeOptimizationService optimizationService;

    public OptimizationController(FigmaSnapshotService snapshotService,
                                  HtmlGeneratorService htmlGeneratorService,
                                  CssGeneratorService cssGeneratorService,
                                  ReactGeneratorService reactGeneratorService,
                                  ReactNativeGeneratorService reactNativeGeneratorService,
                                  AiCodeOptimizationService optimizationService) {
        this.snapshotService = snapshotService;
        this.htmlGeneratorService = htmlGeneratorService;
        this.cssGeneratorService = cssGeneratorService;
        this.reactGeneratorService = reactGeneratorService;
        this.reactNativeGeneratorService = reactNativeGeneratorService;
        this.optimizationService = optimizationService;
    }

    @PostMapping(value = "/optimize", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public AiCodeOptimizationService.OptimizationResult optimize(
            @PathVariable String snapshotId,
            @RequestBody(required = false) AiCodeOptimizationService.OptimizationRequest request) {
        String framework = request == null || request.framework() == null ? "REACT" : request.framework().toUpperCase(Locale.ROOT);
        String level = request == null || request.level() == null ? "STANDARD" : request.level().toUpperCase(Locale.ROOT);
        boolean enabled = request == null || request.enabled();
        String nodeId = request == null ? null : request.nodeId();
        String provider = request == null ? null : request.provider();

        FigmaSnapshot snapshot = snapshotService.requireSnapshot(snapshotId);
        DesignNode target = resolveCodeRoot(snapshot, nodeId);

        String initialCode = switch (framework) {
            case "HTML" -> htmlGeneratorService.generate(target);
            case "CSS" -> cssGeneratorService.generate(target, snapshotService.getLocalAssetUrls(snapshotId));
            case "REACT_NATIVE", "RN", "REACT-NATIVE" ->
                    reactNativeGeneratorService.generate(target, snapshotService.getLocalAssetUrls(snapshotId));
            default -> reactGeneratorService.generate(target);
        };

        return optimizationService.optimize(framework, level, enabled, provider, initialCode);
    }

    private DesignNode resolveCodeRoot(FigmaSnapshot snapshot, String nodeId) {
        DesignNode root = snapshot.getDesignIr();
        if (snapshot.getSource() == ImportSource.FIGMA_REST && snapshot.getRootNodeId() != null) {
            DesignNode found = findNode(root, snapshot.getRootNodeId());
            if (found != null) root = found;
        }
        if (nodeId != null && !nodeId.isBlank()) {
            DesignNode requested = findNode(root, nodeId);
            if (requested != null) root = requested;
        }
        if (root != null && ("DOCUMENT".equals(root.getType()) || "CANVAS".equals(root.getType()))) {
            return DesignRootSelector.preview(root, 1440);
        }
        return root;
    }

    private DesignNode findNode(DesignNode node, String id) {
        if (node == null || id == null) return null;
        if (id.equals(node.getId())) return node;
        List<DesignNode> children = node.getChildren();
        if (children != null) {
            for (DesignNode child : children) {
                DesignNode found = findNode(child, id);
                if (found != null) return found;
            }
        }
        return null;
    }
}
