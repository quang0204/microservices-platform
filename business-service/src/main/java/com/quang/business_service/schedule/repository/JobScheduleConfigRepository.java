package com.quang.business_service.schedule.repository;

import com.quang.business_service.schedule.entity.JobScheduleConfig;
import org.springframework.data.jpa.repository.JpaRepository;

public interface JobScheduleConfigRepository extends JpaRepository<JobScheduleConfig,String> {
}
