-- The link to PlateWatch. No row: CivicMAPS has not set it up for this client.
create table platewatch_link (
  only_row boolean primary key default true check (only_row),
  url text not null,
  -- Sealed like the administrators' authenticator secrets.
  key_sealed text not null,
  enabled boolean not null default false,
  heard_at timestamptz,
  -- Numbers of officers with an open Code 1 in PlateWatch and no account here.
  unknown text[] not null default '{}',
  -- One server at a time talks to PlateWatch.
  held_by uuid,
  held_until timestamptz not null default '-infinity'
);

-- Alarms shared with PlateWatch, until it knows that they ended.
create table platewatch_alarms (
  alarm_id uuid primary key references alarms (id),
  told_at timestamptz
);
create index platewatch_alarms_open on platewatch_alarms (alarm_id) where told_at is null;

-- PlateWatch's Code 1s and the alarm each belongs to.
create table platewatch_alerts (
  alert_id text primary key,
  alarm_id uuid not null references platewatch_alarms (alarm_id)
);
create index platewatch_alerts_alarm on platewatch_alerts (alarm_id);

alter table alarms
  drop constraint alarms_raised_by_check,
  drop constraint alarms_outcome_check,
  drop constraint alarms_check,
  drop constraint alarms_check1,
  add constraint alarms_raised_by_check check (raised_by in ('button', 'volume', 'platewatch')),
  add constraint alarms_outcome_check check (outcome in ('threat_resolved', 'false_alarm', 'activated_in_error', 'closed_by_administrator', 'closed_in_platewatch')),
  -- Nobody with an account here ended one that was closed in PlateWatch.
  add constraint alarms_check check ((ended_at is null) = (outcome is null) and (ended_by is null) = (ended_at is null or outcome = 'closed_in_platewatch')),
  add constraint alarms_check1 check ((note is null) = (outcome is null or outcome not in ('closed_by_administrator', 'closed_in_platewatch')));
