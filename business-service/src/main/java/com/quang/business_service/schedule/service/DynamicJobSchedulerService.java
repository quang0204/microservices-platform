package com.quang.business_service.schedule.service;

import com.quang.business_service.leave.service.LeaveService;

import com.quang.business_service.schedule.enums.ScheduleType;
import com.quang.business_service.schedule.service.ScheduleConverter;
import com.quang.business_service.schedule.entity.JobScheduleConfig;
import com.quang.business_service.schedule.repository.JobScheduleConfigRepository;
import jakarta.annotation.PostConstruct;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;


@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class DynamicJobSchedulerService {
    JobScheduleConfigRepository  jobScheduleConfigRepository;
    Map<String, ScheduledFuture<?>> scheduledFutureMap = new ConcurrentHashMap<>();
    private static final String AUTO_REJECT_JOB ="AUTO_REJECT_LEAVE_REQUEST";
    LeaveService leaveService;
    TaskScheduler taskScheduler;
    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @PostConstruct
    public void init() {
        reschedule(AUTO_REJECT_JOB);
    }
    //hàm hủy lịch cũ(nếu có) -> đặt lịch mới theo cấu hình mới nhất
    public void reschedule(String jobName){
        cancelExisting(jobName);
        Optional<JobScheduleConfig> config = jobScheduleConfigRepository.findById(jobName);
        if(config.isEmpty()|| !config.get().isEnabled()){
            log.info("Job {} is disabled  or has no config , skip scheduling",jobName);
            return;
        }
        JobScheduleConfig jobScheduleConfig = config.get();
        if(jobScheduleConfig.getScheduleType()== ScheduleType.ONCE){
            scheduleOnce(jobName,jobScheduleConfig);
        }
        if(jobScheduleConfig.getScheduleType()==ScheduleType.DAILY||jobScheduleConfig.getScheduleType()==ScheduleType.WEEKLY){
            scheduleCron(jobName,jobScheduleConfig);
        }

    }
    public void cancelExisting(String jobName){
        ScheduledFuture<?> existingFuture = scheduledFutureMap.get(jobName);
        if(existingFuture!=null) {
            existingFuture.cancel(false);
            scheduledFutureMap.remove(jobName);
            log.info("{} has been cancelled", jobName);
        }
    }
    private void scheduleOnce(String jobName,JobScheduleConfig jobScheduleConfig){
        Instant runOnce = ScheduleConverter.toInstant(jobScheduleConfig);
        Runnable task = buildRunnable(jobName);

        ScheduledFuture<?> future = taskScheduler.schedule(task, runOnce);
        scheduledFutureMap.put(jobName, future);
        log.info("Job {} scheduled Once at: {}", jobName, runOnce);
    }
    private void scheduleCron(String jobName,JobScheduleConfig jobScheduleConfig){
        String cronExpression = ScheduleConverter.toCronExpression(jobScheduleConfig);
        Runnable task = buildRunnable(jobName);
        ScheduledFuture<?> future = taskScheduler.schedule(task,new CronTrigger(cronExpression,APP_ZONE));
        scheduledFutureMap.put(jobName, future);
        log.info("Job {} scheduled Cron at: {}", jobName, cronExpression);
    }
    private Runnable buildRunnable(String jobName){
        return () -> {
            log.info("Job {} TRIGGERED", jobName);
            try {
                if (AUTO_REJECT_JOB.equals(jobName)) {
                    leaveService.selectinsstants();
                    log.info("Job {} finished", jobName);
                }
            } catch (Throwable e) {
                log.error("Job {} failed", jobName, e);
            }
        };
    }
}
