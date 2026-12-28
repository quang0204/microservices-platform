package com.quang.identity_service.entity.Excel;

import com.quang.identity_service.entity.User;
import jakarta.persistence.*;
import lombok.*;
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
     @ManyToOne
     User createdBy;
     @CreatedDate
     LocalDateTime createdAt;
}
