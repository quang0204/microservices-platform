--liquibase formatted sql

--changeset quang:003-harden-document-workflow
ALTER TABLE `generated_document`
  ADD COLUMN `business_status` varchar(40) NOT NULL DEFAULT 'PENDING_PROCESSING' AFTER `snapshot_sha256`,
  ADD COLUMN `processing_status` varchar(40) NOT NULL DEFAULT 'QUEUED' AFTER `business_status`;

UPDATE `generated_document`
SET `business_status` = CASE
      WHEN `status` IN ('READY_FOR_APPROVAL', 'APPROVED', 'REJECTED', 'RELEASED', 'CANCELLED') THEN `status`
      ELSE 'PENDING_PROCESSING'
    END,
    `processing_status` = CASE
      WHEN `status` IN ('READY_FOR_APPROVAL', 'APPROVED', 'REJECTED', 'RELEASED') THEN 'COMPLETED'
      WHEN `status` = 'CANCELLED' THEN 'QUEUED'
      ELSE `status`
    END;

ALTER TABLE `generated_document`
  DROP INDEX `idx_gen_doc_status_updated`,
  DROP INDEX `idx_gen_doc_owner_status`,
  DROP COLUMN `status`,
  ADD KEY `idx_gen_doc_status_updated` (`business_status`, `processing_status`, `updated_at`),
  ADD KEY `idx_gen_doc_owner_status` (`owner_user_id`, `business_status`);

ALTER TABLE `conversion_job`
  ADD COLUMN `fencing_token` bigint NOT NULL DEFAULT 0 AFTER `max_attempts`,
  ADD COLUMN `error_category` varchar(40) DEFAULT NULL AFTER `lease_until`,
  ADD COLUMN `failed_stage` varchar(40) DEFAULT NULL AFTER `error_category`,
  ADD COLUMN `last_error_code` varchar(64) DEFAULT NULL AFTER `failed_stage`;
--rollback ALTER TABLE `conversion_job` DROP COLUMN `last_error_code`, DROP COLUMN `failed_stage`, DROP COLUMN `error_category`, DROP COLUMN `fencing_token`;
--rollback ALTER TABLE `generated_document` ADD COLUMN `status` varchar(40) NOT NULL DEFAULT 'QUEUED' AFTER `snapshot_sha256`, DROP INDEX `idx_gen_doc_status_updated`, DROP INDEX `idx_gen_doc_owner_status`, DROP COLUMN `processing_status`, DROP COLUMN `business_status`, ADD KEY `idx_gen_doc_status_updated` (`status`, `updated_at`), ADD KEY `idx_gen_doc_owner_status` (`owner_user_id`, `status`);
