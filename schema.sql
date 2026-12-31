-- Zeitkonto: alle Tabellen liegen im nicht oeffentlichen Schema "zk".
-- Zugriff nur ueber die Funktionen unten, jede prueft Geraeteschluessel und Rolle.
create schema zk;
revoke all on schema zk from public, anon, authenticated;

create table zk.settings(
  id int primary key default 1 check (id=1),
  free_min int not null default 60 check (free_min between 0 and 600),
  max_min  int not null default 120 check (max_min between 0 and 600)); -- Tagesgrenze Bildschirmzeit
insert into zk.settings default values;

create table zk.devices(
  id uuid primary key default gen_random_uuid(),
  token_hash text not null unique,
  role text not null check (role in ('kind','eltern')),
  label text not null,
  created_at timestamptz not null default now());

create table zk.invites(
  id uuid primary key default gen_random_uuid(),
  code_hash text not null unique,
  role text not null check (role in ('kind','eltern')),
  label text not null,
  expires_at timestamptz not null);

create table zk.activities(
  id uuid primary key default gen_random_uuid(),
  name text not null, emoji text not null default '⭐',
  mode text not null check (mode in ('zeit','fix')),
  value int not null check (value between 1 and 120),  -- zeit: Minuten pro 30 Min. Einsatz, fix: Minuten pro Aufgabe
  active boolean not null default true, sort int not null default 100);
insert into zk.activities(name,emoji,mode,value,sort) values
 ('Lesen','📖','zeit',30,1),('Gartenarbeit','🌱','zeit',25,2),
 ('Hausarbeit','🧹','zeit',20,3),('Sport','⚽','zeit',15,4);

create table zk.claims(
  id uuid primary key default gen_random_uuid(),
  day date not null, name text not null, emoji text not null,
  spent_min int, earned_min int not null, credited_min int not null default 0,
  status text not null default 'offen' check (status in ('offen','ja','nein')),
  decided_by text, created_at timestamptz not null default now(), decided_at timestamptz);
create index on zk.claims(day);

create table zk.sessions(
  id uuid primary key default gen_random_uuid(),
  day date not null, started_at timestamptz not null, ended_at timestamptz,
  from_free int not null default 0, from_bank int not null default 0, -- Sekunden
  manual_by text);
create index on zk.sessions(day);
create unique index one_open on zk.sessions((true)) where ended_at is null;

create table zk.bonus(
  id uuid primary key default gen_random_uuid(),
  day date not null, minutes int not null, note text not null default '', by_label text not null,
  created_at timestamptz not null default now());

create table zk.goals(
  id uuid primary key default gen_random_uuid(),
  name text not null, emoji text not null default '🎒',
  points int not null check (points between 10 and 20000), active boolean not null default true);
insert into zk.goals(name,emoji,points) values ('Ausflug','🎒',600),('Besonderes Erlebnis','🎢',1200);

create table zk.redeemed(
  id uuid primary key default gen_random_uuid(),
  day date not null, name text not null, emoji text not null, points int not null, by_label text not null,
  created_at timestamptz not null default now());

alter table zk.goals enable row level security;
alter table zk.redeemed enable row level security;
alter table zk.settings enable row level security;
alter table zk.devices enable row level security;
alter table zk.invites enable row level security;
alter table zk.activities enable row level security;
alter table zk.claims enable row level security;
alter table zk.sessions enable row level security;
alter table zk.bonus enable row level security;

create function zk.jetzt() returns timestamptz language sql stable set search_path='' as $$ select now() $$;
create function zk.heute() returns date language sql stable set search_path='' as $$ select (zk.jetzt() at time zone 'Europe/Zurich')::date $$;
create function zk.h(t text) returns text language sql immutable set search_path='' as $$ select encode(sha256(convert_to(t,'UTF8')),'hex') $$;

create function zk.free_left(d date) returns int language sql stable set search_path='' as $$
  select greatest(0,(select free_min*60 from zk.settings)
    - coalesce((select sum(from_free) from zk.sessions where day=d),0))::int $$;
create function zk.used(d date) returns int language sql stable set search_path='' as $$
  select coalesce((select sum(from_free+from_bank) from zk.sessions where day=d),0)::int $$;
-- verdiente und geschenkte Punkte eines Tages, 1 Punkt = 1 Minute
create function zk.earned(d date) returns int language sql stable set search_path='' as $$
  select (coalesce((select sum(credited_min) from zk.claims where day=d and status='ja'),0)
        + coalesce((select sum(minutes) from zk.bonus where day=d),0))::int $$;
-- davon noch nicht verbraucht, in Sekunden
create function zk.bank(d date) returns int language sql stable set search_path='' as $$
  select greatest(0,zk.earned(d)*60 - coalesce((select sum(from_bank) from zk.sessions where day=d),0))::int $$;
create function zk.usable(d date) returns int language sql stable set search_path='' as $$
  select greatest(0,least(zk.free_left(d)+zk.bank(d),(select max_min*60 from zk.settings)-zk.used(d)))::int $$;
-- Ausflugstopf: uebrige Punkte aller vergangenen Tage minus Eingeloestes
create function zk.pot(t date) returns int language sql stable set search_path='' as $$
  select greatest(0,coalesce((select sum(zk.bank(x.day)/60) from
      (select day from zk.claims where status='ja' and day<t union select day from zk.bonus where day<t) x),0)
    - coalesce((select sum(points) from zk.redeemed),0))::int $$;

-- spaetestes Ende der laufenden Bildschirmzeit: Guthaben leer, Tagesgrenze oder Mitternacht
create function zk.ende(s zk.sessions) returns timestamptz language sql stable set search_path='' as $$
  select least(s.started_at + make_interval(secs => zk.usable(s.day)),
               ((s.day+1)::timestamp at time zone 'Europe/Zurich')) $$;

create function zk.settle(p_stop boolean) returns void language plpgsql set search_path='' as $$
declare s zk.sessions; e timestamptz; dur int; f int;
begin
  select * into s from zk.sessions where ended_at is null for update;
  if not found then return; end if;
  e := zk.ende(s);
  if not p_stop and zk.jetzt() < e then return; end if;
  e := greatest(s.started_at, least(e, zk.jetzt()));
  dur := floor(extract(epoch from e - s.started_at));
  f := least(dur, zk.free_left(s.day));
  update zk.sessions set ended_at=e, from_free=f, from_bank=dur-f where id=s.id;
end $$;

create function zk.auth(p_token text, p_role text default null) returns zk.devices language plpgsql set search_path='' as $$
declare d zk.devices;
begin
  select * into d from zk.devices where token_hash = zk.h(coalesce(p_token,''));
  if not found then raise exception 'KEIN_ZUGANG'; end if;
  if p_role is not null and d.role<>p_role then raise exception 'NUR_ELTERN'; end if;
  perform pg_advisory_xact_lock(4711);
  perform zk.settle(false);
  return d;
end $$;

create function zk.state(d zk.devices) returns jsonb language plpgsql set search_path='' as $$
declare r jsonb; t date := zk.heute();
begin
  select jsonb_build_object(
   'role',d.role,'label',d.label,'me',d.id,'now',zk.jetzt(),'today',t,
   'free_min',s.free_min,'max_min',s.max_min,
   'free_left',zk.free_left(t),'bank',zk.bank(t),'used',zk.used(t),'usable',zk.usable(t),'pot',zk.pot(t),
   'earned_today',zk.earned(t),
   'session',(select jsonb_build_object('started_at',x.started_at,'ends_at',zk.ende(x)) from zk.sessions x where ended_at is null),
   'activities',coalesce((select jsonb_agg(jsonb_build_object('id',a.id,'name',a.name,'emoji',a.emoji,'mode',a.mode,'value',a.value) order by a.sort,a.name) from zk.activities a where a.active),'[]'),
   'claims',coalesce((select jsonb_agg(to_jsonb(c) order by c.created_at desc) from
       (select * from zk.claims where day>t-14 or status='offen' order by created_at desc limit 60) c),'[]'),
   'bonus',coalesce((select jsonb_agg(to_jsonb(b) order by b.created_at desc) from
       (select * from zk.bonus where day>t-14 order by created_at desc limit 30) b),'[]'),
   'week',(select jsonb_agg(jsonb_build_object('day',g::date,
        'used',coalesce((select sum(from_free+from_bank) from zk.sessions where day=g::date),0),
        'earned',zk.earned(g::date),'saved',case when g::date<t then zk.bank(g::date)/60 else 0 end) order by g)
      from generate_series((t-6)::timestamp,t::timestamp,interval '1 day') g),
   'goals',coalesce((select jsonb_agg(jsonb_build_object('id',o.id,'name',o.name,'emoji',o.emoji,'points',o.points) order by o.points,o.name) from zk.goals o where o.active),'[]'),
   'redeemed',coalesce((select jsonb_agg(to_jsonb(v) order by v.created_at desc) from (select * from zk.redeemed order by created_at desc limit 10) v),'[]'),
   'child',(select label from zk.devices where role='kind' order by created_at limit 1)
  ) into r from zk.settings s;
  if d.role='eltern' then
    r := r || jsonb_build_object('devices',(select jsonb_agg(jsonb_build_object('id',x.id,'label',x.label,'role',x.role) order by x.role desc,x.created_at) from zk.devices x));
  end if;
  return r;
end $$;

create function public.zk_pair(p_code text) returns jsonb language plpgsql security definer set search_path='' as $$
declare i zk.invites; tok text; 
begin
  delete from zk.invites where code_hash = zk.h(upper(regexp_replace(coalesce(p_code,''),'[^0-9A-Za-z]','','g')))
    and expires_at > now() returning * into i;
  if not found then raise exception 'CODE_UNGUELTIG'; end if;
  tok := replace(gen_random_uuid()::text||gen_random_uuid()::text,'-','');
  insert into zk.devices(token_hash,role,label) values (zk.h(tok),i.role,i.label);
  return jsonb_build_object('token',tok);
end $$;

create function public.zk_state(p_token text) returns jsonb language plpgsql security definer set search_path='' as $$
begin return zk.state(zk.auth(p_token)); end $$;

create function public.zk_claim(p_token text,p_activity uuid,p_minutes int) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token); a zk.activities; m int;
begin
  select * into a from zk.activities where id=p_activity and active;
  if not found then raise exception 'UNBEKANNT'; end if;
  if (select count(*) from zk.claims where status='offen')>=12 then raise exception 'ZU_VIELE'; end if;
  if a.mode='zeit' then
    if p_minutes is null or p_minutes not between 5 and 240 then raise exception 'MINUTEN'; end if;
    m := floor(p_minutes*a.value/30.0);
  else p_minutes := null; m := a.value; end if;
  insert into zk.claims(day,name,emoji,spent_min,earned_min) values (zk.heute(),a.name,a.emoji,p_minutes,m);
  return zk.state(d);
end $$;

create function public.zk_unclaim(p_token text,p_id uuid) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token);
begin delete from zk.claims where id=p_id and status='offen'; return zk.state(d); end $$;

create function public.zk_start(p_token text) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token);
begin
  if not exists(select 1 from zk.sessions where ended_at is null) then
    if zk.usable(zk.heute())<=0 then raise exception 'KEINE_ZEIT'; end if;
    insert into zk.sessions(day,started_at) values (zk.heute(),zk.jetzt());
  end if;
  return zk.state(d);
end $$;

create function public.zk_stop(p_token text) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token);
begin perform zk.settle(true); return zk.state(d); end $$;

create function public.zk_decide(p_token text,p_id uuid,p_status text,p_minutes int default null) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern'); c zk.claims; m int := 0;
begin
  if p_status not in ('ja','nein','offen') then raise exception 'UNBEKANNT'; end if;
  select * into c from zk.claims where id=p_id;
  if not found then raise exception 'UNBEKANNT'; end if;
  -- schon vom anderen Elternteil entschieden: nichts ueberschreiben
  if p_status<>'offen' and c.status<>'offen' then return zk.state(d); end if;
  if p_status='ja' then
    m := greatest(0,least(coalesce(p_minutes,c.earned_min),240));
  end if;
  update zk.claims set status=p_status, credited_min=m,
    decided_by=case when p_status='offen' then null else d.label end,
    decided_at=case when p_status='offen' then null else now() end where id=p_id;
  return zk.state(d);
end $$;

-- p_minutes > 0: Geschenk, < 0: vergessene Bildschirmzeit nachtragen
create function public.zk_adjust(p_token text,p_minutes int,p_note text default '') returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern'); f int; b int; n int;
begin
  if p_minutes is null or p_minutes=0 or abs(p_minutes)>240 then raise exception 'MINUTEN'; end if;
  if p_minutes>0 then
    insert into zk.bonus(day,minutes,note,by_label) values (zk.heute(),p_minutes,left(coalesce(p_note,''),80),d.label);
  else
    perform zk.settle(true);
    n := -p_minutes*60; f := least(n,zk.free_left(zk.heute())); b := least(n-f,zk.bank(zk.heute()));
    insert into zk.sessions(day,started_at,ended_at,from_free,from_bank,manual_by)
      values (zk.heute(),zk.jetzt(),zk.jetzt(),f,b,d.label);
  end if;
  return zk.state(d);
end $$;

create function public.zk_settings(p_token text,p_free int,p_max int) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern');
begin update zk.settings set free_min=p_free,max_min=p_max where id=1; return zk.state(d); end $$;

create function public.zk_activity(p_token text,p_id uuid,p_name text,p_emoji text,p_mode text,p_value int,p_active boolean default true) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern'); n text := left(trim(coalesce(p_name,'')),30); e text := coalesce(nullif(left(trim(coalesce(p_emoji,'')),8),''),'⭐');
begin
  if n='' then raise exception 'NAME'; end if;
  if p_id is null then insert into zk.activities(name,emoji,mode,value) values (n,e,p_mode,p_value);
  else update zk.activities set name=n,emoji=e,mode=p_mode,value=p_value,active=p_active where id=p_id; end if;
  return zk.state(d);
end $$;

create function public.zk_goal(p_token text,p_id uuid,p_name text,p_emoji text,p_points int,p_active boolean default true) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern'); n text := left(trim(coalesce(p_name,'')),40); e text := coalesce(nullif(left(trim(coalesce(p_emoji,'')),8),''),'🎒');
begin
  if n='' then raise exception 'NAME'; end if;
  if p_id is null then insert into zk.goals(name,emoji,points) values (n,e,p_points);
  else update zk.goals set name=n,emoji=e,points=p_points,active=p_active where id=p_id; end if;
  return zk.state(d);
end $$;

create function public.zk_redeem(p_token text,p_goal uuid) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern'); o zk.goals;
begin
  select * into o from zk.goals where id=p_goal and active;
  if not found then raise exception 'UNBEKANNT'; end if;
  if zk.pot(zk.heute())<o.points then raise exception 'ZU_WENIG'; end if;
  insert into zk.redeemed(day,name,emoji,points,by_label) values (zk.heute(),o.name,o.emoji,o.points,d.label);
  return zk.state(d);
end $$;

create function public.zk_redeem_undo(p_token text,p_id uuid) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern');
begin delete from zk.redeemed where id=p_id; return zk.state(d); end $$;

create function public.zk_invite(p_token text,p_role text,p_label text) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern'); c text := upper(left(replace(gen_random_uuid()::text,'-',''),12)); l text := left(trim(coalesce(p_label,'')),20);
begin
  if l='' then raise exception 'NAME'; end if;
  delete from zk.invites where expires_at<now();
  insert into zk.invites(code_hash,role,label,expires_at) values (zk.h(c),p_role,l,now()+interval '7 days');
  return jsonb_build_object('code',c);
end $$;

create function public.zk_device_remove(p_token text,p_id uuid) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern');
begin
  if p_id=d.id then raise exception 'EIGENES_GERAET'; end if;
  delete from zk.devices where id=p_id; return zk.state(d);
end $$;

revoke all on all functions in schema zk from public;
do $$ declare f regprocedure; begin
  for f in select oid::regprocedure from pg_proc where pronamespace='public'::regnamespace and proname like 'zk\_%' loop
    execute format('revoke all on function %s from public',f);
    execute format('grant execute on function %s to anon',f);
  end loop; end $$;

-- Erweiterung: Tablet-Sperre
alter table zk.settings add column lock_on boolean not null default false;
alter table zk.devices add column guard_seen timestamptz, add column guard_ok boolean;

alter function zk.state(zk.devices) rename to state_base;
create function zk.state(d zk.devices) returns jsonb language plpgsql set search_path='' as $$
begin
  return zk.state_base(d) || jsonb_build_object('lock_on',(select lock_on from zk.settings),
    'guard',(select jsonb_build_object('ok',x.guard_ok,'seen',x.guard_seen) from zk.devices x
             where x.role='kind' and x.guard_seen is not null order by x.guard_seen desc limit 1));
end $$;

-- Meldung des Tablets: Sperre einsatzbereit? Antwort: was gerade gilt
create function public.zk_ping(p_token text,p_ok boolean) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token);
begin
  update zk.devices set guard_seen=now(), guard_ok=p_ok where id=d.id and role='kind';
  return jsonb_build_object('lock',d.role='kind' and (select lock_on from zk.settings),
    'now',(extract(epoch from zk.jetzt())*1000)::bigint,
    'ends',coalesce((select (extract(epoch from zk.ende(x))*1000)::bigint from zk.sessions x where ended_at is null),0),
    'left',zk.usable(zk.heute()));
end $$;

create function public.zk_lock(p_token text,p_on boolean) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern');
begin update zk.settings set lock_on=coalesce(p_on,false) where id=1; return zk.state(d); end $$;

revoke all on function zk.state(zk.devices) from public;
revoke all on function public.zk_ping(text,boolean), public.zk_lock(text,boolean) from public;
grant execute on function public.zk_ping(text,boolean), public.zk_lock(text,boolean) to anon;
-- Automatische Messung durch das Tablet
alter table zk.sessions add column auto_total int; -- vom Tablet gemeldete Sekunden des Tages
create unique index one_auto on zk.sessions(day) where auto_total is not null;

drop function public.zk_ping(text,boolean);
create function public.zk_ping(p_token text,p_ok boolean,p_day date default null,p_total int default null) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token); t date := zk.heute(); have int; u int; f int; kid boolean := d.role='kind';
begin
  update zk.devices set guard_seen=now(), guard_ok=p_ok and p_total is not null where id=d.id and role='kind';
  -- Gemeldet wird die Tagessumme, darum zaehlt eine wiederholte Meldung nie doppelt
  if kid and p_total between 0 and 86400 and p_day between t-1 and t then
    select auto_total into have from zk.sessions where day=p_day and auto_total is not null;
    if not found then
      have := 0;
      insert into zk.sessions(day,started_at,ended_at,manual_by,auto_total) values (p_day,zk.jetzt(),zk.jetzt(),'auto',0);
    end if;
    if p_total>have then
      u := least(p_total-have,zk.usable(p_day)); f := least(u,zk.free_left(p_day));
      update zk.sessions set auto_total=p_total, from_free=from_free+f, from_bank=from_bank+u-f, ended_at=zk.jetzt() where day=p_day and auto_total is not null;
    end if;
  end if;
  return jsonb_build_object('lock',kid and p_total is not null and (select lock_on from zk.settings),
    'now',(extract(epoch from zk.jetzt())*1000)::bigint,'ends',0,'day',t,
    'total',coalesce((select auto_total from zk.sessions where day=t and auto_total is not null),0),
    'left',zk.usable(t),'free',(select least(free_min,max_min)*60 from zk.settings));
end $$;

create or replace function public.zk_lock(p_token text,p_on boolean) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern');
begin perform zk.settle(true); update zk.settings set lock_on=coalesce(p_on,false) where id=1; return zk.state(d); end $$;

revoke all on function public.zk_ping(text,boolean,date,int) from public;
grant execute on function public.zk_ping(text,boolean,date,int) to anon;
-- Starten von Hand gibt es nicht mehr
do $$ begin perform zk.settle(true); end $$;
revoke all on function public.zk_start(text) from public, anon, authenticated;
-- Automatik stellt sich nach der Einrichtung selbst scharf
alter table zk.settings add column lock_armed boolean not null default true;
create or replace function public.zk_ping(p_token text,p_ok boolean,p_day date default null,p_total int default null) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token); t date := zk.heute(); have int; u int; f int; kid boolean := d.role='kind';
begin
  update zk.devices set guard_seen=now(), guard_ok=p_ok and p_total is not null where id=d.id and role='kind';
  -- Einmalig: sobald das Tablet bereit ist, schaltet sich die Automatik ein
  if kid and p_ok and p_total is not null then update zk.settings set lock_on=true, lock_armed=false where id=1 and lock_armed; end if;
  -- Gemeldet wird die Tagessumme, darum zaehlt eine wiederholte Meldung nie doppelt
  if kid and p_total between 0 and 86400 and p_day between t-1 and t then
    select auto_total into have from zk.sessions where day=p_day and auto_total is not null;
    if not found then
      have := 0;
      insert into zk.sessions(day,started_at,ended_at,manual_by,auto_total) values (p_day,zk.jetzt(),zk.jetzt(),'auto',0);
    end if;
    if p_total>have then
      u := least(p_total-have,zk.usable(p_day)); f := least(u,zk.free_left(p_day));
      update zk.sessions set auto_total=p_total, from_free=from_free+f, from_bank=from_bank+u-f, ended_at=zk.jetzt() where day=p_day and auto_total is not null;
    end if;
  end if;
  return jsonb_build_object('lock',kid and p_total is not null and (select lock_on from zk.settings),
    'now',(extract(epoch from zk.jetzt())*1000)::bigint,'ends',0,'day',t,
    'total',coalesce((select auto_total from zk.sessions where day=t and auto_total is not null),0),
    'left',zk.usable(t),'free',(select least(free_min,max_min)*60 from zk.settings));
end $$;

-- Alter Startknopf (Zwischenspeicher frueherer Versionen): ohne Wirkung, aber ohne Fehlermeldung
create or replace function public.zk_start(p_token text) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token);
begin return zk.state(d); end $$;
grant execute on function public.zk_start(text) to anon;

-- Widget-Angaben, Versionsnummer des Tablets, Punkte abziehen
drop function public.zk_ping(text,boolean,date,int);
create function public.zk_ping(p_token text,p_ok boolean,p_day date default null,p_total int default null,p_ver int default null) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token); t date := zk.heute(); have int; u int; f int; kid boolean := d.role='kind';
begin
  update zk.devices set guard_seen=now(), guard_ok=p_ok and p_total is not null where id=d.id and role='kind';
  -- Einmalig: sobald das Tablet bereit ist, schaltet sich die Automatik ein
  if kid and p_ok and coalesce(p_ver,0)>=6 then update zk.settings set lock_on=true, lock_armed=false where id=1 and lock_armed; end if;
  -- Gemeldet wird die Tagessumme, darum zaehlt eine wiederholte Meldung nie doppelt
  if kid and p_total between 0 and 86400 and p_day between t-1 and t then
    select auto_total into have from zk.sessions where day=p_day and auto_total is not null;
    if not found then
      have := 0;
      insert into zk.sessions(day,started_at,ended_at,manual_by,auto_total) values (p_day,zk.jetzt(),zk.jetzt(),'auto',0);
    end if;
    if p_total>have then
      u := least(p_total-have,zk.usable(p_day)); f := least(u,zk.free_left(p_day));
      update zk.sessions set auto_total=p_total, from_free=from_free+f, from_bank=from_bank+u-f, ended_at=zk.jetzt() where day=p_day and auto_total is not null;
    end if;
  end if;
  return jsonb_build_object('lock',kid and p_total is not null and (select lock_on from zk.settings),
    'now',(extract(epoch from zk.jetzt())*1000)::bigint,'ends',0,'day',t,
    'total',coalesce((select auto_total from zk.sessions where day=t and auto_total is not null),0),
    'left',zk.usable(t),'bank',zk.bank(t),'pot',zk.pot(t),'free',(select least(free_min,max_min)*60 from zk.settings));
end $$;

create function public.zk_deduct(p_token text,p_points int,p_note text default '') returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern'); t date := zk.heute(); a int; b int; n text := left(trim(coalesce(p_note,'')),60);
begin
  if p_points is null or p_points not between 1 and 2000 then raise exception 'MINUTEN'; end if;
  -- zuerst die Punkte von heute, der Rest aus dem Ausflugstopf, nie unter null
  a := least(p_points,zk.bank(t)/60); b := least(p_points-a,zk.pot(t));
  if a+b=0 then raise exception 'NICHTS_DA'; end if;
  if a>0 then insert into zk.bonus(day,minutes,note,by_label) values (t,-a,n,d.label); end if;
  if b>0 then insert into zk.redeemed(day,name,emoji,points,by_label) values (t,case when n='' then 'Abzug' else 'Abzug: '||n end,'➖',b,d.label); end if;
  return zk.state(d);
end $$;
revoke all on function public.zk_ping(text,boolean,date,int,int), public.zk_deduct(text,int,text) from public;
grant execute on function public.zk_ping(text,boolean,date,int,int), public.zk_deduct(text,int,text) to anon;

-- App-Version des Tablets. Negative Nummer: Version bekannt, Update-Frage noch offen
alter table zk.devices add column app_ver int;
do $$ declare s text := pg_get_functiondef('public.zk_ping(text,boolean,date,int,int)'::regprocedure); a text := 'guard_ok=p_ok and p_total is not null where'; begin
  if position(a in s)=0 then raise exception 'Stelle nicht gefunden'; end if;
  execute replace(s,a,'guard_ok=p_ok and p_total is not null, app_ver=coalesce(abs(nullif(p_ver,0)),app_ver) where'); end $$;
create or replace function zk.state(d zk.devices) returns jsonb language plpgsql set search_path='' as $$
begin
  return zk.state_base(d) || jsonb_build_object('lock_on',(select lock_on from zk.settings),
    'guard',(select jsonb_build_object('ok',x.guard_ok,'seen',x.guard_seen,'ver',x.app_ver) from zk.devices x
             where x.role='kind' and x.guard_seen is not null order by x.guard_seen desc limit 1));
end $$;

-- Lernapps: von den Eltern freigestellt, zaehlen nicht und bleiben auch bei abgelaufener Zeit offen
create table zk.apps(pkg text primary key, name text not null, free boolean not null default false);
alter table zk.apps enable row level security;

create function public.zk_apps(p_token text,p_apps jsonb) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token);
begin
  if d.role<>'kind' or jsonb_typeof(p_apps)<>'array' or jsonb_array_length(p_apps) not between 1 and 400 then raise exception 'UNBEKANNT'; end if;
  delete from zk.apps a where not a.free and not exists(select 1 from jsonb_array_elements(p_apps) e where e->>'p'=a.pkg);
  insert into zk.apps(pkg,name) select distinct on (e->>'p') left(e->>'p',200), left(coalesce(e->>'n',e->>'p'),60) from jsonb_array_elements(p_apps) e where coalesce(e->>'p','')<>''
    on conflict (pkg) do update set name=excluded.name;
  return '{"ok":true}'::jsonb;
end $$;

create function public.zk_app_free(p_token text,p_pkg text,p_free boolean) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern');
begin update zk.apps set free=coalesce(p_free,false) where pkg=p_pkg; return zk.state(d); end $$;
revoke all on function public.zk_apps(text,jsonb), public.zk_app_free(text,text,boolean) from public;
grant execute on function public.zk_apps(text,jsonb), public.zk_app_free(text,text,boolean) to anon;

do $$ declare s text := pg_get_functiondef('public.zk_ping(text,boolean,date,int,int)'::regprocedure); a text := '''left'',zk.usable(t),'; begin
  if position(a in s)=0 then raise exception 'Stelle nicht gefunden'; end if;
  execute replace(s,a,a||'''learn'',coalesce((select jsonb_agg(pkg) from zk.apps where free),''[]''::jsonb),'); end $$;

create or replace function zk.state(d zk.devices) returns jsonb language plpgsql set search_path='' as $$
begin
  return zk.state_base(d) || jsonb_build_object('lock_on',(select lock_on from zk.settings),
    'guard',(select jsonb_build_object('ok',x.guard_ok,'seen',x.guard_seen,'ver',x.app_ver) from zk.devices x
             where x.role='kind' and x.guard_seen is not null order by x.guard_seen desc limit 1),
    'learn',coalesce((select jsonb_agg(name order by lower(name)) from zk.apps where free),'[]'::jsonb))
   || case when d.role='eltern' then jsonb_build_object('apps',coalesce((select jsonb_agg(jsonb_build_object('pkg',pkg,'name',name,'free',free) order by lower(name)) from zk.apps),'[]'::jsonb)) else '{}'::jsonb end;
end $$;

-- Einmaleins-Trainer: gute Runde ergibt eine Meldung, die Eltern geben sie frei. Hoechstens 4 pro Tag
create function public.zk_train(p_token text,p_right int,p_total int) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token);
begin
  if d.role<>'kind' then raise exception 'UNBEKANNT'; end if;
  if p_total=20 and p_right between 18 and 20
     and (select count(*) from zk.claims where day=zk.heute() and emoji='🔢')<4
     and not exists(select 1 from zk.claims where emoji='🔢' and created_at>now()-interval '30 seconds') then
    insert into zk.claims(day,name,emoji,earned_min) values (zk.heute(),'Einmaleins, '||p_right||' von 20','🔢',5);
  end if;
  return zk.state(d);
end $$;
revoke all on function public.zk_train(text,int,int) from public;
grant execute on function public.zk_train(text,int,int) to anon;
insert into zk.apps(pkg,name,free) values ('com.solocode.anton','ANTON',true),('org.scratch','Scratch',true) on conflict (pkg) do update set free=true;

-- Eltern schreiben eine Taetigkeit direkt gut, ohne Meldung des Kindes
create function public.zk_log(p_token text,p_activity uuid,p_minutes int) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern'); a zk.activities; m int;
begin
  select * into a from zk.activities where id=p_activity and active;
  if not found then raise exception 'UNBEKANNT'; end if;
  if a.mode='zeit' then
    if p_minutes is null or p_minutes not between 5 and 240 then raise exception 'MINUTEN'; end if;
    m := floor(p_minutes*a.value/30.0);
  else p_minutes := null; m := a.value; end if;
  m := least(m,240);
  insert into zk.claims(day,name,emoji,spent_min,earned_min,credited_min,status,decided_by,decided_at)
    values (zk.heute(),a.name,a.emoji,p_minutes,m,m,'ja',d.label,now());
  return zk.state(d);
end $$;
revoke all on function public.zk_log(text,uuid,int) from public;
grant execute on function public.zk_log(text,uuid,int) to anon;

-- Weitere Lernapps und Trainer
alter table zk.apps add column catalog boolean not null default false;
insert into zk.apps(pkg,name,free,catalog) values ('com.solocode.anton','ANTON',true,true),('org.scratch','Scratch',true,true),('net.gcompris.full','GCompris',true,true),('de.wdr.maus','DieMaus',false,true),('com.duolingo','Duolingo',false,true)
  on conflict (pkg) do update set catalog=true;
do $$ declare s text := pg_get_functiondef('public.zk_apps(text,jsonb)'::regprocedure); a text := 'not a.free and'; t text := pg_get_functiondef('zk.state(zk.devices)'::regprocedure); b text := '''learn'',coalesce('; begin
  if position(a in s)=0 or position(b in t)=0 then raise exception 'Stelle nicht gefunden'; end if;
  execute replace(s,a,'not a.free and not a.catalog and');
  execute replace(t,b,'''learn_ids'',coalesce((select jsonb_agg(pkg) from zk.apps where free),''[]''::jsonb),'||b); end $$;

drop function public.zk_train(text,int,int);
create function public.zk_train(p_token text,p_right int,p_total int,p_kind text default 'mal') returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token); n text := case p_kind when 'mal' then 'Einmaleins' when 'kantone' then 'Kantone' when 'englisch' then 'Englisch' end;
begin
  if d.role<>'kind' or n is null then raise exception 'UNBEKANNT'; end if;
  if p_total=20 and p_right between 18 and 20
     and (select count(*) from zk.claims where day=zk.heute() and name ~ '^(Einmaleins|Kantone|Englisch), ')<4
     and not exists(select 1 from zk.claims where name ~ '^(Einmaleins|Kantone|Englisch), ' and created_at>now()-interval '30 seconds') then
    insert into zk.claims(day,name,emoji,earned_min) values (zk.heute(),n||', '||p_right||' von 20',case p_kind when 'mal' then '🔢' when 'kantone' then '🇨🇭' else '🇬🇧' end,5);
  end if;
  return zk.state(d);
end $$;
revoke all on function public.zk_train(text,int,int,text) from public;
grant execute on function public.zk_train(text,int,int,text) to anon;

-- Eltern schreiben Punkte direkt in den Ausflugstopf gut (Buchung mit negativem Betrag). Aendert die Bildschirmzeit nicht
create function public.zk_pot_add(p_token text,p_points int,p_note text default '') returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern'); n text := left(trim(coalesce(p_note,'')),60);
begin
  if p_points is null or p_points not between 1 and 2000 then raise exception 'PUNKTE'; end if;
  insert into zk.redeemed(day,name,emoji,points,by_label) values (zk.heute(),case when n='' then 'Gutschrift' else 'Gutschrift: '||n end,'🎁',-p_points,d.label);
  return zk.state(d);
end $$;
revoke all on function public.zk_pot_add(text,int,text) from public;
grant execute on function public.zk_pot_add(text,int,text) to anon;
-- Eine Gutschrift laesst sich nur zuruecknehmen, solange die Punkte noch im Topf sind
create or replace function public.zk_redeem_undo(p_token text,p_id uuid) returns jsonb language plpgsql security definer set search_path='' as $$
declare d zk.devices := zk.auth(p_token,'eltern');
begin
  if exists(select 1 from zk.redeemed where id=p_id and points<0 and zk.pot(zk.heute())<-points) then raise exception 'AUSGEGEBEN'; end if;
  delete from zk.redeemed where id=p_id; return zk.state(d);
end $$;
