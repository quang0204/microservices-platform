package com.quang.business_service.excel.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.FieldDefaults;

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
