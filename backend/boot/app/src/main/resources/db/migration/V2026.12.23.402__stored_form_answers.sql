-- Whether the stored inputs hold the answers of the workflow's input form as JSON objects. A start from them is
-- refused, never run as plain text, once the workflow has no form any more.
ALTER TABLE batch_run ADD COLUMN form_input boolean NOT NULL DEFAULT false;
ALTER TABLE workflow_schedule ADD COLUMN form_input boolean NOT NULL DEFAULT false;
