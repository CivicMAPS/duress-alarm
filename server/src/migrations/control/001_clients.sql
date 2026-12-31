create table clients (
  id uuid primary key,
  code text not null unique check (code ~ '^[A-Z0-9-]{3,20}$'),
  name text not null,
  time_zone text not null,
  status text not null default 'active' check (status in ('active', 'review')),
  licensed_platewatch boolean not null default false,
  created_at timestamptz not null default now()
);

-- Failed sign-ins, counted to slow down guessing. The key is a keyed hash, never a name or address.
create table failures (key_hash text not null, at timestamptz not null default now());
create index failures_key on failures (key_hash, at);
