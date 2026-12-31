create table clients (
  id uuid primary key,
  code text not null unique check (code ~ '^[A-Z0-9-]{3,20}$'),
  name text not null,
  time_zone text not null,
  status text not null default 'active' check (status in ('active', 'review')),
  licensed_platewatch boolean not null default false,
  created_at timestamptz not null default now()
);
