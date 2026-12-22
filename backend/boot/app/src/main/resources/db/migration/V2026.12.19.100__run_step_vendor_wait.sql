-- run_step vendor wait: where the clip provider says a running remote step waits (queue place, machine start, rendering,
-- no free machine) and the estimate in seconds, as last reported on a heartbeat of the step's current delivery.
-- All null while nothing was reported; a new delivery's pickup clears them. Only the run page reads them.
ALTER TABLE run_step
    ADD COLUMN vendor_wait_phase text
        CHECK (vendor_wait_phase IN ('in_queue', 'starting_machine', 'no_capacity', 'rendering')),
    ADD COLUMN vendor_wait_queue_position integer CHECK (vendor_wait_queue_position >= 0),
    ADD COLUMN vendor_wait_eta_min_seconds integer CHECK (vendor_wait_eta_min_seconds >= 0),
    ADD COLUMN vendor_wait_eta_max_seconds integer CHECK (vendor_wait_eta_max_seconds >= 0),
    ADD COLUMN vendor_wait_reported_at timestamptz;
