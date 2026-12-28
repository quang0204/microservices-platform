package com.quang.identity_service.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.quang.identity_service.Enums.TemplateStatus;
import com.quang.identity_service.entity.User;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.ManyToOne;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class TemplateResponse {
    private Long id;
    String originalFileName;
    String fileName;
    String s3Key;
    Long size;
    @ManyToOne
    User uploaderBy;
    boolean active;
    @Enumerated(EnumType.STRING)
    TemplateStatus templateStatus;
    @CreatedDate
    LocalDateTime createdDate;
}