package com.quang.business_service.excel.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "export_file")
@EntityListeners(AuditingEntityListener.class)
public class ExportFile {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    String s3Key;
    String fileName;

    @CreatedBy
    @Column(name = "created_by_id", length = 64)
    String createdById;

    @CreatedDate
    LocalDateTime createdAt;
}
