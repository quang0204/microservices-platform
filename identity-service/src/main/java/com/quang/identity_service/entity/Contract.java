package com.quang.identity_service.entity;

import com.quang.identity_service.Enums.ContractStatus;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;
import java.util.Map;

@Getter
@Setter
@FieldDefaults(level = AccessLevel.PRIVATE)
@AllArgsConstructor
@NoArgsConstructor
@Builder
@Entity
@Table(name ="contact")
@EntityListeners(AuditingEntityListener.class)
public class Contract {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    String contractCode;
    String contractName;
    @ManyToOne
    TemplateFile templateFile;
    @ManyToOne
    User user;
    @JdbcTypeCode(SqlTypes.JSON)
    Map<String,String> customData;
    @Enumerated(EnumType.STRING)
    ContractStatus contractStatus;
    String PdfS3Key;
    String errorMessage;
    @CreatedDate
    LocalDateTime createdDate;
    @LastModifiedDate
    LocalDateTime updatedDate;

}
