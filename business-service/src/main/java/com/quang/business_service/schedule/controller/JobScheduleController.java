package com.quang.business_service.schedule.controller;

import com.quang.business_service.schedule.dto.JobSchduleUpdateRequest;
import com.quang.common.dto.ApiResponse;
import com.quang.business_service.schedule.dto.JobScheduleConfigResponse;
import com.quang.business_service.schedule.mapper.JobScheduleConfigMapper;
import com.quang.business_service.schedule.service.JobScheduleConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("job_schedule")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class JobScheduleController {
    private final JobScheduleConfigService jobScheduleConfigService;
    private final JobScheduleConfigMapper jobScheduleConfigMapper;
    @PutMapping("/{jobName}")
    ApiResponse<Void> uppdateSchedule(
            @PathVariable String jobName,
            @RequestBody JobSchduleUpdateRequest jobScheduleUpdateRequest
            ){
        jobScheduleConfigService.updateScheduleConfig(jobName,jobScheduleUpdateRequest);
        return ApiResponse.<Void>builder()
                .code(200)
                .message("Job schedule updated successfully")
                .build();

    }
    @GetMapping("/{jobName}")
    ApiResponse<JobScheduleConfigResponse> getScheduleConfig(@PathVariable String jobName){
        return ApiResponse.<JobScheduleConfigResponse>builder()
                .code(200)
                .message("Job schedule config retrieved successfully")
                .result(jobScheduleConfigMapper.jobSchedulemapper(jobScheduleConfigService.getScheduleConfig(jobName)))
                .build();
    }
}
