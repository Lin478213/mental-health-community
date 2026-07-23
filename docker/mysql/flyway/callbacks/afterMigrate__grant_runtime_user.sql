GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.outbox_event TO '${app_user}'@'%';
GRANT SELECT, INSERT ON `${app_database}`.audit_log TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.stored_file TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.scheduled_task_run TO '${app_user}'@'%';
