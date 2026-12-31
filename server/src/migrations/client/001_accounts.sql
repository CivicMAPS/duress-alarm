create table accounts (
  id uuid primary key default gen_random_uuid(),
  role text not null check (role in ('officer', 'administrator')),
  last_name text not null,
  -- How an administrator is shown, for example "A. Morgan".
  display_name text,
  officer_number text,
  email text not null,
  password_hash text not null,
  -- Set while the password is a temporary one: when it stops working.
  temporary_until timestamptz,
  -- Sealed with DURESS_SECRET_KEY (totp.ts).
  totp_secret text,
  totp_last_step bigint,
  disabled_at timestamptz,
  created_at timestamptz not null default now(),
  check ((role = 'officer') = (officer_number is not null))
);
create unique index accounts_number on accounts (upper(officer_number));
create unique index accounts_email on accounts (lower(email));

create table sessions (
  id uuid primary key default gen_random_uuid(),
  account_id uuid not null references accounts (id),
  role text not null check (role in ('officer', 'administrator')),
  token_hash text not null unique,
  started_at timestamptz not null default now(),
  last_seen_at timestamptz not null default now(),
  ended_at timestamptz,
  ended_reason text check (ended_reason in ('signed_off', 'replaced', 'reset', 'disabled', 'expired')),
  check ((ended_at is null) = (ended_reason is null))
);
-- One phone per officer.
create unique index sessions_one_phone on sessions (account_id) where ended_at is null and role = 'officer';
create index sessions_account on sessions (account_id, started_at desc);

-- An administrator part-way through signing in.
create table challenges (
  id uuid primary key default gen_random_uuid(),
  account_id uuid not null references accounts (id),
  token_hash text not null unique,
  expires_at timestamptz not null,
  wrong_codes int not null default 0,
  pending_totp_secret text
);

-- What each phone last reported. No location, ever.
create table readiness (
  session_id uuid primary key references sessions (id),
  setup jsonb not null,
  app_version text not null,
  heard_at timestamptz not null default now()
);

-- Failed sign-ins, counted to slow down guessing. The key is a hash, never a name or address.
create table failures (key_hash text not null, at timestamptz not null default now());
create index failures_key on failures (key_hash, at);

create table audit (
  id bigint generated always as identity primary key,
  at timestamptz not null default now(),
  actor text not null,
  action text not null,
  subject uuid,
  detail jsonb not null default '{}'
);
create function audit_read_only() returns trigger language plpgsql as $$
begin
  raise exception 'audit is read-only';
end $$;
create trigger audit_no_change before update or delete on audit for each row execute function audit_read_only();
create trigger audit_no_truncate before truncate on audit for each statement execute function audit_read_only();

create table settings (
  only_row boolean primary key default true check (only_row),
  min_app_version text not null default '0.0.0',
  recovery_name text,
  recovery_contact text
);
insert into settings default values;
