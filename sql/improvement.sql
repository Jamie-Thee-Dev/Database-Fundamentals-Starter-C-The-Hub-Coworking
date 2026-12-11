-- The Hub Coworking: improvement beyond the brief (PostgreSQL 17 or newer; tested on 18.7)
-- Run after schema.sql and seed.sql:
--   psql -v ON_ERROR_STOP=1 -d hub -f sql/improvement.sql
--
-- member_monthly_usage: one row per member per month, comparing the room hours they
-- used with the hours their plan includes.
--
-- Why it matters to the business:
--   * Lost revenue. Every plan has a price for extra room hours (extra_room_hour_ghs),
--     but nothing calculated how many extra hours a member used, so overage was never
--     billed. extra_charge_ghs is the amount to add to that month's invoice.
--   * Plan advice. unused_room_hours shows who is paying for hours they don't use
--     (offer a smaller plan before they leave) and who keeps paying for extras (offer a
--     bigger plan). Business question 3 can be answered as a filter on this view;
--     queries.sql keeps its own version so that it runs without this script.
--   * One definition. Future overage invoicing and plan reports can read "hours used"
--     from one place instead of each working it out its own way.
--
-- Rules it follows (MODEL.md): only ROOM hours count against the allowance (A2); the
-- plan and price for a month are the ones in force on its last day, the day the
-- invoice is raised (A5). Months run from the first membership to the current month.

\set ON_ERROR_STOP on

CREATE OR REPLACE VIEW member_monthly_usage AS
WITH month_in_force AS (
    SELECT month_start::date AS billing_month,
           (month_start + INTERVAL '1 month - 1 day')::date AS month_end
    FROM generate_series(
             (SELECT date_trunc('month', min(valid_from)) FROM membership),
             date_trunc('month', current_date),
             INTERVAL '1 month') AS month_start
),
room_hours AS (
    SELECT b.member_id,
           date_trunc('month', b.starts_at AT TIME ZONE 'Africa/Accra')::date AS billing_month,
           sum(extract(epoch FROM b.ends_at - b.starts_at) / 3600)::INT AS hours_used
    FROM booking b
    JOIN resource r ON r.resource_id = b.resource_id
    WHERE r.resource_type = 'ROOM'
    GROUP BY b.member_id, date_trunc('month', b.starts_at AT TIME ZONE 'Africa/Accra')
)
SELECT ms.member_id,
       m.full_name                                        AS member,
       mo.billing_month,
       ms.plan_code,
       pp.included_room_hours,
       coalesce(rh.hours_used, 0)                         AS room_hours_used,
       greatest(coalesce(rh.hours_used, 0) - pp.included_room_hours, 0) AS extra_room_hours,
       pp.extra_room_hour_ghs,
       (greatest(coalesce(rh.hours_used, 0) - pp.included_room_hours, 0)
           * pp.extra_room_hour_ghs)::NUMERIC(10, 2)      AS extra_charge_ghs,
       greatest(pp.included_room_hours - coalesce(rh.hours_used, 0), 0) AS unused_room_hours
FROM month_in_force mo
JOIN membership ms
  ON daterange(ms.valid_from, ms.valid_to, '[)') @> mo.month_end
JOIN member m      ON m.member_id = ms.member_id
JOIN plan_price pp
  ON pp.plan_code = ms.plan_code
 AND daterange(pp.valid_from, pp.valid_to, '[)') @> mo.month_end
LEFT JOIN room_hours rh
  ON rh.member_id = ms.member_id
 AND rh.billing_month = mo.billing_month;

COMMENT ON VIEW member_monthly_usage IS
    'Room hours used vs included per member per month, with the overage to bill (A2, A5).';

-- Example: February 2025, the members owing overage first, then the most unused hours.
-- Note: no member went over their allowance in February, so every extra_charge_ghs is 0.
SELECT member, plan_code, included_room_hours, room_hours_used,
       extra_room_hours, extra_charge_ghs, unused_room_hours
FROM member_monthly_usage
WHERE billing_month = DATE '2025-02-01'
ORDER BY extra_charge_ghs DESC, unused_room_hours DESC, member;

-- Check: give Naa (FLEX, 4 included hours, 4 used) two more room hours and confirm the
-- view bills exactly 2 x 60 GHS. Rolled back, so no data changes.
BEGIN;
SET LOCAL app.staff_user = 'improvement-check';
INSERT INTO booking (member_id, resource_id, starts_at, ends_at)
SELECT m.member_id, r.resource_id,
       TIMESTAMPTZ '2025-02-25 09:00 Africa/Accra', TIMESTAMPTZ '2025-02-25 11:00 Africa/Accra'
FROM member m, resource r
WHERE m.email = 'naa.dedei@example.com' AND r.name = 'Room A';

DO $$
DECLARE
    charge NUMERIC;
BEGIN
    SELECT u.extra_charge_ghs INTO charge
    FROM member_monthly_usage u
    JOIN member m ON m.member_id = u.member_id
    WHERE m.email = 'naa.dedei@example.com' AND u.billing_month = DATE '2025-02-01';

    IF charge IS DISTINCT FROM 120.00 THEN
        RAISE EXCEPTION 'FAILED: expected an overage of 120.00 GHS for Naa, got %', charge;
    END IF;
    RAISE NOTICE 'OK: 2 extra room hours on FLEX are billed as % GHS', charge;
END;
$$;
ROLLBACK;
