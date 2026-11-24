-- V2's backfill regex stopped at the first ':' and stored only the first group of bracketed IPv6
-- literals (e.g. "2606" for http://[2606:4700::1111]/). Recompute those rows.
UPDATE monitors
   SET target_host = lower(substring(target_url from '^[a-z]+://\[([0-9A-Fa-f:.]+)\]'))
 WHERE target_url ~ '^[a-z]+://\[';
