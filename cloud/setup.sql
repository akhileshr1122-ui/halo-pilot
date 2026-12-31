-- Halo Bot: what laptop, phone and cloud share. Paste all of it into the SQL Editor of the project and press Run.
-- It can be run again at any time; nothing that is there gets lost.

-- Bots, automations, rules and plans. One row for each, as the app writes it.
create table if not exists public.things (
  owner uuid not null default auth.uid() references auth.users(id) on delete cascade,
  kind text not null check (kind in ('bot','routine','logic','setting')),
  id text not null check (length(id) between 1 and 200),
  data jsonb not null default '{}',
  gone boolean not null default false,
  device uuid,
  changed timestamptz not null default now(),
  primary key (owner, kind, id)
);

-- The conversations.
create table if not exists public.lines (
  id uuid not null,
  owner uuid not null default auth.uid() references auth.users(id) on delete cascade,
  bot text not null,
  data jsonb not null,
  at timestamptz not null default now(),
  changed timestamptz not null default now(),
  primary key (owner, id)
);
create index if not exists lines_new on public.lines (owner, changed);

-- The laptop, the phone, the cloud. "seen" says who is on.
create table if not exists public.devices (
  id uuid not null,
  owner uuid not null default auth.uid() references auth.users(id) on delete cascade,
  kind text not null check (kind in ('windows','android','cloud')),
  name text not null default '',
  seen timestamptz not null default now(),
  primary key (owner, id)
);

-- Work. One device at a time holds a job, and only for as long as it keeps saying so.
create table if not exists public.jobs (
  id uuid not null default gen_random_uuid(),
  owner uuid not null default auth.uid() references auth.users(id) on delete cascade,
  bot text not null,
  -- A planned job has the plan and its time here, so that it exists only once, whoever makes it.
  once text not null default gen_random_uuid()::text,
  task text not null,
  state text not null default 'waiting' check (state in ('waiting','running','asks','done','failed','stopped')),
  -- How far it is, what was done, and what was being sent.
  work jsonb not null default '{}',
  place text not null default 'any' check (place in ('any','windows','android','cloud')),
  question text not null default '',
  answer text,
  result text not null default '',
  holder uuid,
  until timestamptz,
  due timestamptz not null default now(),
  made timestamptz not null default now(),
  changed timestamptz not null default now(),
  primary key (owner, id),
  unique (owner, once)
);
create index if not exists jobs_open on public.jobs (owner, due) where state in ('waiting','running','asks');

-- The time of a change is the server's, so that a wrong clock on one device does no harm.
create or replace function public.halo_stamp() returns trigger language plpgsql set search_path = '' as $$
begin new.changed := clock_timestamp(); return new; end $$;
do $$ declare t text; begin
  foreach t in array array['things','lines','jobs'] loop
    execute format('drop trigger if exists halo_stamp on public.%I', t);
    execute format('create trigger halo_stamp before insert or update on public.%I for each row execute function public.halo_stamp()', t);
  end loop;
end $$;

-- Everybody sees and changes only what is their own.
do $$ declare t text; begin
  foreach t in array array['things','lines','devices','jobs'] loop
    execute format('alter table public.%I enable row level security', t);
    execute format('alter table public.%I force row level security', t);
    execute format('drop policy if exists own on public.%I', t);
    execute format('create policy own on public.%I for all to authenticated using (owner = (select auth.uid())) with check (owner = (select auth.uid()))', t);
    execute format('revoke all on public.%I from anon', t);
    execute format('grant select, insert, update, delete on public.%I to authenticated', t);
  end loop;
end $$;

-- "I am on." Gives the server's time.
create or replace function public.halo_here(p_device uuid, p_kind text, p_name text) returns timestamptz language sql set search_path = '' as $$
  insert into public.devices as d (id, kind, name, seen) values (p_device, p_kind, left(p_name, 80), clock_timestamp())
  on conflict (owner, id) do update set kind = excluded.kind, name = excluded.name, seen = excluded.seen
  returning d.seen $$;

-- Takes one job that waits, or one whose device has gone quiet. Two devices that ask at the same moment never get the same one.
create or replace function public.halo_take(p_device uuid, p_kind text, p_seconds int default 90) returns setof public.jobs language plpgsql set search_path = '' as $$
declare j public.jobs; begin
  select * into j from public.jobs x where x.owner = (select auth.uid()) and x.due <= clock_timestamp() and x.place in ('any', p_kind)
    and (x.state = 'waiting' or x.state = 'running' and x.until < clock_timestamp() or x.state = 'asks' and x.answer is not null and (x.until is null or x.until < clock_timestamp()))
    order by x.due, x.made limit 1 for update skip locked;
  if not found then return; end if;
  return query update public.jobs x set state = 'running', holder = p_device, until = clock_timestamp() + make_interval(secs => greatest(20, least(p_seconds, 600)))
    where x.owner = j.owner and x.id = j.id returning x.*;
end $$;

-- "I still work on it", with how far it is. False: another device has it now, so stop and send nothing more.
create or replace function public.halo_hold(p_device uuid, p_job uuid, p_work jsonb, p_seconds int default 90) returns boolean language plpgsql set search_path = '' as $$
begin
  update public.jobs x set work = coalesce(p_work, x.work), until = clock_timestamp() + make_interval(secs => greatest(20, least(p_seconds, 600)))
    where x.owner = (select auth.uid()) and x.id = p_job and x.holder = p_device and x.state in ('running','asks');
  return found;
end $$;

-- The end of a job, or back to waiting for another device, or a question to the user. Only by the device that holds it.
create or replace function public.halo_leave(p_device uuid, p_job uuid, p_state text, p_text text default '', p_work jsonb default null) returns boolean language plpgsql set search_path = '' as $$
begin
  if p_state not in ('done','failed','stopped','waiting','asks') then raise exception 'unknown state'; end if;
  update public.jobs x set state = p_state, work = coalesce(p_work, x.work), result = case when p_state in ('done','failed','stopped') then coalesce(p_text, '') else x.result end,
      question = case when p_state = 'asks' then coalesce(p_text, '') else '' end, answer = case when p_state = 'asks' then null else x.answer end,
      holder = case when p_state = 'waiting' then null else x.holder end, until = case when p_state = 'asks' then x.until else null end
    where x.owner = (select auth.uid()) and x.id = p_job and x.holder = p_device and x.state in ('running','asks');
  return found;
end $$;

-- The user's answer, from any device.
create or replace function public.halo_answer(p_job uuid, p_answer text) returns boolean language plpgsql set search_path = '' as $$
begin update public.jobs x set answer = left(p_answer, 4000) where x.owner = (select auth.uid()) and x.id = p_job and x.state = 'asks' and x.answer is null; return found; end $$;

do $$ declare f text; begin
  foreach f in array array['halo_here(uuid,text,text)','halo_take(uuid,text,int)','halo_hold(uuid,uuid,jsonb,int)','halo_leave(uuid,uuid,text,text,jsonb)','halo_answer(uuid,text)'] loop
    execute 'revoke all on function public.' || f || ' from public, anon'; execute 'grant execute on function public.' || f || ' to authenticated';
  end loop;
end $$;

-- Files that bots make or need. Each user has a folder of their own.
insert into storage.buckets (id, name, public, file_size_limit) values ('halo', 'halo', false, 26214400) on conflict (id) do nothing;
drop policy if exists "halo own files" on storage.objects;
create policy "halo own files" on storage.objects for all to authenticated
  using (bucket_id = 'halo' and (storage.foldername(name))[1] = (select auth.uid())::text)
  with check (bucket_id = 'halo' and (storage.foldername(name))[1] = (select auth.uid())::text);

select 'Halo Bot is ready' as result;
