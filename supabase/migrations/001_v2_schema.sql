-- ClassScoreBoard v2 Schema, RLS Policies, and Atomic Delta RPCs
-- Run this in Supabase SQL Editor: https://supabase.com/dashboard/project/zkyawzjiewknqpjphxmt/sql

create extension if not exists pgcrypto;

-- 1. Tables
create table if not exists public.admins (
    user_id uuid primary key references auth.users(id) on delete cascade,
    email text,
    created_at timestamptz not null default now()
);

create table if not exists public.classrooms (
    id uuid primary key default gen_random_uuid(),
    name text not null,
    team_a_name text not null default 'TEAM A',
    team_b_name text not null default 'TEAM B',
    join_code text not null unique,
    active_subject_id uuid,
    created_by uuid references auth.users(id) on delete set null,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create table if not exists public.subjects (
    id uuid primary key default gen_random_uuid(),
    classroom_id uuid not null references public.classrooms(id) on delete cascade,
    name text not null,
    score_a int not null default 0 check (score_a >= 0),
    score_b int not null default 0 check (score_b >= 0),
    sort_order int not null default 0,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

do $$
begin
    if not exists (
        select 1 from pg_constraint where conname = 'classrooms_active_subject_fk'
    ) then
        alter table public.classrooms
            add constraint classrooms_active_subject_fk
            foreign key (active_subject_id)
            references public.subjects(id)
            on delete set null;
    end if;
end $$;

create table if not exists public.score_events (
    id bigserial primary key,
    classroom_id uuid not null references public.classrooms(id) on delete cascade,
    subject_id uuid not null references public.subjects(id) on delete cascade,
    team text not null check (team in ('A', 'B', 'RESET')),
    delta int not null,
    source text not null default 'smartboard',
    created_at timestamptz not null default now()
);

create index if not exists idx_subjects_classroom_sort
    on public.subjects(classroom_id, sort_order, created_at);

create index if not exists idx_score_events_classroom_created
    on public.score_events(classroom_id, created_at desc);

-- 2. Helper Functions
create or replace function public.is_admin()
returns boolean
language sql
stable
security definer
set search_path = public
as $$
    select exists (
        select 1
        from public.admins
        where user_id = auth.uid()
    );
$$;

create or replace function public.generate_join_code()
returns text
language plpgsql
volatile
as $$
declare
    -- Excludes ambiguous characters: O, 0, I, 1
    chars constant text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
    code text := '';
    i int;
begin
    for i in 1..6 loop
        code := code || substr(chars, 1 + floor(random() * length(chars))::int, 1);
    end loop;
    return code;
end;
$$;

create or replace function public.normalize_join_code(p_code text)
returns text
language sql
immutable
as $$
    select replace(upper(trim(coalesce(p_code, ''))), '-', '');
$$;

-- 3. Row Level Security (Zero direct anon table access)
alter table public.admins enable row level security;
alter table public.classrooms enable row level security;
alter table public.subjects enable row level security;
alter table public.score_events enable row level security;

drop policy if exists "admins_self_select" on public.admins;
create policy "admins_self_select"
    on public.admins
    for select
    to authenticated
    using (user_id = auth.uid());

drop policy if exists "admins_manage_classrooms" on public.classrooms;
create policy "admins_manage_classrooms"
    on public.classrooms
    for all
    to authenticated
    using (public.is_admin())
    with check (public.is_admin());

drop policy if exists "admins_manage_subjects" on public.subjects;
create policy "admins_manage_subjects"
    on public.subjects
    for all
    to authenticated
    using (public.is_admin())
    with check (public.is_admin());

drop policy if exists "admins_manage_score_events" on public.score_events;
create policy "admins_manage_score_events"
    on public.score_events
    for all
    to authenticated
    using (public.is_admin())
    with check (public.is_admin());

-- 4. Device / Companion RPCs (Join-Code Gated, SECURITY DEFINER)
create or replace function public.pair_classroom(p_join_code text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    v_code text := public.normalize_join_code(p_join_code);
    v_classroom public.classrooms%rowtype;
    v_active_id uuid;
    v_subjects jsonb;
begin
    select *
    into v_classroom
    from public.classrooms
    where join_code = v_code
    limit 1;

    if not found then
        raise exception 'INVALID_JOIN_CODE';
    end if;

    v_active_id := v_classroom.active_subject_id;

    if v_active_id is null or not exists (
        select 1 from public.subjects
        where id = v_active_id and classroom_id = v_classroom.id
    ) then
        select id
        into v_active_id
        from public.subjects
        where classroom_id = v_classroom.id
        order by sort_order asc, created_at asc
        limit 1;

        if v_active_id is not null then
            update public.classrooms
            set active_subject_id = v_active_id,
                updated_at = now()
            where id = v_classroom.id;
        end if;
    end if;

    select coalesce(
        jsonb_agg(
            jsonb_build_object(
                'id', s.id,
                'name', s.name,
                'score_a', s.score_a,
                'score_b', s.score_b,
                'sort_order', s.sort_order
            )
            order by s.sort_order asc, s.created_at asc
        ),
        '[]'::jsonb
    )
    into v_subjects
    from public.subjects s
    where s.classroom_id = v_classroom.id;

    return jsonb_build_object(
        'classroom_id', v_classroom.id,
        'name', v_classroom.name,
        'team_a_name', v_classroom.team_a_name,
        'team_b_name', v_classroom.team_b_name,
        'join_code', v_classroom.join_code,
        'active_subject_id', v_active_id,
        'subjects', v_subjects
    );
end;
$$;

create or replace function public.get_classroom_state(p_join_code text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
begin
    return public.pair_classroom(p_join_code);
end;
$$;

create or replace function public.adjust_score(
    p_join_code text,
    p_subject_id uuid,
    p_team text,
    p_delta int,
    p_source text default 'smartboard'
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    v_code text := public.normalize_join_code(p_join_code);
    v_classroom_id uuid;
    v_team text := upper(trim(coalesce(p_team, '')));
    v_subject public.subjects%rowtype;
begin
    if v_team not in ('A', 'B') then
        raise exception 'INVALID_TEAM';
    end if;

    select id
    into v_classroom_id
    from public.classrooms
    where join_code = v_code
    limit 1;

    if v_classroom_id is null then
        raise exception 'INVALID_JOIN_CODE';
    end if;

    if v_team = 'A' then
        update public.subjects
        set score_a = greatest(0, score_a + p_delta),
            updated_at = now()
        where id = p_subject_id
          and classroom_id = v_classroom_id
        returning * into v_subject;
    else
        update public.subjects
        set score_b = greatest(0, score_b + p_delta),
            updated_at = now()
        where id = p_subject_id
          and classroom_id = v_classroom_id
        returning * into v_subject;
    end if;

    if not found then
        raise exception 'SUBJECT_NOT_FOUND';
    end if;

    insert into public.score_events (classroom_id, subject_id, team, delta, source)
    values (v_classroom_id, p_subject_id, v_team, p_delta, coalesce(nullif(trim(p_source), ''), 'smartboard'));

    return jsonb_build_object(
        'subject_id', v_subject.id,
        'score_a', v_subject.score_a,
        'score_b', v_subject.score_b,
        'updated_at', v_subject.updated_at
    );
end;
$$;

create or replace function public.reset_subject_scores(
    p_join_code text,
    p_subject_id uuid,
    p_source text default 'smartboard'
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    v_code text := public.normalize_join_code(p_join_code);
    v_classroom_id uuid;
    v_subject public.subjects%rowtype;
begin
    select id
    into v_classroom_id
    from public.classrooms
    where join_code = v_code
    limit 1;

    if v_classroom_id is null then
        raise exception 'INVALID_JOIN_CODE';
    end if;

    update public.subjects
    set score_a = 0,
        score_b = 0,
        updated_at = now()
    where id = p_subject_id
      and classroom_id = v_classroom_id
    returning * into v_subject;

    if not found then
        raise exception 'SUBJECT_NOT_FOUND';
    end if;

    insert into public.score_events (classroom_id, subject_id, team, delta, source)
    values (v_classroom_id, p_subject_id, 'RESET', 0, coalesce(nullif(trim(p_source), ''), 'smartboard'));

    return jsonb_build_object(
        'subject_id', v_subject.id,
        'score_a', 0,
        'score_b', 0,
        'updated_at', v_subject.updated_at
    );
end;
$$;

create or replace function public.set_active_subject(
    p_join_code text,
    p_subject_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    v_code text := public.normalize_join_code(p_join_code);
    v_classroom_id uuid;
begin
    select id
    into v_classroom_id
    from public.classrooms
    where join_code = v_code
    limit 1;

    if v_classroom_id is null then
        raise exception 'INVALID_JOIN_CODE';
    end if;

    if not exists (
        select 1 from public.subjects
        where id = p_subject_id and classroom_id = v_classroom_id
    ) then
        raise exception 'SUBJECT_NOT_FOUND';
    end if;

    update public.classrooms
    set active_subject_id = p_subject_id,
        updated_at = now()
    where id = v_classroom_id;

    return jsonb_build_object(
        'classroom_id', v_classroom_id,
        'active_subject_id', p_subject_id
    );
end;
$$;

-- 5. Admin RPCs
create or replace function public.admin_create_classroom(
    p_name text,
    p_team_a text default 'TEAM A',
    p_team_b text default 'TEAM B',
    p_subjects text[] default array['General']
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    v_code text;
    v_classroom_id uuid;
    v_first_subject_id uuid;
    v_subj_id uuid;
    v_subj_name text;
    v_idx int := 0;
    v_clean_subjects text[];
begin
    if not public.is_admin() then
        raise exception 'UNAUTHORIZED';
    end if;

    -- Generate unique 6-char join code
    loop
        v_code := public.generate_join_code();
        exit when not exists (select 1 from public.classrooms where join_code = v_code);
    end loop;

    insert into public.classrooms (name, team_a_name, team_b_name, join_code, created_by)
    values (
        coalesce(nullif(trim(p_name), ''), 'New Classroom'),
        coalesce(nullif(trim(p_team_a), ''), 'TEAM A'),
        coalesce(nullif(trim(p_team_b), ''), 'TEAM B'),
        v_code,
        auth.uid()
    )
    returning id into v_classroom_id;

    select coalesce(
        array_agg(trim(s)) filter (where trim(s) <> ''),
        array['General']
    )
    into v_clean_subjects
    from unnest(coalesce(p_subjects, array['General'])) as s;

    if array_length(v_clean_subjects, 1) is null then
        v_clean_subjects := array['General'];
    end if;

    foreach v_subj_name in array v_clean_subjects loop
        insert into public.subjects (classroom_id, name, sort_order)
        values (v_classroom_id, v_subj_name, v_idx)
        returning id into v_subj_id;

        if v_first_subject_id is null then
            v_first_subject_id := v_subj_id;
        end if;
        v_idx := v_idx + 1;
    end loop;

    update public.classrooms
    set active_subject_id = v_first_subject_id,
        updated_at = now()
    where id = v_classroom_id;

    return public.pair_classroom(v_code);
end;
$$;

create or replace function public.admin_rotate_join_code(p_classroom_id uuid)
returns text
language plpgsql
security definer
set search_path = public
as $$
declare
    v_code text;
begin
    if not public.is_admin() then
        raise exception 'UNAUTHORIZED';
    end if;

    loop
        v_code := public.generate_join_code();
        exit when not exists (select 1 from public.classrooms where join_code = v_code);
    end loop;

    update public.classrooms
    set join_code = v_code,
        updated_at = now()
    where id = p_classroom_id;

    if not found then
        raise exception 'CLASSROOM_NOT_FOUND';
    end if;

    return v_code;
end;
$$;

-- 6. Function Grants
revoke all on function public.pair_classroom(text) from public;
revoke all on function public.get_classroom_state(text) from public;
revoke all on function public.adjust_score(text, uuid, text, int, text) from public;
revoke all on function public.reset_subject_scores(text, uuid, text) from public;
revoke all on function public.set_active_subject(text, uuid) from public;
revoke all on function public.admin_create_classroom(text, text, text, text[]) from public;
revoke all on function public.admin_rotate_join_code(uuid) from public;

grant execute on function public.pair_classroom(text) to anon, authenticated;
grant execute on function public.get_classroom_state(text) to anon, authenticated;
grant execute on function public.adjust_score(text, uuid, text, int, text) to anon, authenticated;
grant execute on function public.reset_subject_scores(text, uuid, text) to anon, authenticated;
grant execute on function public.set_active_subject(text, uuid) to anon, authenticated;
grant execute on function public.admin_create_classroom(text, text, text, text[]) to authenticated;
grant execute on function public.admin_rotate_join_code(uuid) to authenticated;
