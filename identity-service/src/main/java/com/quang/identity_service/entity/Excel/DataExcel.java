package com.quang.identity_service.entity.Excel;

import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.math.BigDecimal;
import java.time.LocalDate;

@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@Entity
@Builder
@Table(name = "data_excel")
@FieldDefaults(level = AccessLevel.PRIVATE)
@EntityListeners(AuditingEntityListener.class)
public class DataExcel {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    Long excelId;
    String name;
    String email;
    LocalDate transactionDate;
    BigDecimal amount;
    String status;
}
