-- The fields a member fills in to start a workflow; null means the workflow starts from one text or one upload.
ALTER TABLE workflow ADD COLUMN input_form jsonb;
ALTER TABLE workflow ADD CONSTRAINT ck_workflow_input_form
    CHECK (input_form IS NULL OR jsonb_typeof(input_form) = 'array');

-- The checked answers of a run by field key, read by steps as {input:key}; null for a run without a form.
ALTER TABLE workflow_run ADD COLUMN input_values jsonb;
ALTER TABLE workflow_run ADD CONSTRAINT ck_workflow_run_input_values
    CHECK (input_values IS NULL OR jsonb_typeof(input_values) = 'object');
