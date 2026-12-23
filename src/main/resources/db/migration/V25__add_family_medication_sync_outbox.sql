ALTER TABLE `notification_outbox`
    MODIFY COLUMN `notification_log_id` bigint NULL COMMENT 'Notification log ID',
    ADD COLUMN `sync_family_id` bigint NULL COMMENT 'Receiver family link ID for medication sync',
    ADD COLUMN `sync_device_id` bigint NULL COMMENT 'Receiver device ID for medication sync';
