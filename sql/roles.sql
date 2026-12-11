-- The Hub Coworking: the application's own database login (PostgreSQL 17 or newer; tested on 18.7)
-- Run as postgres after schema.sql, seed.sql and improvement.sql, and again after any
-- re-run of schema.sql (dropping the tables drops their grants). Re-runnable.
--
-- hub_app gets only what the application needs, so the audit trail stays trustworthy:
--   * it can read the audit log but not write, change or delete it. The audit triggers
--     write it with the schema owner's rights (SECURITY DEFINER in schema.sql);
--   * it cannot delete or rewrite history. On plan prices it may only set valid_to, and
--     on plan holdings valid_to and the business address; the schema's triggers allow
--     valid_to to be set only while a period is still open. On invoices it may only
--     change the status, to mark one paid or void, and lines can be added only while an
--     invoice is ISSUED. On bookings it may change who, what and when, but not the
--     booking's id or when it was made;
--   * it owns nothing, so it cannot drop tables, disable triggers or truncate.
--
-- This script sets no password. Set one once, interactively, so it is never stored in
-- a file:   psql -h localhost -U postgres -d hub -c "\password hub_app"

DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'hub_app') THEN
        CREATE ROLE hub_app LOGIN;
    END IF;
    EXECUTE format('GRANT CONNECT ON DATABASE %I TO hub_app', current_database());
END;
$$;

GRANT USAGE ON SCHEMA public TO hub_app;

-- Start from nothing, then grant table by table.
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM hub_app;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO hub_app;  -- includes audit_log and views

GRANT INSERT, UPDATE, DELETE ON company, member TO hub_app;
GRANT INSERT, DELETE ON booking TO hub_app;
GRANT UPDATE (member_id, resource_id, starts_at, ends_at) ON booking TO hub_app;
GRANT INSERT ON plan_price, membership, invoice, invoice_line TO hub_app;
GRANT UPDATE (valid_to) ON plan_price TO hub_app;
GRANT UPDATE (valid_to, business_address) ON membership TO hub_app;
GRANT UPDATE (status) ON invoice TO hub_app;

DO $$
BEGIN
    IF has_table_privilege('hub_app', 'audit_log', 'INSERT, UPDATE, DELETE, TRUNCATE') THEN
        RAISE EXCEPTION 'hub_app must not be able to change audit_log';
    END IF;
    IF has_column_privilege('hub_app', 'plan_price', 'monthly_fee_ghs', 'UPDATE') THEN
        RAISE EXCEPTION 'hub_app must not be able to rewrite a past price';
    END IF;
    RAISE NOTICE 'OK: hub_app can use the data but cannot change the audit log or history';
END;
$$;
