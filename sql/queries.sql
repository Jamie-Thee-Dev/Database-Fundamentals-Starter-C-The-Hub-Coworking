-- The Hub Coworking: answers to BUSINESS_QUESTIONS.md (PostgreSQL 17 or newer; tested on 18.7)
-- Run after schema.sql and seed.sql:
--   psql -v ON_ERROR_STOP=1 -d hub -f sql/queries.sql
-- "Today" is 2025-02-28, so "last month" is February 2025.
-- All times are Africa/Accra (UTC+0 all year).

\set ON_ERROR_STOP on

-- ---------------------------------------------------------------------------
-- Q1. How well is each room used?
-- Note: every room's February booked hours as a share of weekday 09:00-17:00 hours.
-- ---------------------------------------------------------------------------
-- How: one row per available hour per room, LEFT JOINed to the booking covering it.
-- A room nobody booked still has all of its slots, so it appears with 0 hours.
-- The exclusion constraint guarantees that at most one booking covers a slot.
WITH available_slot AS (
    SELECT slot_start
    FROM generate_series(
             TIMESTAMPTZ '2025-02-01 00:00 Africa/Accra',
             TIMESTAMPTZ '2025-02-28 23:00 Africa/Accra',
             INTERVAL '1 hour') AS slot_start
    WHERE extract(isodow FROM slot_start AT TIME ZONE 'Africa/Accra') BETWEEN 1 AND 5
      AND extract(hour   FROM slot_start AT TIME ZONE 'Africa/Accra') BETWEEN 9 AND 16
)
SELECT r.name                                    AS room,
       count(b.booking_id)                       AS hours_booked,
       count(*)                                  AS hours_available,
       round(100.0 * count(b.booking_id) / count(*), 2) AS utilisation_pct
FROM resource r
CROSS JOIN available_slot s
LEFT JOIN booking b
       ON b.resource_id = r.resource_id
      AND tstzrange(b.starts_at, b.ends_at, '[)') @> s.slot_start
WHERE r.resource_type = 'ROOM'
GROUP BY r.resource_id, r.name
ORDER BY utilisation_pct DESC, room;

-- ---------------------------------------------------------------------------
-- Q2. How much revenue does each member bring?
-- Note: each member's invoiced total for January and February 2025, 0 if none.
-- Voided invoices are excluded.
-- ---------------------------------------------------------------------------
WITH invoice_total AS (
    SELECT i.invoice_no, i.member_id, i.billing_month,
           coalesce(sum(l.quantity * l.unit_price_ghs), 0)::NUMERIC(10, 2) AS amount_ghs
    FROM invoice i
    LEFT JOIN invoice_line l ON l.invoice_no = i.invoice_no  -- keeps an invoice with no lines
    WHERE i.status <> 'VOID'
      AND i.billing_month IN (DATE '2025-01-01', DATE '2025-02-01')
    GROUP BY i.invoice_no, i.member_id, i.billing_month
)
SELECT m.full_name                                   AS member,
       c.name                                        AS company,
       coalesce(sum(t.amount_ghs) FILTER (WHERE t.billing_month = DATE '2025-01-01'), 0)
           AS january_ghs,
       coalesce(sum(t.amount_ghs) FILTER (WHERE t.billing_month = DATE '2025-02-01'), 0)
           AS february_ghs,
       coalesce(sum(t.amount_ghs), 0)                AS total_ghs
FROM member m
LEFT JOIN company c       ON c.company_id = m.company_id
LEFT JOIN invoice_total t ON t.member_id  = m.member_id
GROUP BY m.member_id, m.full_name, c.name
ORDER BY total_ghs DESC, member;

-- ---------------------------------------------------------------------------
-- Q3. Which members are barely using what they pay for?
-- Note: members who booked fewer February room hours than their plan includes.
-- Members with no bookings at all are included (LEFT JOIN).
-- ---------------------------------------------------------------------------
-- Desk hours are not counted: plans include room hours only (MODEL.md, A2).
-- The plan is the one in force at the end of February, which is the one the
-- February invoice is raised under (A5).
WITH february_plan AS (
    SELECT ms.member_id, ms.plan_code, pp.included_room_hours
    FROM membership ms
    JOIN plan_price pp
      ON pp.plan_code = ms.plan_code
     AND daterange(pp.valid_from, pp.valid_to, '[)') @> DATE '2025-02-28'
    WHERE daterange(ms.valid_from, ms.valid_to, '[)') @> DATE '2025-02-28'
),
february_room_hours AS (
    SELECT b.member_id,
           sum(extract(epoch FROM b.ends_at - b.starts_at) / 3600)::INT AS hours
    FROM booking b
    JOIN resource r ON r.resource_id = b.resource_id
    WHERE r.resource_type = 'ROOM'
      AND b.starts_at >= TIMESTAMPTZ '2025-02-01 00:00 Africa/Accra'
      AND b.starts_at <  TIMESTAMPTZ '2025-03-01 00:00 Africa/Accra'
    GROUP BY b.member_id
)
SELECT m.full_name                               AS member,
       fp.plan_code                              AS plan,
       fp.included_room_hours,
       coalesce(h.hours, 0)                      AS room_hours_booked,
       fp.included_room_hours - coalesce(h.hours, 0) AS unused_hours
FROM member m
JOIN february_plan fp            ON fp.member_id = m.member_id
LEFT JOIN february_room_hours h  ON h.member_id  = m.member_id
WHERE coalesce(h.hours, 0) < fp.included_room_hours
ORDER BY unused_hours DESC, member;

-- ---------------------------------------------------------------------------
-- Q4. Reconstruct an invoice, for a dispute.
-- Note: Zainab's January and February invoices, the plan behind each, and why they differ.
-- ---------------------------------------------------------------------------
WITH zainab_invoice AS (
    SELECT i.invoice_no, i.billing_month, i.issued_on, i.status,
           ms.plan_code, ms.valid_from AS plan_since, ms.valid_to AS plan_until,
           pp.monthly_fee_ghs, pp.included_room_hours,
           (SELECT sum(l.quantity * l.unit_price_ghs)
              FROM invoice_line l WHERE l.invoice_no = i.invoice_no)::NUMERIC(10, 2) AS amount_ghs
    FROM invoice i
    JOIN member m      ON m.member_id = i.member_id
    JOIN membership ms ON ms.membership_id = i.membership_id
    JOIN plan_price pp ON pp.plan_code = ms.plan_code
                      AND daterange(pp.valid_from, pp.valid_to, '[)') @> i.issued_on
    WHERE m.email = 'zainab@sahelfoods.com'
      AND i.billing_month IN (DATE '2025-01-01', DATE '2025-02-01')
)
SELECT invoice_no,
       to_char(billing_month, 'YYYY-MM')   AS month,
       issued_on,
       status,
       plan_code                           AS plan_when_raised,
       plan_since,
       plan_until,
       monthly_fee_ghs,
       amount_ghs,
       CASE
           WHEN lag(plan_code) OVER w IS NULL THEN 'First invoice in the period'
           WHEN lag(plan_code) OVER w <> plan_code THEN
               format('Plan changed from %s to %s on %s: fee %s -> %s GHS',
                      lag(plan_code) OVER w, plan_code, plan_since,
                      lag(monthly_fee_ghs) OVER w, monthly_fee_ghs)
           WHEN lag(amount_ghs) OVER w <> amount_ghs
               THEN 'Same plan; amount differs by invoice lines'
           ELSE 'Same plan and amount as the previous month'
       END                                 AS why_amount_differs
FROM zainab_invoice
WINDOW w AS (ORDER BY billing_month)
ORDER BY billing_month;

-- The January invoice line by line, as it was raised.
SELECT l.invoice_no, l.line_type, l.quantity, l.unit_price_ghs,
       (l.quantity * l.unit_price_ghs)::NUMERIC(10, 2) AS line_total_ghs
FROM invoice_line l
JOIN invoice i ON i.invoice_no = l.invoice_no
JOIN member m  ON m.member_id  = i.member_id
WHERE m.email = 'zainab@sahelfoods.com'
  AND i.billing_month = DATE '2025-01-01'
ORDER BY l.invoice_line_id;

-- ---------------------------------------------------------------------------
-- Q5. Which plan was a member on, on a given date?
-- Note: the plan, and its price, that one member held on one date.
-- Change the two values in "asked" to ask about anyone else.
-- ---------------------------------------------------------------------------
WITH asked AS (
    SELECT 'bright@voltalabs.com'::TEXT AS email, DATE '2025-01-10' AS on_date
)
SELECT m.full_name           AS member,
       a.on_date,
       ms.plan_code          AS plan,
       ms.valid_from         AS plan_since,
       ms.valid_to           AS plan_until,
       pp.monthly_fee_ghs,
       pp.included_room_hours
FROM asked a
JOIN member m      ON m.email = a.email
LEFT JOIN membership ms
       ON ms.member_id = m.member_id
      AND daterange(ms.valid_from, ms.valid_to, '[)') @> a.on_date
LEFT JOIN plan_price pp
       ON pp.plan_code = ms.plan_code
      AND daterange(pp.valid_from, pp.valid_to, '[)') @> a.on_date;
