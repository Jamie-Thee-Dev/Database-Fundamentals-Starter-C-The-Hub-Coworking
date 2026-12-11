-- The Hub Coworking: proof that the business rules are enforced by the schema.
-- Run after schema.sql and seed.sql:
--   psql -v ON_ERROR_STOP=1 -d hub -f sql/constraint_checks.sql
-- Most checks try to break a rule and expect the database to refuse; two confirm that a
-- valid booking is still accepted, one checks time zones, and the last checks the audit log.
-- Everything runs in one transaction that is rolled back, so no data changes.

\set ON_ERROR_STOP on

BEGIN;

-- Passes only if the change is refused by the named constraint, so a check that is
-- stopped by some other rule, for the wrong reason, fails instead of printing OK.
CREATE FUNCTION pg_temp.expect_refusal(check_name TEXT, expected_constraint TEXT,
    bad_sql TEXT) RETURNS void
LANGUAGE plpgsql AS $$
DECLARE
    refused_by TEXT;
BEGIN
    BEGIN
        EXECUTE bad_sql;
    EXCEPTION WHEN integrity_constraint_violation OR exclusion_violation
                 OR check_violation OR unique_violation OR foreign_key_violation THEN
        GET STACKED DIAGNOSTICS refused_by = CONSTRAINT_NAME;
        IF refused_by IS DISTINCT FROM expected_constraint THEN
            RAISE EXCEPTION 'FAILED: % was refused by %, not %',
                check_name, refused_by, expected_constraint;
        END IF;
        RAISE NOTICE 'OK refused: % (%)', check_name, refused_by;
        RETURN;
    END;
    RAISE EXCEPTION 'FAILED: % was accepted', check_name;
END;
$$;

CREATE FUNCTION pg_temp.expect_success(check_name TEXT, good_sql TEXT) RETURNS void
LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE good_sql;
    RAISE NOTICE 'OK accepted: %', check_name;
END;
$$;

-- 1. Double-booking, including a longer booking that overlaps one existing hour.
SELECT pg_temp.expect_refusal('same room, same hour (the original booking 45)',
    'booking_no_double_booking', $q$
    INSERT INTO booking (member_id, resource_id, starts_at, ends_at)
    SELECT m.member_id, r.resource_id, '2025-02-20 11:00+00', '2025-02-20 12:00+00'
    FROM member m, resource r WHERE m.email = 'zainab@sahelfoods.com' AND r.name = 'Room A'
$q$);
SELECT pg_temp.expect_refusal('3-hour booking overlapping one booked hour',
    'booking_no_double_booking', $q$
    INSERT INTO booking (member_id, resource_id, starts_at, ends_at)
    SELECT m.member_id, r.resource_id, '2025-02-20 10:00+00', '2025-02-20 13:00+00'
    FROM member m, resource r WHERE m.email = 'kojo.anane@example.com' AND r.name = 'Room A'
$q$);
SELECT pg_temp.expect_success('booking that starts as the previous one ends', $q$
    INSERT INTO booking (member_id, resource_id, starts_at, ends_at)
    SELECT m.member_id, r.resource_id, '2025-02-20 12:00+00', '2025-02-20 13:00+00'
    FROM member m, resource r WHERE m.email = 'zainab@sahelfoods.com' AND r.name = 'Room A'
$q$);
SELECT pg_temp.expect_success('same hour, different room', $q$
    INSERT INTO booking (member_id, resource_id, starts_at, ends_at)
    SELECT m.member_id, r.resource_id, '2025-02-20 11:00+00', '2025-02-20 12:00+00'
    FROM member m, resource r WHERE m.email = 'zainab@sahelfoods.com' AND r.name = 'Room B'
$q$);

-- 2. Whole hours only, and the end after the start.
SELECT pg_temp.expect_refusal('booking at half past the hour',
    'booking_whole_hours', $q$
    INSERT INTO booking (member_id, resource_id, starts_at, ends_at)
    SELECT m.member_id, r.resource_id, '2025-03-03 09:30+00', '2025-03-03 10:30+00'
    FROM member m, resource r WHERE m.email = 'kojo.anane@example.com' AND r.name = 'Desk 1'
$q$);
SELECT pg_temp.expect_refusal('booking that ends before it starts',
    'booking_ends_after_start', $q$
    INSERT INTO booking (member_id, resource_id, starts_at, ends_at)
    SELECT m.member_id, r.resource_id, '2025-03-03 10:00+00', '2025-03-03 09:00+00'
    FROM member m, resource r WHERE m.email = 'kojo.anane@example.com' AND r.name = 'Desk 1'
$q$);

-- 3. The whole-hour rule does not depend on the session's time zone. In a UTC+05:30
--    zone, local clock minutes are never :00, yet a whole Accra hour must be accepted.
SET LOCAL TimeZone = 'Asia/Kolkata';
SELECT pg_temp.expect_success('whole-hour booking made from a UTC+05:30 session', $q$
    INSERT INTO booking (member_id, resource_id, starts_at, ends_at)
    SELECT m.member_id, r.resource_id,
           '2025-03-04 10:00 Africa/Accra', '2025-03-04 11:00 Africa/Accra'
    FROM member m, resource r WHERE m.email = 'kojo.anane@example.com' AND r.name = 'Desk 1'
$q$);
SET LOCAL TimeZone = 'Africa/Accra';

-- 4. One member per email address, whatever the capitals (finding D2).
SELECT pg_temp.expect_refusal('email in a non-canonical form (LINDA@owusuco.com)',
    'member_email_check', $q$
    INSERT INTO member (full_name, email) VALUES ('Linda Owusu', 'LINDA@owusuco.com')
$q$);
SELECT pg_temp.expect_refusal('second member with an existing email',
    'member_email_key', $q$
    INSERT INTO member (full_name, email) VALUES ('Linda O.', 'linda@owusuco.com')
$q$);

-- 5. Plan history cannot contradict itself.
SELECT pg_temp.expect_refusal('member on two plans on the same day',
    'membership_no_overlap', $q$
    INSERT INTO membership (member_id, plan_code, valid_from)
    SELECT member_id, 'STUDIO', DATE '2025-02-10' FROM member WHERE email = 'nii@armahdigital.com'
$q$);
SELECT pg_temp.expect_refusal('two prices in force for one plan',
    'plan_price_no_overlap', $q$
    INSERT INTO plan_price VALUES ('FLEX', DATE '2025-02-01', NULL, 350, 4, 60)
$q$);
SELECT pg_temp.expect_refusal('virtual-office plan with a desk',
    'virtual_plan_has_no_desk', $q$
    INSERT INTO plan (plan_code, plan_kind, includes_desk_access)
    VALUES ('VIRTUAL', 'VIRTUAL', TRUE)
$q$);

-- 6. Invoices stay consistent.
SELECT pg_temp.expect_refusal('invoice raised under another member''s membership',
    'invoice_membership_id_member_id_fkey', $q$
    INSERT INTO invoice (invoice_no, member_id, membership_id, billing_month, issued_on, status)
    SELECT 'INV-900', nii.member_id, zm.membership_id,
           DATE '2025-03-01', DATE '2025-03-31', 'ISSUED'
    FROM member nii, membership zm JOIN member z ON z.member_id = zm.member_id
    WHERE nii.email = 'nii@armahdigital.com' AND z.email = 'zainab@sahelfoods.com'
    LIMIT 1
$q$);
SELECT pg_temp.expect_refusal('invoice issued before its billing month starts',
    'invoice_issued_after_month_start', $q$
    UPDATE invoice SET issued_on = DATE '2024-12-31' WHERE invoice_no = 'INV-001'
$q$);
SELECT pg_temp.expect_refusal('second invoice for the same member and month',
    'invoice_member_id_billing_month_key', $q$
    INSERT INTO invoice (invoice_no, member_id, membership_id, billing_month, issued_on, status)
    SELECT 'INV-901', member_id, membership_id, DATE '2025-02-01', DATE '2025-02-28', 'ISSUED'
    FROM invoice WHERE invoice_no = 'INV-002'
$q$);

-- 7. History cannot be deleted out from under invoices and bookings.
SELECT pg_temp.expect_refusal('deleting a member who has plan history, bookings and invoices',
    'membership_member_id_fkey', $q$
    DELETE FROM member WHERE email = 'bright@voltalabs.com'
$q$);
SELECT pg_temp.expect_refusal('deleting a plan that has price history',
    'plan_price_plan_code_fkey', $q$
    DELETE FROM plan WHERE plan_code = 'FLEX'
$q$);

-- 8. The audit log records who changed a booking and when.
SET LOCAL app.staff_user = 'front-desk.ama';
UPDATE booking SET ends_at = ends_at + INTERVAL '1 hour' WHERE booking_id = 46;
DO $$
DECLARE
    entry audit_log%ROWTYPE;
BEGIN
    SELECT * INTO entry FROM audit_log
     WHERE table_name = 'booking' AND row_key = '46' AND action = 'UPDATE'
     ORDER BY audit_id DESC LIMIT 1;
    IF entry.changed_by IS DISTINCT FROM 'front-desk.ama' THEN
        RAISE EXCEPTION 'FAILED: audit entry missing or wrong author: %', entry.changed_by;
    END IF;
    RAISE NOTICE 'OK audited: booking 46 changed by %, old end %, new end %',
        entry.changed_by, entry.old_values ->> 'ends_at', entry.new_values ->> 'ends_at';
END;
$$;

ROLLBACK;
