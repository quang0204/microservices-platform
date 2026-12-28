package com.quang.identity_service.entity;

import com.quang.identity_service.Enums.TemplateStatus;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;

@Getter
@Setter
@FieldDefaults(level = AccessLevel.PRIVATE)
@AllArgsConstructor
@NoArgsConstructor
@Builder
@Entity
@Table(name ="template_file")
@EntityListeners(AuditingEntityListener.class)
public class TemplateFile {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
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
