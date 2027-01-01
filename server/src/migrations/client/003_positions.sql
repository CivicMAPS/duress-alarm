-- The latest position of each person in an active alarm, and nothing else. Unlogged: PostgreSQL empties
-- it after a crash and when a backup is restored, so an old position cannot come back.
create unlogged table positions (
  account_id uuid primary key references accounts (id),
  lat double precision not null,
  lon double precision not null,
  accuracy double precision not null,
  taken_at timestamptz not null
);
