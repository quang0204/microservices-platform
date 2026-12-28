package com.quang.identity_service.controller;

import com.quang.identity_service.dto.request.JobSchduleUpdateRequest;
import com.quang.identity_service.dto.response.ApiResponse;
import com.quang.identity_service.dto.response.JobScheduleConfigResponse;
import com.quang.identity_service.mapper.JobScheduleConfigMapper;
import com.quang.identity_service.service.JobScheduleConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("job_schedule")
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
