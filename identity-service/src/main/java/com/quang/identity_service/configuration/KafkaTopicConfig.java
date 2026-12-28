package com.quang.identity_service.configuration;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

@Configuration
public class KafkaTopicConfig {
    public static final String LEAVE_REQUEST_CREATED_TOPIC = "leave_request_created_topic";
    @Bean
    public NewTopic leaveRequestCreatedTopic() {
        return TopicBuilder.name(LEAVE_REQUEST_CREATED_TOPIC)
                .partitions(3)
                .replicas(1)
                .config("min.insync.replicas","1")
                .build();
    }
    public static final String LEAVE_REQUEST_AUTO_CANCEL_TOPIC = "leave_request_auto_cancel_topic";
    @Bean
    public NewTopic leaveRequestAutuCancelTopic() {
        return TopicBuilder.name(LEAVE_REQUEST_AUTO_CANCEL_TOPIC)
                .partitions(3)
                .replicas(1)
                .config("min.insync.replicas","1")
                .build();
    }
    public static final String LEAVE_REQUEST_APPROVE_TOPIC = "leave_request_aprrove_topic";
    @Bean
    public NewTopic leaveRequestApproveTopic() {
        return  TopicBuilder.name(LEAVE_REQUEST_APPROVE_TOPIC)
                .partitions(3)
                .replicas(1)
                .config("min.insync.replicas","1")
                .build();
    }
    public static final String CONTRACT_GENERATION_TOPIC ="contract_generation_topic";
   @Bean
    NewTopic contractTopic() {
       return TopicBuilder.name(CONTRACT_GENERATION_TOPIC)
               .partitions(5)
               .replicas(1)
               .config("min.insync.replicas","1")
               .build();
   }
}
