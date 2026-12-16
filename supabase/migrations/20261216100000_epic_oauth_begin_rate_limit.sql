-- Short-lived, hashed client buckets for the public Epic OAuth state-registration endpoint.
-- The Edge Function supplies only a SHA-256 digest of Cloudflare's ingress client IP.
create table if not exists public.epic_oauth_begin_rate_limits (
    client_key text primary key
        check (client_key ~ '^[0-9a-f]{64}$'),
    window_started_at timestamptz not null,
    request_count integer not null
        check (request_count between 1 and 11),
    updated_at timestamptz not null
);

create index if not exists epic_oauth_begin_rate_limits_updated_at_idx
    on public.epic_oauth_begin_rate_limits (updated_at);

alter table public.epic_oauth_begin_rate_limits enable row level security;
revoke all on table public.epic_oauth_begin_rate_limits
    from public, anon, authenticated;
grant select, insert, update, delete on table public.epic_oauth_begin_rate_limits
    to service_role;

create or replace function public.consume_epic_oauth_begin_quota(p_client_key text)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
    current_time timestamptz := clock_timestamp();
    request_allowed boolean;
begin
    if p_client_key is null or p_client_key !~ '^[0-9a-f]{64}$' then
        raise exception 'invalid Epic OAuth quota key'
            using errcode = '22023';
    end if;

    -- Bound opportunistic cleanup so each invocation removes at most 100 stale buckets.
    delete from public.epic_oauth_begin_rate_limits
    where client_key in (
        select client_key
        from public.epic_oauth_begin_rate_limits
        where updated_at < current_time - interval '15 minutes'
        order by updated_at
        limit 100
    );

    -- Atomic upsert serializes concurrent requests for the same client key.
    -- Permit 10 registrations in a rolling 60-second window; saturate at 11
    -- so repeated rejected calls cannot grow the counter without bound.
    insert into public.epic_oauth_begin_rate_limits as existing (
        client_key,
        window_started_at,
        request_count,
        updated_at
    )
    values (p_client_key, current_time, 1, current_time)
    on conflict (client_key) do update
    set
        window_started_at = case
            when existing.window_started_at <= current_time - interval '60 seconds'
                then current_time
            else existing.window_started_at
        end,
        request_count = case
            when existing.window_started_at <= current_time - interval '60 seconds'
                then 1
            else least(existing.request_count + 1, 11)
        end,
        updated_at = current_time
    returning request_count <= 10 into request_allowed;

    return request_allowed;
end;
$$;

revoke all on function public.consume_epic_oauth_begin_quota(text)
    from public, anon, authenticated;
grant execute on function public.consume_epic_oauth_begin_quota(text)
    to service_role;
