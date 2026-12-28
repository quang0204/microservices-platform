package com.quang.business_service.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig {
    public static final String LEAVE_REQUEST_CREATED_TOPIC = "leave_request_created_topic";
    public static final String LEAVE_REQUEST_AUTO_CANCEL_TOPIC = "leave_request_auto_cancel_topic";
    public static final String LEAVE_REQUEST_APPROVE_TOPIC = "leave_request_aprrove_topic";
    public static final String DOC_GENERATION_TOPIC = "doc_generation_requested_topic";
    public static final String DOC_PDF_CONVERSION_TOPIC = "doc_pdf_conversion_requested_topic";

    @Value("${kafka.topic.replicas:1}")
    private int replicas;

    @Value("${kafka.topic.min-insync-replicas:1}")
    private String minInsyncReplicas;

    @Bean
    public NewTopic leaveRequestCreatedTopic() {
        return TopicBuilder.name(LEAVE_REQUEST_CREATED_TOPIC)
                .partitions(3).replicas(replicas).config("min.insync.replicas", minInsyncReplicas).build();
    }

    @Bean
    public NewTopic leaveRequestAutoCancelTopic() {
        return TopicBuilder.name(LEAVE_REQUEST_AUTO_CANCEL_TOPIC)
                .partitions(3).replicas(replicas).config("min.insync.replicas", minInsyncReplicas).build();
    }

    @Bean
    public NewTopic leaveRequestApproveTopic() {
        return TopicBuilder.name(LEAVE_REQUEST_APPROVE_TOPIC)
                .partitions(3).replicas(replicas).config("min.insync.replicas", minInsyncReplicas).build();
    }

    @Bean
    public NewTopic docGenerationTopic() {
        return TopicBuilder.name(DOC_GENERATION_TOPIC)
                .partitions(5).replicas(replicas).config("min.insync.replicas", minInsyncReplicas).build();
    }

    @Bean
    public NewTopic docPdfConversionTopic() {
        return TopicBuilder.name(DOC_PDF_CONVERSION_TOPIC)
                .partitions(5).replicas(replicas).config("min.insync.replicas", minInsyncReplicas).build();
    }
}
