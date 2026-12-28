--liquibase formatted sql

--changeset quang:002-alter-client-key-public-key-to-text
ALTER TABLE `client_key` MODIFY COLUMN `public_key` TEXT DEFAULT NULL;
--rollback ALTER TABLE `client_key` MODIFY COLUMN `public_key` VARCHAR(255) DEFAULT NULL;
