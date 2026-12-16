package com.tgnguyen.layoutlybe.persistence;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
public interface SnapshotFileRepository extends JpaRepository<SnapshotFileEntity,String> {
 List<SnapshotFileEntity> findBySnapshotId(String snapshotId);
 Optional<SnapshotFileEntity> findBySnapshotIdAndPath(String snapshotId, String path);

 /** Chi lay id, khong keo noi dung bytea. */
 @Query("select f.snapshotId from SnapshotFileEntity f where f.path = :path")
 List<String> findSnapshotIdsByPath(@Param("path") String path);

 @Modifying @Transactional
 @Query(value="INSERT INTO snapshot_files(id, snapshot_id, path, content, updated_at) VALUES (:id, :snapshotId, :path, :content, now()) "
   + "ON CONFLICT (id) DO UPDATE SET content = EXCLUDED.content, updated_at = now()", nativeQuery=true)
 void upsert(@Param("id") String id, @Param("snapshotId") String snapshotId,
             @Param("path") String path, @Param("content") byte[] content);
}
