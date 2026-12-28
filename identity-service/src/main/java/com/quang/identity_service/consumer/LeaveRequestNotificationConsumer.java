package com.quang.identity_service.consumer;

import com.quang.identity_service.configuration.KafkaTopicConfig;
import com.quang.identity_service.dto.request.LeaveRequestCreatedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class LeaveRequestNotificationConsumer {
    @KafkaListener(topics = KafkaTopicConfig.LEAVE_REQUEST_CREATED_TOPIC,groupId = "notification-service-group")
    public void consumeLeaveRequestCreated(LeaveRequestCreatedEvent leaveRequestCreatedEvent) {
        log.info("[Notification Consumer] Đơn xin nghỉ mới từ {} — cần Checker duyệt. LeaveId={}",
                leaveRequestCreatedEvent.getMakerName(), leaveRequestCreatedEvent.getLeaveRequestId());
    }
    @KafkaListener(topics = KafkaTopicConfig.LEAVE_REQUEST_AUTO_CANCEL_TOPIC,groupId = "notification-service-group")
    public void consumeLeaveRequestAutoCancel(LeaveRequestCreatedEvent leaveRequestCreatedEvent) {
        log.info("[Notification Consumer] Đơn xin nghỉ trong ngày đã chuyển sang cancel  LeaveId={}",
                 leaveRequestCreatedEvent.getLeaveRequestId());
    }
}
