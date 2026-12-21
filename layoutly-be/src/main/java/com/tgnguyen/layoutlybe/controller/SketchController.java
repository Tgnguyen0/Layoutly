package com.tgnguyen.layoutlybe.controller;

import com.tgnguyen.layoutlybe.dto.SnapshotResponse;
import com.tgnguyen.layoutlybe.model.snapshot.FigmaSnapshot;
import com.tgnguyen.layoutlybe.security.CurrentUser;
import com.tgnguyen.layoutlybe.service.DesignStructureService;
import com.tgnguyen.layoutlybe.service.SavedProjectService;
import com.tgnguyen.layoutlybe.service.SketchImportService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/sketch")
public class SketchController {
    private final SketchImportService importService;
    private final DesignStructureService structureService;
    private final SavedProjectService savedProjects;

    public SketchController(SketchImportService importService, DesignStructureService structureService,
                            SavedProjectService savedProjects) {
        this.importService = importService;
        this.structureService = structureService;
        this.savedProjects = savedProjects;
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SnapshotResponse importSketch(@RequestPart("file") MultipartFile file) {
        FigmaSnapshot snapshot = importService.importFile(file);
        savedProjects.registerSnapshot(CurrentUser.id(), snapshot);
        return SnapshotResponse.from(snapshot, structureService.analyze(snapshot.getDesignIr()));
    }
}
