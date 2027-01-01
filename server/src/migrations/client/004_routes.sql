-- Each responder's latest way to the officer, only while the alarm is active. Shared here by all server
-- copies. Unlogged like positions, for the same reason. No references, so that writing here never locks an alarm.
create unlogged table routes (
  alarm_id uuid not null,
  account_id uuid not null,
  asked_at timestamptz not null,
  found_at timestamptz,
  seconds integer,
  metres integer,
  line text,
  walk boolean,
  primary key (alarm_id, account_id)
);
