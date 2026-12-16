package com.tgnguyen.layoutlybe.persistence;
import jakarta.persistence.*;
import java.time.Instant;
/** Ban sao ben vung cua mot file trong thu muc snapshot (figma-raw.json, design-ir.json, assets/...). */
@Entity @Table(name="snapshot_files")
public class SnapshotFileEntity {
 /** snapshotId + "|" + path. */
 @Id public String id;
 public String snapshotId;
 public String path;
 @Column(columnDefinition="bytea") public byte[] content;
 public Instant updatedAt;
}
