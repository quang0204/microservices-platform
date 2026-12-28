package com.quang.business_service.schedule.mapper;

import com.quang.business_service.schedule.dto.JobScheduleConfigResponse;
import com.quang.business_service.schedule.entity.JobScheduleConfig;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface JobScheduleConfigMapper {
    JobScheduleConfigResponse jobSchedulemapper(JobScheduleConfig jobScheduleConfig);
}
