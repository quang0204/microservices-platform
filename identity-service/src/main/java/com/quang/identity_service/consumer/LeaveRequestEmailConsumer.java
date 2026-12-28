package com.quang.identity_service.consumer;

import com.quang.identity_service.configuration.KafkaTopicConfig;
import com.quang.identity_service.dto.request.LeaveRequestCreatedEvent;
import com.quang.identity_service.reponsitory.LeaveRequestRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class LeaveRequestEmailConsumer {
    private final JavaMailSender mailSender;
    @KafkaListener(topics = KafkaTopicConfig.LEAVE_REQUEST_CREATED_TOPIC,groupId = "email-service-group")
    public void leaveRequestCreatedEvent(LeaveRequestCreatedEvent leaveRequestCreatedEvent) {
        SimpleMailMessage mailMessage = new SimpleMailMessage();
        mailMessage.setTo(leaveRequestCreatedEvent.getMakerEmail());
        mailMessage.setSubject("Đơn xin nghỉ của bạn đã được gửi");
        mailMessage.setText(String.format("Chào %s,\n\nĐơn xin nghỉ từ %s đến %s của bạn đã được ghi nhận và đang chờ xử lý."
                ,leaveRequestCreatedEvent.getMakerName(), leaveRequestCreatedEvent.getStartTime(), leaveRequestCreatedEvent.getEndTime()));
        mailSender.send(mailMessage);
        log.info("[Email Consumer] Sent email to {}", leaveRequestCreatedEvent.getMakerEmail());
    }
    @KafkaListener(topics = KafkaTopicConfig.LEAVE_REQUEST_AUTO_CANCEL_TOPIC,groupId = "email-service-group")
    public void leaveRequestAutoCancelEvent(LeaveRequestCreatedEvent leaveRequestCreatedEvent) {
        SimpleMailMessage mailMessage = new SimpleMailMessage();
        mailMessage.setTo(leaveRequestCreatedEvent.getMakerEmail());
        mailMessage.setSubject("Xử lý các đơn không duyệt trong ngày");
        mailMessage.setText(String.format("Chào %s,\n\nĐơn xin nghỉ từ %s đến %s của bạn đã đã bị cancel."
                ,leaveRequestCreatedEvent.getMakerName(), leaveRequestCreatedEvent.getStartTime(), leaveRequestCreatedEvent.getEndTime()));
        mailSender.send(mailMessage);
        log.info("[Email Consumer] Sent email to {}", leaveRequestCreatedEvent.getMakerEmail());
    }
}
