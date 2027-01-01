-- Changes to alarms take turns by locking this row. The number rises with each one, so a phone can
-- tell an old list from a new one.
create table alarm_state (
  only_row boolean primary key default true check (only_row),
  revision bigint not null default 0
);
insert into alarm_state default values;

-- No location, ever.
create table alarms (
  id uuid primary key default gen_random_uuid(),
  account_id uuid not null references accounts (id),
  -- Chosen by the phone, so sending an alarm again finds the first one.
  phone_id uuid not null,
  raised_by text not null check (raised_by in ('button', 'volume')),
  raised_at timestamptz not null default clock_timestamp(),
  ended_at timestamptz,
  outcome text check (outcome in ('threat_resolved', 'false_alarm', 'activated_in_error', 'closed_by_administrator')),
  -- The officer, or the administrator who closed it.
  ended_by uuid references accounts (id),
  -- An administrator's reason for closing.
  note text,
  unique (account_id, phone_id),
  check ((ended_at is null) = (outcome is null) and (ended_at is null) = (ended_by is null)),
  check ((note is null) = (outcome is distinct from 'closed_by_administrator'))
);
create unique index alarms_one_active on alarms (account_id) where ended_at is null;
create index alarms_newest on alarms (raised_at desc);
create index alarms_ended on alarms (ended_at);

create table acknowledgements (
  alarm_id uuid not null references alarms (id),
  account_id uuid not null references accounts (id),
  at timestamptz not null default clock_timestamp(),
  primary key (alarm_id, account_id)
);
