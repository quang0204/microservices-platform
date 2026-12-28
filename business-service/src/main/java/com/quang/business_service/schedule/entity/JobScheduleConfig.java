package com.quang.business_service.schedule.entity;

import com.quang.business_service.schedule.enums.ScheduleType;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

@Getter
@Setter
@FieldDefaults(level = AccessLevel.PRIVATE)
@AllArgsConstructor
@NoArgsConstructor
@Builder
@Entity
@Table(name ="job_schedule_config")
@EntityListeners(AuditingEntityListener.class)
public class JobScheduleConfig {
    @Id
    String jobName;

    @Enumerated(EnumType.STRING)
    ScheduleType scheduleType;

    LocalDate scheduleDate;
    LocalTime scheduleTime;

    @Enumerated(EnumType.STRING)
    DayOfWeek scheduleDayOfWeek;

    @Builder.Default
    boolean enabled = true;
    @LastModifiedDate
    LocalDateTime scheduledUpdatedAt;
}
