--liquibase formatted sql

--changeset quang:003-add-keycloak-sub-to-user
ALTER TABLE `user`
    ADD COLUMN `keycloak_id` VARCHAR(64) DEFAULT NULL,
    ADD UNIQUE KEY `uk_user_keycloak_id` (`keycloak_id`);
--rollback ALTER TABLE `user` DROP INDEX `uk_user_keycloak_id`, DROP COLUMN `keycloak_id`;