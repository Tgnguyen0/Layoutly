package com.tgnguyen.layoutlybe.controller;

import com.tgnguyen.layoutlybe.dto.BridgeImportResponse;
import com.tgnguyen.layoutlybe.service.BridgeImportService;
import com.tgnguyen.layoutlybe.service.BridgeSessionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/bridge")
public class BridgeController {
    @Autowired(required = false)
    private com.tgnguyen.layoutlybe.service.SavedProjectService savedProjects;
    @Autowired(required = false)
    private com.tgnguyen.layoutlybe.service.FigmaSnapshotService snapshots;
    @Autowired(required = false)
    private com.tgnguyen.layoutlybe.service.AccountService accounts;
    private final BridgeImportService bridgeImportService;
    private final BridgeSessionService sessionService;

    @Autowired
    public BridgeController(BridgeImportService bridgeImportService, BridgeSessionService sessionService) {
        this.bridgeImportService = bridgeImportService;
        this.sessionService = sessionService;
    }

    public BridgeController(BridgeImportService bridgeImportService) {
        this(bridgeImportService, new BridgeSessionService());
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return Map.of("status", "READY", "tokenRequired", true, "pairingRequired", true, "sessionPairing", true);
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public BridgeImportResponse importFromPlugin(
            @RequestPart("metadata") MultipartFile metadata,
            @RequestPart("designJson") MultipartFile designJson,
            @RequestPart(value = "referenceImage", required = false) MultipartFile referenceImage,
            @RequestPart(value = "assets", required = false) List<MultipartFile> assets,
            @RequestHeader(value = "X-Layoutly-Bridge-Token", required = false) String bridgeToken,
            @RequestParam(value = "sessionCode", required = false) String sessionCode) {
        boolean paired = sessionCode != null && !sessionCode.isBlank();
        if (paired) sessionService.requireOwned(sessionCode, com.tgnguyen.layoutlybe.security.CurrentUser.id());
        BridgeImportResponse result = bridgeImportService.importSnapshot(metadata, designJson, referenceImage, assets);
        if (paired) sessionService.attachSnapshot(sessionCode, result.snapshotId());
        if (savedProjects != null && snapshots != null) {
            var ownerId = com.tgnguyen.layoutlybe.security.CurrentUser.id();
            if (ownerId != null) {
                savedProjects.registerSnapshot(ownerId, snapshots.requireSnapshot(result.snapshotId()));
            }
        }
        if (accounts != null && bridgeToken != null && !bridgeToken.isBlank()) {
            accounts.bindBridge(bridgeToken, result.snapshotId());
        }
        return result;
    }

    @PostMapping("/sessions")
    public BridgeSessionService.SessionView createSession() {
        return sessionService.create(com.tgnguyen.layoutlybe.security.CurrentUser.id());
    }

    @GetMapping("/sessions/{code}")
    public BridgeSessionService.SessionView getSession(@PathVariable String code) {
        return sessionService.get(code, com.tgnguyen.layoutlybe.security.CurrentUser.id());
    }

    @PostMapping(value = "/sessions/{code}/sync", consumes = MediaType.APPLICATION_JSON_VALUE)
    public BridgeSessionService.SessionView requestSync(@PathVariable String code,
                                                        @RequestBody(required = false) Map<String, String> body) {
        return sessionService.requestSync(code, body == null ? null : body.get("scope"),
                com.tgnguyen.layoutlybe.security.CurrentUser.id());
    }

    @GetMapping("/sessions/{code}/poll")
    public Map<String, Object> poll(@PathVariable String code) {
        BridgeSessionService.Command command = sessionService.poll(code);
        Map<String, Object> result = new HashMap<>();
        result.put("command", command);
        return result;
    }
}
