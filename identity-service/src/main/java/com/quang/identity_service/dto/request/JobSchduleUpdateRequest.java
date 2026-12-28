package com.quang.identity_service.dto.request;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.quang.identity_service.Enums.ScheduleType;
import lombok.*;
import lombok.experimental.FieldDefaults;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class JobSchduleUpdateRequest {
    ScheduleType scheduleType;
    @JsonFormat(pattern = "H:mm[:ss]")
    LocalTime scheduleTime;
    LocalDate scheduleDate;
    DayOfWeek scheduleDayOfWeek;
    boolean enabled;
}
