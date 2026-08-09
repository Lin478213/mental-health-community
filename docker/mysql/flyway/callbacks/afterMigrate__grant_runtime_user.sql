-- The application account has no schema-wide privileges. Keep this explicit so
-- future tables must be reviewed before application code can access them.
REVOKE IF EXISTS SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.* FROM '${app_user}'@'%';

GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.anonymous_chat_request TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.anonymous_conversation TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.anonymous_identity_link TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.anonymous_message TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.anonymous_participant TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.app_user TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.appointment TO '${app_user}'@'%';
-- Revoke table-level grants explicitly: reducing a later GRANT does not remove
-- privileges left by an earlier callback revision.
REVOKE IF EXISTS UPDATE, DELETE ON `${app_database}`.assessment_ai_call FROM '${app_user}'@'%';
REVOKE IF EXISTS INSERT, UPDATE, DELETE ON `${app_database}`.assessment_option FROM '${app_user}'@'%';
REVOKE IF EXISTS INSERT, UPDATE, DELETE ON `${app_database}`.assessment_question FROM '${app_user}'@'%';
REVOKE IF EXISTS INSERT, UPDATE, DELETE ON `${app_database}`.assessment_scale FROM '${app_user}'@'%';
REVOKE IF EXISTS INSERT, UPDATE, DELETE ON `${app_database}`.assessment_scale_version FROM '${app_user}'@'%';
REVOKE IF EXISTS DELETE ON `${app_database}`.assessment_submission FROM '${app_user}'@'%';
GRANT SELECT, INSERT ON `${app_database}`.assessment_ai_call TO '${app_user}'@'%';
GRANT SELECT ON `${app_database}`.assessment_option TO '${app_user}'@'%';
GRANT SELECT ON `${app_database}`.assessment_question TO '${app_user}'@'%';
GRANT SELECT ON `${app_database}`.assessment_scale TO '${app_user}'@'%';
GRANT SELECT ON `${app_database}`.assessment_scale_version TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE ON `${app_database}`.assessment_submission TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.comment TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.consultation_message TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.consultation_record TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.consultation_review TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.consultation_session TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.counselor_application TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.counselor_application_expertise TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.counselor_credential TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.counselor_expertise TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.counselor_profile TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.counselor_schedule_override TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.counselor_schedule_rule TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.counselor_slot TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.crisis_event TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.crisis_event_note TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.detection_hit TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.detection_rule TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.direct_conversation TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.direct_conversation_participant TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.direct_message TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.direct_message_request TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.emotion TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.event_consumption TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.expertise TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.identity_unlock_grant TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.identity_unlock_request TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.identity_unlock_view TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.message_report TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.moderation_action TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.moderation_case TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.notification TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.outbox_event TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.permission TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.post TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.post_emotion TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.post_favorite TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.post_image TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.post_like TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.post_topic TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.refresh_session TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.report TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.role TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.role_permission TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.scheduled_task_run TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.stored_file TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.temporary_password_reset TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.topic TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.user_block TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.user_follow TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.user_role TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.user_sanction TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${app_database}`.volunteer_application TO '${app_user}'@'%';

-- Audit records are append-only for the application. Migration history is
-- intentionally inaccessible to the runtime account.
GRANT SELECT, INSERT ON `${app_database}`.audit_log TO '${app_user}'@'%';
