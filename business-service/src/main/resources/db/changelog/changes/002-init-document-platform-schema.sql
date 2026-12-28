--liquibase formatted sql

--changeset quang:002-create-document-platform-schema
CREATE TABLE `document_template` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `doc_type_code` varchar(64) NOT NULL,
  `name` varchar(255) NOT NULL,
  `description` varchar(500) DEFAULT NULL,
  `version_no` int NOT NULL,
  `status` varchar(32) NOT NULL DEFAULT 'DRAFT',
  `requires_approval` bit(1) NOT NULL DEFAULT b'1',
  `rule_key` varchar(128) DEFAULT NULL,
  `rule_config_json` json DEFAULT NULL,
  `s3_bucket` varchar(128) NOT NULL,
  `s3_key` varchar(512) NOT NULL,
  `original_file_name` varchar(255) NOT NULL,
  `file_size` bigint NOT NULL,
  `checksum_sha256` varchar(64) NOT NULL,
  `placeholders_json` json DEFAULT NULL,
  `created_by` varchar(64) DEFAULT NULL,
  `published_by` varchar(64) DEFAULT NULL,
  `published_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_document_template_code_ver` (`doc_type_code`, `version_no`),
  KEY `idx_document_template_code_status` (`doc_type_code`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `generated_document` (
  `id` varchar(36) NOT NULL,
  `document_no` varchar(64) NOT NULL,
  `idempotency_key` varchar(128) NOT NULL,
  `payload_hash` varchar(64) NOT NULL,
  `template_id` bigint DEFAULT NULL,
  `doc_type_code` varchar(64) NOT NULL,
  `requires_approval` bit(1) NOT NULL DEFAULT b'1',
  `business_ref_id` varchar(128) NOT NULL,
  `owner_user_id` varchar(64) NOT NULL,
  `request_payload_json` json NOT NULL,
  `snapshot_payload_json` json DEFAULT NULL,
  `snapshot_sha256` varchar(64) DEFAULT NULL,
  `status` varchar(40) NOT NULL,
  `docx_s3_key` varchar(512) DEFAULT NULL,
  `docx_checksum_sha256` varchar(64) DEFAULT NULL,
  `docx_file_size` bigint DEFAULT NULL,
  `pdf_s3_key` varchar(512) DEFAULT NULL,
  `pdf_checksum_sha256` varchar(64) DEFAULT NULL,
  `pdf_file_size` bigint DEFAULT NULL,
  `pdf_page_count` int DEFAULT NULL,
  `renderer_version` varchar(64) DEFAULT NULL,
  `converter_version` varchar(64) DEFAULT NULL,
  `error_code` varchar(64) DEFAULT NULL,
  `error_message` varchar(1000) DEFAULT NULL,
  `correlation_id` varchar(64) DEFAULT NULL,
  `created_by_id` varchar(64) NOT NULL,
  `created_by_username` varchar(255) DEFAULT NULL,
  `approved_by_id` varchar(64) DEFAULT NULL,
  `approved_by_username` varchar(255) DEFAULT NULL,
  `approval_comment` varchar(1000) DEFAULT NULL,
  `approved_at` datetime(6) DEFAULT NULL,
  `released_by_id` varchar(64) DEFAULT NULL,
  `released_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_gen_doc_no` (`document_no`),
  UNIQUE KEY `uk_gen_doc_idempotency_key` (`idempotency_key`),
  KEY `idx_gen_doc_business_ref` (`business_ref_id`, `created_at`),
  KEY `idx_gen_doc_status_updated` (`status`, `updated_at`),
  KEY `idx_gen_doc_owner_status` (`owner_user_id`, `status`),
  CONSTRAINT `fk_gen_doc_template` FOREIGN KEY (`template_id`) REFERENCES `document_template` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `conversion_job` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `document_id` varchar(36) NOT NULL,
  `job_type` varchar(32) NOT NULL,
  `status` varchar(32) NOT NULL,
  `attempt_count` int NOT NULL DEFAULT 0,
  `max_attempts` int NOT NULL DEFAULT 5,
  `next_retry_at` datetime(6) NOT NULL,
  `lease_owner` varchar(128) DEFAULT NULL,
  `lease_until` datetime(6) DEFAULT NULL,
  `last_error` varchar(1000) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_conv_job_poll` (`job_type`, `status`, `next_retry_at`),
  KEY `idx_conv_job_lease` (`status`, `lease_until`),
  KEY `idx_conv_job_doc` (`document_id`, `job_type`),
  CONSTRAINT `fk_conv_job_doc` FOREIGN KEY (`document_id`) REFERENCES `generated_document` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `document_audit_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `correlation_id` varchar(64) DEFAULT NULL,
  `actor_id` varchar(64) NOT NULL,
  `actor_username` varchar(255) DEFAULT NULL,
  `action` varchar(64) NOT NULL,
  `target_type` varchar(64) NOT NULL,
  `target_id` varchar(64) NOT NULL,
  `detail_json` json DEFAULT NULL,
  `ip_address` varchar(64) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_doc_audit_target` (`target_type`, `target_id`, `created_at`),
  KEY `idx_doc_audit_actor` (`actor_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `outbox_event` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `aggregate_type` varchar(64) NOT NULL,
  `aggregate_id` varchar(64) NOT NULL,
  `topic` varchar(128) NOT NULL,
  `event_key` varchar(128) NOT NULL,
  `payload_json` json NOT NULL,
  `status` varchar(32) NOT NULL DEFAULT 'PENDING',
  `retry_count` int NOT NULL DEFAULT 0,
  `next_retry_at` datetime(6) NOT NULL,
  `last_error` varchar(1000) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `published_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_outbox_poll` (`status`, `next_retry_at`),
  KEY `idx_outbox_agg` (`aggregate_type`, `aggregate_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
--rollback DROP TABLE IF EXISTS `outbox_event`;
--rollback DROP TABLE IF EXISTS `document_audit_log`;
--rollback DROP TABLE IF EXISTS `conversion_job`;
--rollback DROP TABLE IF EXISTS `generated_document`;
--rollback DROP TABLE IF EXISTS `document_template`;
