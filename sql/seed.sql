-- The Hub Coworking: seed data from data/*.csv (PostgreSQL 17 or newer; tested on 18.7)
-- Run after schema.sql:  psql -v ON_ERROR_STOP=1 -d hub -f sql/seed.sql
-- All times are Africa/Accra, which is UTC+0 all year.

\set ON_ERROR_STOP on

BEGIN;

-- Recorded as the author of every row below in audit_log.
SET LOCAL app.staff_user = 'seed-script';

-- ---------------------------------------------------------------------------
-- Companies and members (findings D2, D3; decision A4)
-- ---------------------------------------------------------------------------
-- "Freelance" in the export is not a company: those members get no company.
-- Green Ghana and Efua's name are inferred from efua@greenghana.org (A4).
INSERT INTO company (name) VALUES
    ('Volta Labs'), ('Owusu & Co'), ('Armah Digital'),
    ('Sahel Foods'), ('Bello Logistics'), ('Green Ghana');

INSERT INTO member (full_name, email, company_id)
SELECT m.full_name, m.email, c.company_id
FROM (VALUES
    ('Bright Asare', 'bright@voltalabs.com',     'Volta Labs'),
    ('Kojo Anane',   'kojo.anane@example.com',   NULL),
    ('Linda Owusu',  'linda@owusuco.com',        'Owusu & Co'),  -- also the LINDA@ row (D2)
    ('Naa Dedei',    'naa.dedei@example.com',    NULL),
    ('Nii Armah',    'nii@armahdigital.com',     'Armah Digital'),
    ('Zainab Musah', 'zainab@sahelfoods.com',    'Sahel Foods'),
    ('Tunde Bello',  'tunde@bellologistics.com', 'Bello Logistics'),
    ('Efua',         'efua@greenghana.org',      'Green Ghana')   -- surname unknown (A4)
) AS m (full_name, email, company_name)
LEFT JOIN company c ON c.name = m.company_name;

-- ---------------------------------------------------------------------------
-- Plans and prices (data/plans.csv). Prices assumed in force from 2025-01-01 (A3).
-- ---------------------------------------------------------------------------
INSERT INTO plan (plan_code, plan_kind, includes_desk_access) VALUES
    ('FLEX',     'PHYSICAL', TRUE),
    ('RESIDENT', 'PHYSICAL', TRUE),
    ('STUDIO',   'PHYSICAL', TRUE);

INSERT INTO plan_price
    (plan_code, valid_from, monthly_fee_ghs, included_room_hours, extra_room_hour_ghs)
VALUES
    ('FLEX',     DATE '2025-01-01',  300,  4, 60),
    ('RESIDENT', DATE '2025-01-01',  900, 10, 50),
    ('STUDIO',   DATE '2025-01-01', 2000, 30, 40);

-- ---------------------------------------------------------------------------
-- Membership history (data/plan_changes.csv; decisions A3, A4)
-- A change on date D closes the old plan at D and opens the new one at D.
-- ---------------------------------------------------------------------------
INSERT INTO membership (member_id, plan_code, valid_from, valid_to)
SELECT m.member_id, h.plan_code, h.valid_from, h.valid_to
FROM (VALUES
    ('bright@voltalabs.com',     'RESIDENT', DATE '2025-01-01', DATE '2025-01-15'),
    ('bright@voltalabs.com',     'STUDIO',   DATE '2025-01-15', NULL),
    ('zainab@sahelfoods.com',    'RESIDENT', DATE '2025-01-01', DATE '2025-02-01'),
    ('zainab@sahelfoods.com',    'FLEX',     DATE '2025-02-01', NULL),
    ('kojo.anane@example.com',   'FLEX',     DATE '2025-01-01', NULL),
    ('linda@owusuco.com',        'RESIDENT', DATE '2025-01-01', NULL),
    ('naa.dedei@example.com',    'FLEX',     DATE '2025-01-01', NULL),
    ('nii@armahdigital.com',     'RESIDENT', DATE '2025-01-01', NULL),
    ('tunde@bellologistics.com', 'RESIDENT', DATE '2025-01-01', NULL),
    ('efua@greenghana.org',      'STUDIO',   DATE '2025-01-01', NULL)
) AS h (email, plan_code, valid_from, valid_to)
JOIN member m ON m.email = h.email;

-- ---------------------------------------------------------------------------
-- Rooms and desks
-- ---------------------------------------------------------------------------
INSERT INTO resource (name, resource_type) VALUES
    ('Room A', 'ROOM'), ('Room B', 'ROOM'),
    ('Desk 1', 'DESK'), ('Desk 2', 'DESK'), ('Desk 3', 'DESK');

-- ---------------------------------------------------------------------------
-- Bookings (data/bookings.csv): one row per booked hour, original booking_id kept.
-- Booking 45 (Zainab, Room A, 2025-02-20 11:00) is left out: it double-books
-- booking 44 (Nii), and the database refuses it (finding D1, decision A14).
-- ---------------------------------------------------------------------------
INSERT INTO booking (booking_id, member_id, resource_id, starts_at, ends_at)
SELECT b.booking_id, m.member_id, r.resource_id,
       (b.hour_starting || ' Africa/Accra')::timestamptz,
       (b.hour_starting || ' Africa/Accra')::timestamptz + INTERVAL '1 hour'
FROM (VALUES
    ( 1, 'bright@voltalabs.com', 'Room B', '2025-02-03 09:00'),
    ( 2, 'bright@voltalabs.com', 'Room B', '2025-02-03 13:00'),
    ( 3, 'kojo.anane@example.com', 'Desk 1', '2025-02-04 13:00'),
    ( 4, 'bright@voltalabs.com', 'Room B', '2025-02-04 14:00'),
    ( 5, 'linda@owusuco.com', 'Room B', '2025-02-04 15:00'),
    ( 6, 'linda@owusuco.com', 'Desk 1', '2025-02-05 12:00'),
    ( 7, 'naa.dedei@example.com', 'Room A', '2025-02-05 16:00'),
    ( 8, 'naa.dedei@example.com', 'Desk 1', '2025-02-06 14:00'),
    ( 9, 'kojo.anane@example.com', 'Desk 1', '2025-02-06 15:00'),
    (10, 'naa.dedei@example.com', 'Room A', '2025-02-07 11:00'),
    (11, 'naa.dedei@example.com', 'Desk 1', '2025-02-07 16:00'),
    (12, 'kojo.anane@example.com', 'Desk 3', '2025-02-10 10:00'),
    (13, 'linda@owusuco.com', 'Room A', '2025-02-10 12:00'),
    (14, 'nii@armahdigital.com', 'Desk 3', '2025-02-10 13:00'),
    (15, 'naa.dedei@example.com', 'Desk 1', '2025-02-10 14:00'),
    (16, 'naa.dedei@example.com', 'Room B', '2025-02-10 15:00'),
    (17, 'zainab@sahelfoods.com', 'Desk 1', '2025-02-10 16:00'),
    (18, 'zainab@sahelfoods.com', 'Desk 2', '2025-02-11 09:00'),
    (19, 'zainab@sahelfoods.com', 'Room B', '2025-02-11 12:00'),
    (20, 'linda@owusuco.com', 'Room A', '2025-02-11 14:00'),
    (21, 'zainab@sahelfoods.com', 'Desk 1', '2025-02-11 16:00'),
    (22, 'zainab@sahelfoods.com', 'Desk 1', '2025-02-12 14:00'),
    (23, 'nii@armahdigital.com', 'Desk 1', '2025-02-12 15:00'),
    (24, 'linda@owusuco.com', 'Room B', '2025-02-13 11:00'),
    (25, 'naa.dedei@example.com', 'Room B', '2025-02-14 09:00'),
    (26, 'nii@armahdigital.com', 'Desk 1', '2025-02-14 12:00'),
    (27, 'kojo.anane@example.com', 'Room B', '2025-02-14 13:00'),
    (28, 'bright@voltalabs.com', 'Desk 2', '2025-02-17 14:00'),
    (29, 'kojo.anane@example.com', 'Room B', '2025-02-19 11:00'),
    (30, 'zainab@sahelfoods.com', 'Desk 3', '2025-02-19 15:00'),
    (31, 'naa.dedei@example.com', 'Desk 2', '2025-02-20 11:00'),
    (32, 'naa.dedei@example.com', 'Desk 3', '2025-02-20 12:00'),
    (33, 'nii@armahdigital.com', 'Room B', '2025-02-20 14:00'),
    (34, 'nii@armahdigital.com', 'Desk 3', '2025-02-21 11:00'),
    (35, 'nii@armahdigital.com', 'Room B', '2025-02-21 13:00'),
    (36, 'nii@armahdigital.com', 'Desk 2', '2025-02-21 16:00'),
    (37, 'naa.dedei@example.com', 'Desk 2', '2025-02-24 09:00'),
    (38, 'nii@armahdigital.com', 'Desk 2', '2025-02-24 15:00'),
    (39, 'linda@owusuco.com', 'Room A', '2025-02-26 13:00'),
    (40, 'bright@voltalabs.com', 'Room B', '2025-02-26 16:00'),
    (41, 'bright@voltalabs.com', 'Desk 3', '2025-02-27 11:00'),
    (42, 'naa.dedei@example.com', 'Desk 1', '2025-02-27 15:00'),
    (43, 'tunde@bellologistics.com', 'Room B', '2025-02-05 10:00'),
    (44, 'nii@armahdigital.com', 'Room A', '2025-02-20 11:00'),
    (46, 'linda@owusuco.com', 'Desk 2', '2025-02-26 09:00')

) AS b (booking_id, email, resource_name, hour_starting)
JOIN member   m ON m.email = b.email
JOIN resource r ON r.name  = b.resource_name;

-- Keep the identity sequence ahead of the explicit ids used above.
SELECT setval(pg_get_serial_sequence('booking', 'booking_id'),
              (SELECT max(booking_id) FROM booking));

-- Proof that the rule holds: try to insert booking 45 and expect a refusal.
DO $$
BEGIN
    INSERT INTO booking (member_id, resource_id, starts_at, ends_at)
    SELECT m.member_id, r.resource_id,
           TIMESTAMPTZ '2025-02-20 11:00 Africa/Accra',
           TIMESTAMPTZ '2025-02-20 12:00 Africa/Accra'
    FROM member m, resource r
    WHERE m.email = 'zainab@sahelfoods.com' AND r.name = 'Room A';
    RAISE EXCEPTION 'Double-booking was accepted: booking_no_double_booking is not working';
EXCEPTION
    WHEN exclusion_violation THEN
        RAISE NOTICE 'OK: booking 45 (Room A, 2025-02-20 11:00) was refused as a double-booking';
END;
$$;

-- ---------------------------------------------------------------------------
-- Invoices (data/invoices.csv)
-- issued_on is the last day of the billing month: the only date consistent with
-- both plan changes (Bright's January invoice is STUDIO, Zainab's is RESIDENT; A5).
-- The membership is the one in force on issued_on.
-- ---------------------------------------------------------------------------
CREATE TEMP TABLE invoice_import (
    invoice_no  TEXT,
    email       TEXT,
    month       TEXT,
    amount_ghs  NUMERIC(10, 2),
    status      TEXT
) ON COMMIT DROP;

INSERT INTO invoice_import VALUES
    ('INV-001', 'nii@armahdigital.com',     '2025-01',  900, 'PAID'),
    ('INV-002', 'nii@armahdigital.com',     '2025-02',  900, 'ISSUED'),
    ('INV-003', 'zainab@sahelfoods.com',    '2025-01',  900, 'PAID'),
    ('INV-004', 'zainab@sahelfoods.com',    '2025-02',  300, 'ISSUED'),
    ('INV-005', 'kojo.anane@example.com',   '2025-01',  300, 'PAID'),
    ('INV-006', 'kojo.anane@example.com',   '2025-02',  300, 'ISSUED'),
    ('INV-007', 'linda@owusuco.com',        '2025-01',  900, 'PAID'),
    ('INV-008', 'linda@owusuco.com',        '2025-02',  900, 'ISSUED'),
    ('INV-009', 'bright@voltalabs.com',     '2025-01', 2000, 'PAID'),
    ('INV-010', 'bright@voltalabs.com',     '2025-02', 2000, 'ISSUED'),
    ('INV-011', 'naa.dedei@example.com',    '2025-01',  300, 'PAID'),
    ('INV-012', 'naa.dedei@example.com',    '2025-02',  300, 'ISSUED'),
    ('INV-013', 'tunde@bellologistics.com', '2025-01',  900, 'PAID'),
    ('INV-014', 'tunde@bellologistics.com', '2025-02',  900, 'ISSUED'),
    ('INV-015', 'efua@greenghana.org',      '2025-01', 2000, 'PAID'),
    ('INV-016', 'efua@greenghana.org',      '2025-02', 2000, 'ISSUED');

-- Each invoice is raised as ISSUED, given its line, and then marked with its status on
-- file, in the order invoicing happens: lines cannot be added to a PAID or VOID invoice.
INSERT INTO invoice (invoice_no, member_id, membership_id, billing_month, issued_on, status)
SELECT i.invoice_no, m.member_id, ms.membership_id,
       billing.month_start,
       (billing.month_start + INTERVAL '1 month - 1 day')::date,
       'ISSUED'
FROM invoice_import i
JOIN member m ON m.email = i.email
CROSS JOIN LATERAL (SELECT to_date(i.month, 'YYYY-MM') AS month_start) AS billing
JOIN membership ms
  ON ms.member_id = m.member_id
 AND daterange(ms.valid_from, ms.valid_to, '[)')
     @> (billing.month_start + INTERVAL '1 month - 1 day')::date;

-- The amount on file is the fact (A6). No February bookings exceed included room
-- hours, so every invoice is one monthly-fee line.
INSERT INTO invoice_line (invoice_no, line_type, quantity, unit_price_ghs)
SELECT invoice_no, 'MONTHLY_FEE', 1, amount_ghs
FROM invoice_import;

UPDATE invoice i SET status = imp.status
FROM invoice_import imp
WHERE imp.invoice_no = i.invoice_no AND imp.status <> 'ISSUED';

-- Check the assumptions (A3, A5). Every invoice must have lines, must have been raised
-- under a membership in force during its billing month, and must total the fee of
-- that plan. Outer joins make a missing line or price count as a mismatch. If any
-- invoice fails, an assumption is wrong: stop.
DO $$
DECLARE
    mismatches    TEXT;
    invoice_count INT;
BEGIN
    SELECT string_agg(i.invoice_no, ', ')
      INTO mismatches
      FROM invoice i
      JOIN membership ms ON ms.membership_id = i.membership_id
      LEFT JOIN plan_price pp
        ON pp.plan_code = ms.plan_code
       AND daterange(pp.valid_from, pp.valid_to, '[)') @> i.issued_on
      LEFT JOIN (SELECT invoice_no, sum(quantity * unit_price_ghs) AS total
                   FROM invoice_line GROUP BY invoice_no) AS t
        ON t.invoice_no = i.invoice_no
     WHERE t.total IS DISTINCT FROM pp.monthly_fee_ghs
        OR NOT daterange(ms.valid_from, ms.valid_to, '[)')
               && daterange(i.billing_month, (i.billing_month + INTERVAL '1 month')::date, '[)');

    IF mismatches IS NOT NULL THEN
        RAISE EXCEPTION 'Invoices that do not match the plan in force: %', mismatches;
    END IF;
    SELECT count(*) INTO invoice_count FROM invoice;
    RAISE NOTICE 'OK: all % invoices match the fee of the plan they were raised under',
        invoice_count;
END;
$$;

COMMIT;

-- Not loaded: the free-form member notes in bookings.csv. DESIGN.md §5 recommends a
-- member_note table in this database and records where each sample note would go.
