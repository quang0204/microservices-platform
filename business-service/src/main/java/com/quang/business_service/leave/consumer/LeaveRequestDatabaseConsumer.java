package com.quang.business_service.leave.consumer;

import com.quang.business_service.leave.enums.LeaveStatus;
import com.quang.business_service.leave.enums.LeaveType;
import com.quang.business_service.config.KafkaTopicConfig;
import com.quang.business_service.leave.dto.request.LeaveRequestCreatedEvent;
import com.quang.business_service.leave.entity.LeaveRequest;
import com.quang.business_service.leave.repository.LeaveRequestRepository;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
@Slf4j
public class LeaveRequestDatabaseConsumer {
    private final LeaveRequestRepository leaveRequestRepository;

    @KafkaListener(topics = KafkaTopicConfig.LEAVE_REQUEST_CREATED_TOPIC, groupId = "database-service-group")
    public void consumeLeaveRequest(LeaveRequestCreatedEvent leaveRequestCreatedEvent) {
        log.info("[DB Consumer] Received event, saving to database: id={}", leaveRequestCreatedEvent.getLeaveRequestId());
        String makerId = leaveRequestCreatedEvent.getMakerKeycloakId() != null
                ? leaveRequestCreatedEvent.getMakerKeycloakId()
                : leaveRequestCreatedEvent.getMakerId();

        LeaveRequest leaveRequest = LeaveRequest.builder()
                .id(leaveRequestCreatedEvent.getLeaveRequestId())
                .makerId(makerId)
                .makerUsername(leaveRequestCreatedEvent.getMakerName())
                .startTime(leaveRequestCreatedEvent.getStartTime())
                .endTime(leaveRequestCreatedEvent.getEndTime())
                .reason(leaveRequestCreatedEvent.getReason())
                .status(LeaveStatus.PENDING)
                .leaveType(LeaveType.HOLIDAY)
                .build();

        leaveRequestRepository.save(leaveRequest);
        log.info("[DB Consumer] Saved successfully: id={}", leaveRequestCreatedEvent.getLeaveRequestId());
    }

    @KafkaListener(topics = KafkaTopicConfig.LEAVE_REQUEST_AUTO_CANCEL_TOPIC, groupId = "database-service-group")
    public void consumeLeaveRequestAutoCancel(LeaveRequestCreatedEvent leaveRequestCreatedEvent) {
        log.info("[DB Consumer] Received event, list pending to database: id={}", leaveRequestCreatedEvent.getLeaveRequestId());
        List<LeaveRequest> expire = leaveRequestRepository.findAllByPending(LeaveStatus.PENDING);
        if (expire.isEmpty()) {
            log.info("Không còn đơn nào pending cần xử lý");
            return;
        }
        log.info("Bắt đầu xử lý auto cancel {} đơn pending", expire.size());
        expire.forEach(lr -> lr.setStatus(LeaveStatus.CANCELED));
        leaveRequestRepository.saveAll(expire);
        log.info("Auto cancel thành công {} đơn id:{}", expire.size(), leaveRequestCreatedEvent.getLeaveRequestId());
    }

    @KafkaListener(topics = KafkaTopicConfig.LEAVE_REQUEST_APPROVE_TOPIC, groupId = "database-service-group")
    public void consumeLeaveRequestApprove(LeaveRequestCreatedEvent leaveRequestCreatedEvent) {
        LeaveRequest leaveRequest = leaveRequestRepository.findById(leaveRequestCreatedEvent.getLeaveRequestId())
                .orElseThrow(() -> new Appexception(ErrorCode.LEAVE_REQUEST_NOT_EXISTED));
        leaveRequest.setStatus(leaveRequestCreatedEvent.getLeaveStatus());
        leaveRequestRepository.save(leaveRequest);
        log.info("Approve thành công trạng thái {} cho id: {}", leaveRequestCreatedEvent.getLeaveStatus(), leaveRequestCreatedEvent.getLeaveRequestId());
    }
}
