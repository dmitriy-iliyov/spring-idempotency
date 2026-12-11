-- When the ride was cancelled; NULL while the ride remains active.
ALTER TABLE rides
    ADD COLUMN cancelled_at TIMESTAMPTZ;
