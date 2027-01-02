-- Linking and unlinking from CivicMAPS Platform (docs/contracts/platewatch-link-control.md).
-- A link that is already here carries on as linked, with its key and its switch. No row: not linked.
alter table platewatch_link
  -- A new one for every key, so that a late request can never reach a newer link.
  add column link_id uuid not null default gen_random_uuid(),
  add column state text not null default 'linked' check (state in ('linking', 'linked', 'unlinking')),
  add column since timestamptz not null default now(),
  -- What the last try came to. `alarm_open`: PlateWatch still has a shared Code 1 open.
  add column problem text check (problem in ('platewatch_unreachable', 'key_refused', 'alarm_open')),
  -- Set while PlateWatch may have taken the key without this server knowing. Not taken back before then,
  -- or the first request could arrive after the one that takes it back.
  add column settles_at timestamptz,
  -- Being removed because PlateWatch refused it.
  add column refused boolean not null default false;
