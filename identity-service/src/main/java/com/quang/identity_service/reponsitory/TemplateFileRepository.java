package com.quang.identity_service.reponsitory;

import com.quang.identity_service.Enums.ContractStatus;
import com.quang.identity_service.entity.TemplateFile;
import io.lettuce.core.dynamic.annotation.Param;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface TemplateFileRepository extends JpaRepository<TemplateFile, Long> {
    List<TemplateFile> findAllByActiveTrueOrderByCreatedDateDesc();

    // Lấy 1 mẫu theo id nhưng chỉ khi còn active (mẫu đã tắt thì không cho chọn)
    Optional<TemplateFile> findByIdAndActiveTrue(Long id);
    @Query("""
            select count(f) > 0
            from TemplateFile f
            where f.s3Key = :s3Key
            """)
    boolean exists3Key(@Param("s3Key") String s3Key);
}
