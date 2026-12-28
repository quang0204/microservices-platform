package com.quang.business_service.schedule.service;

import com.quang.business_service.schedule.enums.ScheduleType;
import com.quang.business_service.schedule.entity.JobScheduleConfig;

import java.time.*;

public class ScheduleConverter {
    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public static String toCronExpression(JobScheduleConfig config) {
        if(ScheduleType.ONCE.equals(config.getScheduleType())) {
            return null;
        }
        LocalTime scheduleTime = config.getScheduleTime();
        if(scheduleTime == null) {
            throw new IllegalArgumentException("Schedule time is null");
        }
        int second =scheduleTime.getSecond();
        int minute = scheduleTime.getMinute();
        int hour = scheduleTime.getHour();
        if(config.getScheduleType() == ScheduleType.DAILY) {
            return String.format("%d %d %d * * *", second, minute, hour);
        }
        else if(config.getScheduleType() == ScheduleType.WEEKLY) {
            return String.format("%d %d %d * * %d", second, minute, hour,config.getScheduleDayOfWeek().getValue());
        }else {
            return null;
        }
    }
    public static Instant toInstant(JobScheduleConfig config) {
        if(!ScheduleType.ONCE.equals(config.getScheduleType())) {
            return null;
        }
        var date = config.getScheduleDate();
        var time = config.getScheduleTime();
        if(date == null||time == null) {
            throw new IllegalArgumentException("Schedule time is null");
        }
        LocalDateTime dateTime = LocalDateTime.of(date, time);
        Instant instant = dateTime.atZone(APP_ZONE).toInstant();
        if(instant.isBefore(Instant.now())) {
            throw new IllegalArgumentException("Invalid schedule date");
        }
        return instant;
    }


}
