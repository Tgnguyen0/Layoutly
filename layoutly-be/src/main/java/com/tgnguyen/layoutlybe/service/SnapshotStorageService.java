package com.tgnguyen.layoutlybe.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tgnguyen.layoutlybe.model.snapshot.FigmaSnapshot;
import com.tgnguyen.layoutlybe.model.snapshot.ImportSource;
import com.tgnguyen.layoutlybe.model.snapshot.StoredSnapshotMetadata;
import com.tgnguyen.layoutlybe.persistence.SnapshotFileEntity;
import com.tgnguyen.layoutlybe.persistence.SnapshotFileRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class SnapshotStorageService {
    private static final String METADATA_FILE = "metadata.json";
    private static final String RAW_FILE = "figma-raw.json";
    private static final String IR_FILE = "design-ir.json";

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SnapshotStorageService.class);

    private final ObjectMapper objectMapper;
    private final Path snapshotRoot;
    /** Ban sao ben vung trong PostgreSQL. null (unit test) = chi dung dia cuc bo. */
    private final SnapshotFileRepository files;
    private final Object hydrateLock = new Object();
    private volatile boolean metadataHydrated;

    @Autowired
    public SnapshotStorageService(ObjectMapper objectMapper,
                                  @Value("${layoutly.data.directory:layoutly-data}") String dataDirectory,
                                  SnapshotFileRepository files) {
        this(objectMapper, Path.of(dataDirectory), files);
    }

    public SnapshotStorageService(ObjectMapper objectMapper, Path dataDirectory) {
        this(objectMapper, dataDirectory, null);
    }

    private SnapshotStorageService(ObjectMapper objectMapper, Path dataDirectory, SnapshotFileRepository files) {
        this.objectMapper = objectMapper.copy().findAndRegisterModules();
        this.snapshotRoot = dataDirectory.toAbsolutePath().normalize().resolve("snapshots");
        this.files = files;
    }

    public synchronized void save(FigmaSnapshot snapshot, byte[] referenceImage) {
        try {
            Path directory = snapshotDirectory(snapshot.getSnapshotId());
            Files.createDirectories(directory);
            writeString(directory.resolve(RAW_FILE), snapshot.getRawJson());
            writeJson(directory.resolve(IR_FILE), snapshot.getDesignIr());
            if (referenceImage != null && referenceImage.length > 0) {
                writeBytes(directory.resolve("reference.png"), referenceImage);
            }
            writeMetadata(snapshot);
        } catch (Exception exception) {
            throw new RuntimeException("Khong the luu snapshot: " + exception.getMessage(), exception);
        }
    }

    public synchronized void saveAssets(FigmaSnapshot snapshot, AssetExportService.AssetBundle assets) {
        try {
            Path directory = snapshotDirectory(snapshot.getSnapshotId());
            Path assetDirectory = directory.resolve("assets");
            Files.createDirectories(assetDirectory);
            for (Map.Entry<String, byte[]> entry : assets.zipAssetByPath().entrySet()) {
                String fileName = safeAssetName(entry.getKey());
                writeBytes(assetDirectory.resolve(fileName), entry.getValue());
            }
            writeMetadata(snapshot);
        } catch (Exception exception) {
            throw new RuntimeException("Khong the luu asset snapshot: " + exception.getMessage(), exception);
        }
    }

    public Optional<StoredSnapshot> load(String snapshotId) {
        try {
            Path directory = snapshotDirectory(snapshotId);
            Path metadataFile = directory.resolve(METADATA_FILE);
            Path rawFile = directory.resolve(RAW_FILE);
            if (!Files.isRegularFile(metadataFile) || !Files.isRegularFile(rawFile)) {
                // Dia cuc bo bi xoa (vi du Render khoi dong lai): khoi phuc tu PostgreSQL.
                restoreFromDb(snapshotId);
                if (!Files.isRegularFile(metadataFile) || !Files.isRegularFile(rawFile)) return Optional.empty();
            }

            StoredSnapshotMetadata metadata = objectMapper.readValue(
                    metadataFile.toFile(), StoredSnapshotMetadata.class);
            if (!snapshotId.equals(metadata.snapshotId())) return Optional.empty();
            String rawJson = Files.readString(rawFile, StandardCharsets.UTF_8);
            return Optional.of(new StoredSnapshot(metadata, rawJson, loadAssets(directory, metadata)));
        } catch (IllegalArgumentException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new RuntimeException("Khong the doc snapshot: " + exception.getMessage(), exception);
        }
    }

    public Optional<String> findLatestRestSnapshotId(String fileKey) {
        return findLatestRestSnapshotId(fileKey, metadata -> "DOCUMENT".equals(metadata.rootNodeType()));
    }

    public Optional<String> findLatestRestSnapshotId(String fileKey, String nodeId) {
        return findLatestRestSnapshotId(fileKey, metadata -> java.util.Objects.equals(nodeId, metadata.rootNodeId()));
    }

    private Optional<String> findLatestRestSnapshotId(String fileKey, java.util.function.Predicate<StoredSnapshotMetadata> matchesRoot) {
        if (fileKey == null || fileKey.isBlank()) return Optional.empty();
        hydrateMetadataOnce();
        if (!Files.isDirectory(snapshotRoot)) return Optional.empty();
        try (var directories = Files.list(snapshotRoot)) {
            return directories
                    .filter(Files::isDirectory)
                    .map(path -> readMetadata(path.resolve(METADATA_FILE)))
                    .flatMap(Optional::stream)
                    .filter(metadata -> metadata.source() == ImportSource.FIGMA_REST)
                    .filter(metadata -> fileKey.equals(metadata.fileKey()))
                    .filter(matchesRoot)
                    .max((left, right) -> createdAt(left).compareTo(createdAt(right)))
                    .map(StoredSnapshotMetadata::snapshotId);
        } catch (Exception exception) {
            return Optional.empty();
        }
    }

    public boolean exists(String snapshotId) {
        Path metadataFile = snapshotDirectory(snapshotId).resolve(METADATA_FILE);
        if (Files.isRegularFile(metadataFile)) return true;
        restoreFromDb(snapshotId);
        return Files.isRegularFile(metadataFile);
    }

    public byte[] referenceImage(String snapshotId) {
        Path file = snapshotDirectory(snapshotId).resolve("reference.png");
        if (!Files.isRegularFile(file)) restoreFromDb(snapshotId);
        try { return Files.isRegularFile(file) ? Files.readAllBytes(file) : null; }
        catch (java.io.IOException ex) { throw new IllegalStateException("Cannot copy reference image.", ex); }
    }

    /** Reuse only assets from the identical Figma file version, never a different design revision. */
    public Optional<AssetExportService.AssetBundle> findReusableAssets(String fileKey, String version, List<String> nodeIds) {
        if (fileKey == null || version == null || version.isBlank() || "unknown".equals(version)) return Optional.empty();
        hydrateMetadataOnce();
        if (!Files.isDirectory(snapshotRoot)) return Optional.empty();
        Map<String, String> paths = new LinkedHashMap<>();
        Map<String, byte[]> files = new LinkedHashMap<>();
        try (var directories = Files.list(snapshotRoot)) {
            directories.filter(Files::isDirectory).forEach(directory -> readMetadata(directory.resolve(METADATA_FILE))
                    .filter(m -> m.source() == ImportSource.FIGMA_REST && fileKey.equals(m.fileKey()) && version.equals(m.figmaVersion()))
                    .ifPresent(metadata -> {
                        restoreFromDb(metadata.snapshotId());
                        AssetExportService.AssetBundle assets = loadAssets(directory, metadata);
                        if (assets == null) return;
                        assets.cssUrlByNodeId().forEach((id, path) -> {
                            if (nodeIds.contains(id) && assets.zipAssetByPath().containsKey(path)) {
                                paths.put(id, path);
                                files.put(path, assets.zipAssetByPath().get(path));
                            }
                        });
                    }));
        } catch (Exception exception) { return Optional.empty(); }
        return files.isEmpty() ? Optional.empty() : Optional.of(new AssetExportService.AssetBundle(paths, files));
    }

    private AssetExportService.AssetBundle loadAssets(Path directory, StoredSnapshotMetadata metadata) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (String storedPath : safeList(metadata.assetFiles())) {
            String fileName = safeAssetName(storedPath);
            Path assetFile = directory.resolve("assets").resolve(fileName).normalize();
            if (!assetFile.startsWith(directory.resolve("assets")) || !Files.isRegularFile(assetFile)) continue;
            try {
                files.put("assets/" + fileName, Files.readAllBytes(assetFile));
            } catch (Exception ignoredUnreadableAsset) {
                // One damaged optional asset must not make the complete design snapshot unreadable.
            }
        }
        Map<String, String> paths = new LinkedHashMap<>();
        if (metadata.assetPathsByNodeId() != null) metadata.assetPathsByNodeId().forEach((id, path) -> {
            if (files.containsKey(path)) paths.put(id, path);
        });
        // An empty REST snapshot has not downloaded its images yet. It is not a completed cache.
        if (metadata.source() == ImportSource.FIGMA_REST && !safeList(metadata.imageNodeIds()).isEmpty() && paths.isEmpty()) return null;
        return new AssetExportService.AssetBundle(paths, files);
    }

    private void writeMetadata(FigmaSnapshot snapshot) throws Exception {
        AssetExportService.AssetBundle assets = snapshot.getAssets();
        Map<String, String> paths = assets == null ? Map.of() : assets.cssUrlByNodeId();
        List<String> files = assets == null ? List.of() : new ArrayList<>(assets.zipAssetByPath().keySet());
        StoredSnapshotMetadata metadata = new StoredSnapshotMetadata(
                snapshot.getSnapshotId(), snapshot.getSource(), snapshot.getFileKey(), snapshot.getFileName(),
                snapshot.getFigmaVersion(), snapshot.getLastModified(), snapshot.getFetchedAt(),
                snapshot.getPageName(), snapshot.getRootNodeId(), snapshot.getRootNodeName(),
                snapshot.getRootNodeType(), snapshot.getReferenceImagePath(), snapshot.getImageNodeIds(),
                paths, files, snapshot.getWarnings());
        writeJson(snapshotDirectory(snapshot.getSnapshotId()).resolve(METADATA_FILE), metadata);
    }

    private Optional<StoredSnapshotMetadata> readMetadata(Path path) {
        if (!Files.isRegularFile(path)) return Optional.empty();
        try {
            return Optional.of(objectMapper.readValue(path.toFile(), StoredSnapshotMetadata.class));
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    private Instant createdAt(StoredSnapshotMetadata metadata) {
        return metadata.createdAt() == null ? Instant.EPOCH : metadata.createdAt();
    }

    private Path snapshotDirectory(String snapshotId) {
        if (snapshotId == null || !snapshotId.matches("[a-zA-Z0-9_-]{8,80}")) {
            throw new IllegalArgumentException("Snapshot ID khong hop le.");
        }
        Path directory = snapshotRoot.resolve(snapshotId).normalize();
        if (!directory.startsWith(snapshotRoot)) {
            throw new IllegalArgumentException("Snapshot ID khong hop le.");
        }
        return directory;
    }

    private String safeAssetName(String path) {
        if (path == null || path.isBlank() || path.contains("..") || path.contains("\\")) {
            throw new IllegalArgumentException("Ten asset khong hop le.");
        }
        String fileName = Path.of(path).getFileName().toString();
        if (!fileName.equals(path) && !("assets/" + fileName).equals(path)) {
            throw new IllegalArgumentException("Ten asset khong hop le.");
        }
        if (!fileName.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,159}")) {
            throw new IllegalArgumentException("Ten asset khong hop le.");
        }
        return fileName;
    }

    private void writeJson(Path destination, Object value) throws Exception {
        byte[] bytes = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(value);
        writeBytes(destination, bytes);
    }

    private void writeString(Path destination, String content) throws Exception {
        writeBytes(destination, content.getBytes(StandardCharsets.UTF_8));
    }

    /** Ghi ra dia cuc bo roi luu them ban sao ben vung vao PostgreSQL. */
    private void writeBytes(Path destination, byte[] content) throws Exception {
        writeLocal(destination, content);
        mirrorToDb(destination, content);
    }

    private void mirrorToDb(Path destination, byte[] content) {
        if (files == null) return;
        Path relative = snapshotRoot.relativize(destination.toAbsolutePath().normalize());
        if (relative.getNameCount() < 2) return;
        String snapshotId = relative.getName(0).toString();
        String path = relative.subpath(1, relative.getNameCount()).toString().replace('\\', '/');
        files.upsert(snapshotId + "|" + path, snapshotId, path, content);
    }

    /** Ghi lai moi file con thieu tren dia cua mot snapshot tu PostgreSQL. */
    private boolean restoreFromDb(String snapshotId) {
        if (files == null) return false;
        try {
            List<SnapshotFileEntity> rows = files.findBySnapshotId(snapshotId);
            if (rows.isEmpty()) return false;
            Path directory = snapshotDirectory(snapshotId);
            for (SnapshotFileEntity row : rows) {
                if (row.path == null || row.content == null || row.path.contains("..")) continue;
                Path target = directory.resolve(row.path).normalize();
                if (!target.startsWith(directory) || Files.isRegularFile(target)) continue;
                writeLocal(target, row.content);
            }
            return true;
        } catch (Exception exception) {
            log.warn("Khong khoi phuc duoc snapshot {} tu PostgreSQL: {}", snapshotId, exception.getMessage());
            return false;
        }
    }

    /** Khoi phuc metadata.json (nho) cua moi snapshot mot lan, de cac ham quet thu muc thay lai snapshot cu. */
    private void hydrateMetadataOnce() {
        if (files == null || metadataHydrated) return;
        synchronized (hydrateLock) {
            if (metadataHydrated) return;
            try {
                for (String id : files.findSnapshotIdsByPath(METADATA_FILE)) {
                    try {
                        Path target = snapshotDirectory(id).resolve(METADATA_FILE);
                        if (Files.isRegularFile(target)) continue;
                        Optional<SnapshotFileEntity> row = files.findBySnapshotIdAndPath(id, METADATA_FILE);
                        if (row.isPresent() && row.get().content != null) writeLocal(target, row.get().content);
                    } catch (Exception skipOne) {
                        log.warn("Bo qua metadata snapshot {}: {}", id, skipOne.getMessage());
                    }
                }
                metadataHydrated = true;
            } catch (Exception exception) {
                // Neon co the dang thuc day; lan quet sau se thu lai.
                log.warn("Khong doc duoc danh sach snapshot tu PostgreSQL: {}", exception.getMessage());
            }
        }
    }

    private void writeLocal(Path destination, byte[] content) throws Exception {
        Files.createDirectories(destination.getParent());
        Path temporary = destination.resolveSibling(destination.getFileName() + ".tmp");
        Files.write(temporary, content);
        try {
            Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception ignoredAtomicMove) {
            Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private <T> List<T> safeList(List<T> values) {
        return values == null ? List.of() : values;
    }

    public record StoredSnapshot(
            StoredSnapshotMetadata metadata,
            String rawJson,
            AssetExportService.AssetBundle assets
    ) {
    }
}
