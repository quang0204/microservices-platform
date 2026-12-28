package com.quang.identity_service.consumer;

import com.quang.identity_service.Enums.LeaveStatus;
import com.quang.identity_service.Enums.LeaveType;
import com.quang.identity_service.configuration.KafkaTopicConfig;
import com.quang.identity_service.dto.request.LeaveRequestCreatedEvent;
import com.quang.identity_service.entity.LeaveRequest;
import com.quang.identity_service.entity.User;
import com.quang.identity_service.exception.Appexception;
import com.quang.identity_service.exception.ErrorCode;
import com.quang.identity_service.reponsitory.LeaveRequestRepository;
import com.quang.identity_service.reponsitory.UserReponsitory;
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
    private final UserReponsitory userReponsitory;

    @KafkaListener(topics = KafkaTopicConfig.LEAVE_REQUEST_CREATED_TOPIC,groupId = "database-service-group")
    public void consumeLeaveRequest(LeaveRequestCreatedEvent leaveRequestCreatedEvent) {
        log.info("[DB Consumer] Received event, saving to database: id={}", leaveRequestCreatedEvent.getLeaveRequestId());
        User maker = userReponsitory.findById(leaveRequestCreatedEvent.getMakerId())
                .orElseThrow(() -> new RuntimeException("Maker not found: " + leaveRequestCreatedEvent.getMakerId()));
        LeaveRequest leaveRequest = LeaveRequest.builder()
                .id(leaveRequestCreatedEvent.getLeaveRequestId())
                .maker(maker)
                .startTime(leaveRequestCreatedEvent.getStartTime())
                .endTime(leaveRequestCreatedEvent.getEndTime())
                .reason(leaveRequestCreatedEvent.getReason())
                .status(LeaveStatus.PENDING)
                .leaveType(LeaveType.HOLIDAY)
                .build();

        leaveRequestRepository.save(leaveRequest);
        log.info("[DB Consumer] Saved successfully: id={}", leaveRequestCreatedEvent.getLeaveRequestId());
    }
    @KafkaListener(topics = KafkaTopicConfig.LEAVE_REQUEST_AUTO_CANCEL_TOPIC,groupId = "database-service-group")
    public void consumeLeaveRequestAutoCancel(LeaveRequestCreatedEvent leaveRequestCreatedEvent) {
        log.info("[DB Consumer] Received event, list pending to database: id={}", leaveRequestCreatedEvent.getLeaveRequestId());
        List<LeaveRequest> expire = leaveRequestRepository.findAllByPending(LeaveStatus.PENDING);
        if(expire.isEmpty()) {
            log.info("Không còn đơn nào pendinh cần xử lý");
            return;
        }
        log.info("Bắt đầu xử lý autu cancel {} đơn pending", expire.size());
        expire.forEach(lr -> lr.setStatus(LeaveStatus.CANCELED));
        leaveRequestRepository.saveAll(expire);
        log.info("Autu cancel thành công {} đơn id:{}", expire.size(), leaveRequestCreatedEvent.getLeaveRequestId());
    }
    @KafkaListener(topics = KafkaTopicConfig.LEAVE_REQUEST_APPROVE_TOPIC,groupId = "database-service-group")
    public void consumeLeaveRequestApprove(LeaveRequestCreatedEvent leaveRequestCreatedEvent) {
        LeaveRequest leaveRequest = leaveRequestRepository.findById(leaveRequestCreatedEvent.getLeaveRequestId())
                .orElseThrow(()-> new Appexception(ErrorCode.USER_NOT_EXIT));
        leaveRequest.setStatus(leaveRequestCreatedEvent.getLeaveStatus());
        leaveRequestRepository.save(leaveRequest);
        log.info("Approve thành công trạng thái {} cho id: {}",leaveRequestCreatedEvent.getLeaveStatus(),leaveRequestCreatedEvent.getLeaveRequestId());
    }
}
