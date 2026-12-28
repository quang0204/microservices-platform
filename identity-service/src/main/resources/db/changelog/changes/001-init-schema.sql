--liquibase formatted sql

--changeset quang:001-create-identity-tables
CREATE TABLE `user` (
  `id` varchar(255) NOT NULL,
  `dob` date DEFAULT NULL,
  `first_name` varchar(255) DEFAULT NULL,
  `last_name` varchar(255) DEFAULT NULL,
  `name` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `password` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `role` (
  `name` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `description` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `permission` (
  `name` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `description` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `user_roles` (
  `user_id` varchar(255) NOT NULL,
  `roles_name` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  PRIMARY KEY (`user_id`, `roles_name`),
  KEY `idx_user_roles_role` (`roles_name`),
  CONSTRAINT `fk_user_roles_user` FOREIGN KEY (`user_id`) REFERENCES `user` (`id`),
  CONSTRAINT `fk_user_roles_role` FOREIGN KEY (`roles_name`) REFERENCES `role` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `role_permissions` (
  `role_name` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `permissions_name` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  PRIMARY KEY (`role_name`, `permissions_name`),
  KEY `idx_role_permissions_perm` (`permissions_name`),
  CONSTRAINT `fk_role_permissions_role` FOREIGN KEY (`role_name`) REFERENCES `role` (`name`),
  CONSTRAINT `fk_role_permissions_perm` FOREIGN KEY (`permissions_name`) REFERENCES `permission` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
--rollback DROP TABLE IF EXISTS `role_permissions`;
--rollback DROP TABLE IF EXISTS `user_roles`;
--rollback DROP TABLE IF EXISTS `permission`;
--rollback DROP TABLE IF EXISTS `role`;
--rollback DROP TABLE IF EXISTS `user`;

--changeset quang:001-create-client-key-table
CREATE TABLE `client_key` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active` bit(1) NOT NULL,
  `client_id` varchar(255) DEFAULT NULL,
  `expired_at` datetime(6) DEFAULT NULL,
  `key_id` varchar(255) DEFAULT NULL,
  `public_key` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
--rollback DROP TABLE IF EXISTS `client_key`;

--changeset quang:001-create-contract-tables
CREATE TABLE `template_file` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active` bit(1) NOT NULL,
  `created_date` datetime(6) DEFAULT NULL,
  `file_name` varchar(255) DEFAULT NULL,
  `original_file_name` varchar(255) DEFAULT NULL,
  `s3_key` varchar(255) DEFAULT NULL,
  `size` bigint DEFAULT NULL,
  `template_status` enum('ACTIVE','FAILED','UPLOADING') DEFAULT NULL,
  `uploader_by_id` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_template_file_uploader` (`uploader_by_id`),
  CONSTRAINT `fk_template_file_uploader` FOREIGN KEY (`uploader_by_id`) REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `contact` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `pdf_s3_key` varchar(255) DEFAULT NULL,
  `contract_code` varchar(255) DEFAULT NULL,
  `contract_name` varchar(255) DEFAULT NULL,
  `contract_status` enum('COMPLETED','FAILED','PENDING','PROCESSING') DEFAULT NULL,
  `created_date` datetime(6) DEFAULT NULL,
  `custom_data` json DEFAULT NULL,
  `error_message` varchar(255) DEFAULT NULL,
  `updated_date` datetime(6) DEFAULT NULL,
  `template_file_id` bigint DEFAULT NULL,
  `user_id` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_contact_template_file` (`template_file_id`),
  KEY `idx_contact_user` (`user_id`),
  CONSTRAINT `fk_contact_template_file` FOREIGN KEY (`template_file_id`) REFERENCES `template_file` (`id`),
  CONSTRAINT `fk_contact_user` FOREIGN KEY (`user_id`) REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `contract_job` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `created_date` datetime(6) DEFAULT NULL,
  `error_message` varchar(255) DEFAULT NULL,
  `status` enum('COMPLETED','FAILED','PENDING','PROCESSING') DEFAULT NULL,
  `updated_date` datetime(6) DEFAULT NULL,
  `contract_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_contract_job_contract` (`contract_id`),
  CONSTRAINT `fk_contract_job_contract` FOREIGN KEY (`contract_id`) REFERENCES `contact` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
--rollback DROP TABLE IF EXISTS `contract_job`;
--rollback DROP TABLE IF EXISTS `contact`;
--rollback DROP TABLE IF EXISTS `template_file`;

--changeset quang:001-create-excel-tables
CREATE TABLE `data_excel` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `amount` decimal(38,2) DEFAULT NULL,
  `email` varchar(255) DEFAULT NULL,
  `excel_id` bigint DEFAULT NULL,
  `name` varchar(255) DEFAULT NULL,
  `status` varchar(255) DEFAULT NULL,
  `transaction_date` date DEFAULT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `data_excel_error` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) DEFAULT NULL,
  `error_reason` varchar(255) DEFAULT NULL,
  `job_id` bigint DEFAULT NULL,
  `raw_data` varchar(255) DEFAULT NULL,
  `row_index` int DEFAULT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `excel_check_point` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `created_date` datetime(6) DEFAULT NULL,
  `excel_status` enum('COMPLETE','FAILED','IN_PROGRESS') DEFAULT NULL,
  `file_hash` varchar(255) DEFAULT NULL,
  `file_name` varchar(255) DEFAULT NULL,
  `last_row_number` int DEFAULT NULL,
  `total_rows` int DEFAULT NULL,
  `updated_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `export_file` (
  `id` varchar(255) NOT NULL,
  `created_at` datetime(6) DEFAULT NULL,
  `file_name` varchar(255) DEFAULT NULL,
  `s3_key` varchar(255) DEFAULT NULL,
  `created_by_id` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_export_file_created_by` (`created_by_id`),
  CONSTRAINT `fk_export_file_created_by` FOREIGN KEY (`created_by_id`) REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
--rollback DROP TABLE IF EXISTS `export_file`;
--rollback DROP TABLE IF EXISTS `excel_check_point`;
--rollback DROP TABLE IF EXISTS `data_excel_error`;
--rollback DROP TABLE IF EXISTS `data_excel`;

--changeset quang:001-create-leave-and-schedule-tables
CREATE TABLE `job_schedule_config` (
  `job_name` varchar(255) NOT NULL,
  `enabled` bit(1) NOT NULL,
  `schedule_date` date DEFAULT NULL,
  `schedule_day_of_week` enum('FRIDAY','MONDAY','SATURDAY','SUNDAY','THURSDAY','TUESDAY','WEDNESDAY') DEFAULT NULL,
  `schedule_time` time DEFAULT NULL,
  `schedule_type` enum('DAILY','ONCE','WEEKLY') DEFAULT NULL,
  `scheduled_updated_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`job_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `leave_request` (
  `id` varchar(255) NOT NULL,
  `comment` text,
  `created_at` datetime(6) DEFAULT NULL,
  `end_time` date DEFAULT NULL,
  `leave_type` enum('HOLIDAY','WEEKEND') DEFAULT NULL,
  `reason` text,
  `start_time` date DEFAULT NULL,
  `status` enum('APPROVED','CANCELED','PENDING','REJECTED') DEFAULT NULL,
  `updated_at` datetime(6) DEFAULT NULL,
  `checker_id` varchar(255) DEFAULT NULL,
  `created_by_id` varchar(255) DEFAULT NULL,
  `maker_id` varchar(255) DEFAULT NULL,
  `updated_by_id` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_leave_request_checker` (`checker_id`),
  KEY `idx_leave_request_created_by` (`created_by_id`),
  KEY `idx_leave_request_maker` (`maker_id`),
  KEY `idx_leave_request_updated_by` (`updated_by_id`),
  CONSTRAINT `fk_leave_request_maker` FOREIGN KEY (`maker_id`) REFERENCES `user` (`id`),
  CONSTRAINT `fk_leave_request_checker` FOREIGN KEY (`checker_id`) REFERENCES `user` (`id`),
  CONSTRAINT `fk_leave_request_created_by` FOREIGN KEY (`created_by_id`) REFERENCES `user` (`id`),
  CONSTRAINT `fk_leave_request_updated_by` FOREIGN KEY (`updated_by_id`) REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
--rollback DROP TABLE IF EXISTS `leave_request`;
--rollback DROP TABLE IF EXISTS `job_schedule_config`;
