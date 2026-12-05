-- Who triggered a human-initiated saga step (e.g. an operator's manual retry). NULL for automatic transitions.
ALTER TABLE saga_events ADD COLUMN actor VARCHAR(100) NULL;
