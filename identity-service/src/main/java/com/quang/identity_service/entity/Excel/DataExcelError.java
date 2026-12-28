package com.quang.identity_service.entity.Excel;

import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;
import org.springframework.context.event.EventListener;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;

@Data
@FieldDefaults(level = AccessLevel.PRIVATE)
@Builder
@Entity
@NoArgsConstructor
@AllArgsConstructor
@EntityListeners(AuditingEntityListener.class)
public class DataExcelError {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
     Long id;
     Long jobId;
     Integer rowIndex; // Dòng số mấy trong file Excel
     String errorReason;
     String rawData;
     @CreatedDate
    LocalDateTime createdAt;
}
