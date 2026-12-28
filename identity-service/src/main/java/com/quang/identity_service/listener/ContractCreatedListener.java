package com.quang.identity_service.listener;

import com.quang.identity_service.configuration.KafkaTopicConfig;
import com.quang.identity_service.event.ContractCreatedEvent;
import com.quang.identity_service.event.TemplateUploadedEvent;
import com.quang.identity_service.service.Contract.ContractGenerationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@RequiredArgsConstructor
@Slf4j
public class ContractCreatedListener {
    private final ContractGenerationService contractGenerationService;
    private final KafkaTemplate<String, String> kafkaTemplate;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onContractCreated(ContractCreatedEvent event) {
        String id = String.valueOf(event.contractId());
        kafkaTemplate.send(KafkaTopicConfig.CONTRACT_GENERATION_TOPIC,id,id)
                .whenComplete((r, ex) -> {
            if (ex != null) {
                log.error("Gửi Kafka thất bại cho contract {}", event.contractId(), ex);
            }
            log.info("Gửi Kafka thành công cho contract {}", event.contractId());
        });
    }
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onTemplateCreated(TemplateUploadedEvent event) {
        contractGenerationService.uploadTemplateFile(event);
    }
}




















































































































































