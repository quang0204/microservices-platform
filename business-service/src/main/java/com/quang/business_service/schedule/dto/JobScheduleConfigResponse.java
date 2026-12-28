package com.quang.business_service.schedule.dto;

import com.quang.business_service.schedule.enums.ScheduleType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JobScheduleConfigResponse {
    String jobName;
    ScheduleType scheduleType;
    LocalTime scheduleTime;
    LocalDate scheduleDate;
    DayOfWeek scheduleDayOfWeek;
    boolean enabled;
    LocalDateTime scheduledUpdatedAt;
}
