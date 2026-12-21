package com.tgnguyen.layoutlybe.service;

import com.tgnguyen.layoutlybe.model.ir.DesignNode;
import com.tgnguyen.layoutlybe.model.snapshot.FigmaSnapshot;
import com.tgnguyen.layoutlybe.model.snapshot.ImportSource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;

@Service
public class SketchImportService {
    private final FigmaParserService parserService;
    private final FigmaSnapshotService snapshotService;
    private final SketchConverter converter = new SketchConverter();

    public SketchImportService(FigmaParserService parserService, FigmaSnapshotService snapshotService) {
        this.parserService = parserService;
        this.snapshotService = snapshotService;
    }

    public FigmaSnapshot importFile(MultipartFile file) {
        String original = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        if (file.isEmpty() || !original.toLowerCase(Locale.ROOT).endsWith(".sketch")) {
            throw new IllegalArgumentException("Hay chon mot file .sketch.");
        }
        String name = original.substring(0, original.length() - ".sketch".length());
        try (InputStream input = file.getInputStream()) {
            SketchConverter.Result result = converter.convert(input, name.isBlank() ? "Sketch design" : name);
            DesignNode designIr = parserService.parseDesignTree(result.rawJson());
            String snapshotId = UUID.randomUUID().toString();
            Instant now = Instant.now();
            FigmaSnapshot snapshot = new FigmaSnapshot(snapshotId, ImportSource.SKETCH_FILE,
                    "sketch-" + snapshotId.substring(0, 8), name, "sketch", now.toString(), now, null,
                    designIr.getId(), designIr.getName(), designIr.getType(), null,
                    result.warnings(), result.rawJson(), designIr,
                    new ArrayList<>(result.assetPathsByNodeId().keySet()));
            return snapshotService.storeImportedSnapshot(snapshot,
                    new AssetExportService.AssetBundle(result.assetPathsByNodeId(), result.files()), null);
        } catch (IOException exception) {
            throw new IllegalArgumentException("Khong doc duoc file .sketch: " + exception.getMessage(), exception);
        }
    }
}
