package com.quang.business_service.document.worker;

import com.quang.business_service.document.entity.OutboxEvent;
import com.quang.business_service.document.enums.OutboxStatus;
import com.quang.business_service.document.observability.DocumentMetrics;
import com.quang.business_service.document.repository.OutboxEventRepository;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.experimental.NonFinal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

// Transactional Outbox Relay: tách DB lease ngắn khỏi Kafka network I/O để không giữ row lock / HikariCP connection
@Component
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class OutboxRelayScheduler {

    static final int BATCH_SIZE = 10;
    static final int MAX_RETRIES = 8;

    OutboxEventRepository outboxEventRepository;
    KafkaTemplate<String, Object> kafkaTemplate;
    TransactionTemplate transactionTemplate;

    @NonFinal
    @Autowired(required = false)
    DocumentMetrics documentMetrics;

    @Scheduled(fixedDelayString = "${document.outbox.poll-delay-ms:2000}")
    public void relayPendingEvents() {
        // 1. Transaction ngắn: claim batch bằng FOR UPDATE SKIP LOCKED và đẩy nextRetryAt +30s làm lease tạm
        List<OutboxEvent> claimed = transactionTemplate.execute(status -> {
            LocalDateTime now = LocalDateTime.now();
            List<OutboxEvent> due = outboxEventRepository.findDuePendingEventsForUpdate(now, BATCH_SIZE);
            for (OutboxEvent event : due) {
                event.setNextRetryAt(now.plusSeconds(30));
            }
            return outboxEventRepository.saveAll(due);
        });
        if (claimed == null || claimed.isEmpty()) {
            return;
        }

        // 2. Gửi Kafka NGOÀI DB transaction để không ôm connection/lock khi Kafka chậm
        for (OutboxEvent event : claimed) {
            try {
                kafkaTemplate.send(event.getTopic(), event.getEventKey(), event.getPayload())
                        .get(3, TimeUnit.SECONDS);
                markPublished(event.getId());
            } catch (Exception ex) {
                if (documentMetrics != null) {
                    documentMetrics.recordOutboxPublishFailure();
                }
                markRetryOrFailed(event.getId(), ex.getMessage());
            }
        }
    }

    private void markPublished(Long eventId) {
        transactionTemplate.executeWithoutResult(status -> outboxEventRepository.findById(eventId).ifPresent(e -> {
            e.setStatus(OutboxStatus.PUBLISHED);
            e.setPublishedAt(LocalDateTime.now());
            e.setLastError(null);
            outboxEventRepository.save(e);
        }));
    }

    private void markRetryOrFailed(Long eventId, String errorMsg) {
        transactionTemplate.executeWithoutResult(status -> outboxEventRepository.findById(eventId).ifPresent(e -> {
            int retries = e.getRetryCount() + 1;
            e.setRetryCount(retries);
            e.setLastError(truncate(errorMsg, 950));
            if (retries >= MAX_RETRIES) {
                e.setStatus(OutboxStatus.FAILED);
                log.error("[OutboxRelay] Sự kiện id={} vượt quá số lần thử lại trên topic={}: {}",
                        e.getId(), e.getTopic(), errorMsg);
            } else {
                long backoffSeconds = 10L * (1L << Math.min(retries - 1, 5));
                e.setNextRetryAt(LocalDateTime.now().plusSeconds(backoffSeconds));
                log.warn("[OutboxRelay] Thử lại lần {}/{} cho sự kiện id={} sau {} giây", retries, MAX_RETRIES, e.getId(), backoffSeconds);
            }
            outboxEventRepository.save(e);
        }));
    }

    private String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
