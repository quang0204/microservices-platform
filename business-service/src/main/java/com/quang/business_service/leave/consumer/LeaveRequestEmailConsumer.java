package com.quang.business_service.leave.consumer;

import com.quang.business_service.config.KafkaTopicConfig;
import com.quang.business_service.leave.dto.request.LeaveRequestCreatedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class LeaveRequestEmailConsumer {
    private final JavaMailSender mailSender;

    @KafkaListener(topics = KafkaTopicConfig.LEAVE_REQUEST_CREATED_TOPIC, groupId = "email-service-group")
    public void leaveRequestCreatedEvent(LeaveRequestCreatedEvent leaveRequestCreatedEvent) {
        sendEmailSafely(
                leaveRequestCreatedEvent.getMakerEmail(),
                "Đơn xin nghỉ của bạn đã được gửi",
                String.format("Chào %s,\n\nĐơn xin nghỉ từ %s đến %s của bạn đã được ghi nhận và đang chờ xử lý.",
                        leaveRequestCreatedEvent.getMakerName(),
                        leaveRequestCreatedEvent.getStartTime(),
                        leaveRequestCreatedEvent.getEndTime()));
    }

    @KafkaListener(topics = KafkaTopicConfig.LEAVE_REQUEST_AUTO_CANCEL_TOPIC, groupId = "email-service-group")
    public void leaveRequestAutoCancelEvent(LeaveRequestCreatedEvent leaveRequestCreatedEvent) {
        sendEmailSafely(
                leaveRequestCreatedEvent.getMakerEmail(),
                "Xử lý các đơn không duyệt trong ngày",
                String.format("Chào %s,\n\nĐơn xin nghỉ từ %s đến %s của bạn đã bị cancel.",
                        leaveRequestCreatedEvent.getMakerName(),
                        leaveRequestCreatedEvent.getStartTime(),
                        leaveRequestCreatedEvent.getEndTime()));
    }

    private void sendEmailSafely(String to, String subject, String text) {
        if (to == null || to.isBlank()) {
            return;
        }
        try {
            SimpleMailMessage mailMessage = new SimpleMailMessage();
            mailMessage.setTo(to);
            mailMessage.setSubject(subject);
            mailMessage.setText(text);
            mailSender.send(mailMessage);
            log.info("[Email Consumer] Sent email to {}", to);
        } catch (MailException ex) {
            log.warn("[Email Consumer] Failed to send email to {}: {}", to, ex.getMessage());
        }
    }
}
