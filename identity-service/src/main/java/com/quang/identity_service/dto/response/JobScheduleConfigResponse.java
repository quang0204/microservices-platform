package com.quang.identity_service.dto.response;

import com.quang.identity_service.Enums.ScheduleType;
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
