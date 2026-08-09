ALTER TABLE assessment_submission
    DROP CHECK chk_assessment_interpretation_status,
    ADD CONSTRAINT chk_assessment_interpretation_status
        CHECK (interpretation_status IN ('PENDING', 'INTERPRETING', 'READY', 'FALLBACK', 'FAILED'));
