package com.quang.identity_service.mapper;

import com.quang.identity_service.dto.response.JobScheduleConfigResponse;
import com.quang.identity_service.entity.JobScheduleConfig;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface JobScheduleConfigMapper {
    JobScheduleConfigResponse jobSchedulemapper(JobScheduleConfig jobScheduleConfig);
}
