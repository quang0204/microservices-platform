package com.quang.identity_service.service;

import com.quang.identity_service.dto.request.JobSchduleUpdateRequest;
import com.quang.identity_service.entity.JobScheduleConfig;
import com.quang.identity_service.exception.Appexception;
import com.quang.identity_service.exception.ErrorCode;
import com.quang.identity_service.reponsitory.JobScheduleConfigRepository;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class JobScheduleConfigService {
    JobScheduleConfigRepository jobScheduleConfigRepository;
    DynamicJobSchedulerService dynamicJobSchedulerService;
    public void updateScheduleConfig(String jobName, JobSchduleUpdateRequest request){
        JobScheduleConfig jobScheduleConfig = jobScheduleConfigRepository.findById(jobName).orElse(JobScheduleConfig.builder()
                        .jobName(jobName)
                .build());
        jobScheduleConfig.setScheduleType(request.getScheduleType());
        jobScheduleConfig.setScheduleDate(request.getScheduleDate());
        jobScheduleConfig.setScheduleTime(request.getScheduleTime());
        jobScheduleConfig.setScheduleDayOfWeek(request.getScheduleDayOfWeek());
        jobScheduleConfig.setEnabled(request.isEnabled());

        jobScheduleConfigRepository.save(jobScheduleConfig);
        log.info("Updated JobScheduleConfig for jobName={} : type={}",jobName,request.getScheduleType());
        dynamicJobSchedulerService.reschedule(jobName);
    }
 public JobScheduleConfig getScheduleConfig(String jobName){
        return jobScheduleConfigRepository.findById(jobName).orElseThrow(()->new Appexception(ErrorCode.JOB_SCHEDULE_NOT_EXISTED));
 }

}
