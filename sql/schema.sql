-- The Hub Coworking: physical schema (PostgreSQL 17 or newer; tested on 18.7)
-- Run with: psql -v ON_ERROR_STOP=1 -d hub -f sql/schema.sql
-- Re-runnable: drops and recreates every object it owns.
-- Decisions referenced as A1..A15 are explained in MODEL.md (ambiguity log).

\set ON_ERROR_STOP on

DROP TABLE IF EXISTS audit_log, invoice_line, invoice, booking, resource,
                     membership, plan_price, plan, member, company CASCADE;
DROP FUNCTION IF EXISTS audit_row_change() CASCADE;
DROP FUNCTION IF EXISTS refuse_reopening_a_closed_period() CASCADE;
DROP FUNCTION IF EXISTS refuse_lines_on_settled_invoice() CASCADE;

-- Needed so an exclusion constraint can combine "=" on an id with "&&" on a range.
CREATE EXTENSION IF NOT EXISTS btree_gist;

-- ---------------------------------------------------------------------------
-- People
-- ---------------------------------------------------------------------------

CREATE TABLE company (
    company_id  INT  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name        TEXT NOT NULL UNIQUE CHECK (btrim(name) <> '')
);

CREATE TABLE member (
    member_id   INT  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    full_name   TEXT NOT NULL CHECK (btrim(full_name) <> ''),
    -- Stored in one canonical form, so 'LINDA@owusuco.com' and 'linda@owusuco.com'
    -- can never become two members (finding D2).
    email       TEXT NOT NULL UNIQUE
                CHECK (email = lower(btrim(email)) AND email LIKE '%_@_%'),
    -- Nullable: freelancers have no company.
    -- RESTRICT: a company with members cannot be deleted out from under them.
    company_id  INT REFERENCES company (company_id) ON DELETE RESTRICT
);
CREATE INDEX member_company_id_idx ON member (company_id);

-- ---------------------------------------------------------------------------
-- Plans, their prices over time, and who held which plan when
-- ---------------------------------------------------------------------------

CREATE TABLE plan (
    plan_code                 TEXT PRIMARY KEY CHECK (plan_code ~ '^[A-Z_]+$'),
    plan_kind                 TEXT NOT NULL CHECK (plan_kind IN ('PHYSICAL', 'VIRTUAL')),
    includes_desk_access      BOOLEAN NOT NULL,
    includes_mail_handling    BOOLEAN NOT NULL DEFAULT FALSE,
    includes_business_address BOOLEAN NOT NULL DEFAULT FALSE,
    -- A virtual-office plan never comes with a physical desk (A12).
    CONSTRAINT virtual_plan_has_no_desk
        CHECK (plan_kind = 'PHYSICAL' OR NOT includes_desk_access)
);

-- Prices change over time; a past invoice must stay explainable (A6, A7).
CREATE TABLE plan_price (
    -- RESTRICT: a plan with price history cannot be deleted.
    plan_code            TEXT    NOT NULL REFERENCES plan (plan_code) ON DELETE RESTRICT,
    valid_from           DATE    NOT NULL,
    valid_to             DATE,   -- NULL = still in force; the range is [valid_from, valid_to)
    monthly_fee_ghs      NUMERIC(10, 2) NOT NULL CHECK (monthly_fee_ghs >= 0),
    included_room_hours  INT            NOT NULL CHECK (included_room_hours >= 0),
    extra_room_hour_ghs  NUMERIC(10, 2) NOT NULL CHECK (extra_room_hour_ghs >= 0),
    PRIMARY KEY (plan_code, valid_from),
    CHECK (valid_to IS NULL OR valid_to > valid_from),
    -- A plan can never have two prices in force on the same day.
    CONSTRAINT plan_price_no_overlap EXCLUDE USING gist (
        plan_code WITH =,
        daterange(valid_from, valid_to, '[)') WITH &&
    )
);

-- One row per period a member held a plan. A plan change closes one row and opens
-- the next, so the old plan is never lost (finding D4).
CREATE TABLE membership (
    membership_id  INT  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- RESTRICT: membership history is needed to explain invoices; never cascade it away.
    member_id      INT  NOT NULL REFERENCES member (member_id) ON DELETE RESTRICT,
    plan_code      TEXT NOT NULL REFERENCES plan (plan_code)   ON DELETE RESTRICT,
    valid_from     DATE NOT NULL,
    valid_to       DATE,  -- NULL = current; the range is [valid_from, valid_to)
    -- Address assigned to a virtual-office member (A12).
    business_address TEXT,
    CHECK (valid_to IS NULL OR valid_to > valid_from),
    -- Lets invoice prove its membership belongs to the same member (composite FK below).
    UNIQUE (membership_id, member_id),
    -- A member can never be on two plans on the same day.
    CONSTRAINT membership_no_overlap EXCLUDE USING gist (
        member_id WITH =,
        daterange(valid_from, valid_to, '[)') WITH &&
    )
);
-- Speeds up the RESTRICT check when a plan is deleted, and "who is on plan X" lookups.
CREATE INDEX membership_plan_code_idx ON membership (plan_code);

-- ---------------------------------------------------------------------------
-- Rooms, desks and bookings
-- ---------------------------------------------------------------------------

CREATE TABLE resource (
    resource_id    INT  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name           TEXT NOT NULL UNIQUE CHECK (btrim(name) <> ''),
    resource_type  TEXT NOT NULL CHECK (resource_type IN ('ROOM', 'DESK'))
);

-- A booking is a whole-hour range (A1). BY DEFAULT identity so the seed can keep the
-- booking_id from the original export, which staff may quote in a dispute.
CREATE TABLE booking (
    booking_id   INT  GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    -- RESTRICT: bookings are billing evidence; deleting a member must not erase them.
    member_id    INT  NOT NULL REFERENCES member (member_id)     ON DELETE RESTRICT,
    resource_id  INT  NOT NULL REFERENCES resource (resource_id) ON DELETE RESTRICT,
    starts_at    TIMESTAMPTZ NOT NULL,
    ends_at      TIMESTAMPTZ NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT booking_ends_after_start CHECK (ends_at > starts_at),
    -- Rooms and desks are booked in whole hours of Accra time. Naming the time zone makes
    -- the check give the same answer whatever the server's or session's time zone is.
    CONSTRAINT booking_whole_hours CHECK (
        date_trunc('hour', starts_at, 'Africa/Accra') = starts_at
        AND date_trunc('hour', ends_at, 'Africa/Accra') = ends_at
    ),
    -- THE business rule: a room or desk can never be booked twice for the same hour.
    -- The database refuses any booking whose hours overlap another booking of the
    -- same resource. '[)' means 09:00-10:00 and 10:00-11:00 do not clash.
    CONSTRAINT booking_no_double_booking EXCLUDE USING gist (
        resource_id WITH =,
        tstzrange(starts_at, ends_at, '[)') WITH &&
    )
);
CREATE INDEX booking_member_id_idx ON booking (member_id);

-- ---------------------------------------------------------------------------
-- Invoices
-- ---------------------------------------------------------------------------

CREATE TABLE invoice (
    invoice_no     TEXT PRIMARY KEY CHECK (invoice_no ~ '^INV-[0-9]{3,}$'),
    member_id      INT  NOT NULL,
    -- The plan the invoice was raised under, recorded when it is raised (A5),
    -- so a dispute never depends on guessing from history. seed.sql checks that each
    -- invoice's membership was in force during its billing month.
    membership_id  INT  NOT NULL,
    billing_month  DATE NOT NULL CHECK (extract(day FROM billing_month) = 1),
    issued_on      DATE NOT NULL
                   CONSTRAINT invoice_issued_after_month_start CHECK (issued_on >= billing_month),
    status         TEXT NOT NULL CHECK (status IN ('ISSUED', 'PAID', 'VOID')),
    -- One invoice per member per month.
    UNIQUE (member_id, billing_month),
    -- RESTRICT: invoices are financial records; they are voided, never deleted with
    -- their member or membership.
    FOREIGN KEY (member_id) REFERENCES member (member_id) ON DELETE RESTRICT,
    -- Composite key: the membership must belong to the invoiced member.
    FOREIGN KEY (membership_id, member_id)
        REFERENCES membership (membership_id, member_id) ON DELETE RESTRICT
);
CREATE INDEX invoice_membership_id_idx ON invoice (membership_id);

-- Amounts are stored, with the unit price copied in when the invoice is raised (A6).
CREATE TABLE invoice_line (
    invoice_line_id  INT  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- CASCADE: a line is part of its invoice and means nothing without it.
    invoice_no       TEXT NOT NULL REFERENCES invoice (invoice_no) ON DELETE CASCADE,
    line_type        TEXT NOT NULL CHECK (line_type IN ('MONTHLY_FEE', 'EXTRA_ROOM_HOURS')),
    quantity         NUMERIC(8, 2)  NOT NULL CHECK (quantity > 0),
    unit_price_ghs   NUMERIC(10, 2) NOT NULL CHECK (unit_price_ghs >= 0)
);
CREATE INDEX invoice_line_invoice_no_idx ON invoice_line (invoice_no);

-- ---------------------------------------------------------------------------
-- History rules: a closed period and a settled invoice stay as they were
-- ---------------------------------------------------------------------------

-- A plan holding or a price period can be closed once, by setting valid_to while it is
-- NULL. After that its dates are history, and Q5 and past invoices depend on them.
CREATE FUNCTION refuse_reopening_a_closed_period() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.valid_to IS NOT NULL AND (NEW.valid_from, NEW.valid_to)
                                    IS DISTINCT FROM (OLD.valid_from, OLD.valid_to) THEN
        RAISE EXCEPTION 'A closed % period cannot be changed', TG_TABLE_NAME
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER membership_closed_period BEFORE UPDATE ON membership
    FOR EACH ROW EXECUTE FUNCTION refuse_reopening_a_closed_period();
CREATE TRIGGER plan_price_closed_period BEFORE UPDATE ON plan_price
    FOR EACH ROW EXECUTE FUNCTION refuse_reopening_a_closed_period();

-- Lines are added while an invoice is ISSUED. Once it is PAID or VOID its total is a
-- settled fact, so no line can be added, changed or removed.
CREATE FUNCTION refuse_lines_on_settled_invoice() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    invoice_status TEXT;
BEGIN
    SELECT status INTO invoice_status FROM invoice
     WHERE invoice_no = CASE WHEN TG_OP = 'DELETE' THEN OLD.invoice_no ELSE NEW.invoice_no END;
    IF invoice_status IN ('PAID', 'VOID') THEN
        RAISE EXCEPTION 'Invoice is %: its lines cannot change', invoice_status
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END;
$$;

CREATE TRIGGER invoice_line_settled BEFORE INSERT OR UPDATE OR DELETE ON invoice_line
    FOR EACH ROW EXECUTE FUNCTION refuse_lines_on_settled_invoice();

-- ---------------------------------------------------------------------------
-- Audit: who changed a booking, a price, a plan holding or an invoice, and when (A7, A8)
-- ---------------------------------------------------------------------------

CREATE TABLE audit_log (
    audit_id    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    table_name  TEXT NOT NULL,
    row_key     TEXT NOT NULL,
    action      TEXT NOT NULL CHECK (action IN ('INSERT', 'UPDATE', 'DELETE')),
    old_values  JSONB,
    new_values  JSONB,
    changed_by  TEXT NOT NULL,   -- staff member named by the application (A8)
    db_user     TEXT NOT NULL,   -- database login that made the change: cannot be faked
    changed_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX audit_log_row_idx ON audit_log (table_name, row_key);

-- The application identifies the staff member per transaction with
--   SET LOCAL app.staff_user = 'ama.k';
-- Without it, the database login is recorded instead (A8). Any client can set that
-- setting, so the authenticated login is also kept, in db_user (session_user).
-- SECURITY DEFINER: the function writes to audit_log with its owner's rights, so the
-- application's login needs no INSERT, UPDATE or DELETE right on audit_log (roles.sql).
-- TG_ARGV[0] names the primary-key column(s), comma-separated.
CREATE FUNCTION audit_row_change() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp AS $$
DECLARE
    row_data JSONB := to_jsonb(CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END);
    key_text TEXT;
BEGIN
    SELECT string_agg(row_data ->> key_column, ',')
      INTO key_text
      FROM unnest(string_to_array(TG_ARGV[0], ',')) AS key_column;

    INSERT INTO audit_log (table_name, row_key, action, old_values, new_values,
                           changed_by, db_user)
    VALUES (
        TG_TABLE_NAME,
        key_text,
        TG_OP,
        CASE WHEN TG_OP <> 'INSERT' THEN to_jsonb(OLD) END,
        CASE WHEN TG_OP <> 'DELETE' THEN to_jsonb(NEW) END,
        coalesce(nullif(current_setting('app.staff_user', true), ''), session_user),
        session_user
    );
    RETURN NULL;  -- AFTER trigger: return value is ignored
END;
$$;

CREATE TRIGGER booking_audit      AFTER INSERT OR UPDATE OR DELETE ON booking
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('booking_id');
CREATE TRIGGER plan_price_audit   AFTER INSERT OR UPDATE OR DELETE ON plan_price
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('plan_code,valid_from');
CREATE TRIGGER membership_audit   AFTER INSERT OR UPDATE OR DELETE ON membership
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('membership_id');
CREATE TRIGGER invoice_audit      AFTER INSERT OR UPDATE OR DELETE ON invoice
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('invoice_no');
CREATE TRIGGER invoice_line_audit AFTER INSERT OR UPDATE OR DELETE ON invoice_line
    FOR EACH ROW EXECUTE FUNCTION audit_row_change('invoice_line_id');
