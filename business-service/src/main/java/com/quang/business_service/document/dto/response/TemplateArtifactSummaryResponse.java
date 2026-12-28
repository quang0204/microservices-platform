package com.quang.business_service.document.dto.response;

import com.quang.business_service.document.enums.VersionStatus;
import lombok.*;
import lombok.experimental.FieldDefaults;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class TemplateArtifactSummaryResponse {
    Long id;
    String code;
    String name;
    Integer versionNo;
    VersionStatus status;
    String checksumSha256;
    List<String> placeholdersOrSections;
    LocalDateTime publishedAt;
}
