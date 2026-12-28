package com.quang.identity_service.reponsitory;

import com.quang.identity_service.entity.JobScheduleConfig;
import org.springframework.data.jpa.repository.JpaRepository;

public interface JobScheduleConfigRepository extends JpaRepository<JobScheduleConfig,String> {
}
