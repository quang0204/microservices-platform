package com.quang.business_service.document.repository;

import com.quang.business_service.document.entity.GeneratedDocument;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Optional;

public interface GeneratedDocumentRepository extends JpaRepository<GeneratedDocument, String> {
    Optional<GeneratedDocument> findByIdempotencyKey(String idempotencyKey);

    // Đóng băng snapshot một lần duy nhất (atomic): chống 2 worker ghi đè snapshot của nhau khi race condition
    @Modifying
    @Transactional
    @Query("""
            UPDATE GeneratedDocument d
            SET d.snapshotPayload = :snapshotPayload,
                d.snapshotSha256 = :snapshotSha256
            WHERE d.id = :id
              AND d.snapshotSha256 IS NULL
            """)
    int freezeSnapshotIfAbsent(
            @Param("id") String id,
            @Param("snapshotPayload") Map<String, Object> snapshotPayload,
            @Param("snapshotSha256") String snapshotSha256);
}
