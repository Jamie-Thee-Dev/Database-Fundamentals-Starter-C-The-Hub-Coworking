# The Hub Coworking: Business Questions

Your database is built to answer these questions. Treat **today as 2025-02-28**;
"last month" means February 2025. Rooms and desks are booked in whole hours.

## The rule your database must enforce

**A room or desk can never be booked twice for the same hour.** The database itself must
refuse the second booking; this cannot be left to the application to remember. The data you
were given already contains a double-booked room. Part of your job is to find it and make it
impossible.

## Questions your SQL must answer

1. **How well is each room used?** For every room, the hours booked in February as a share of
   the hours it was available (weekdays, 09:00 to 17:00). Include rooms nobody booked.
2. **How much revenue does each member bring?** Invoiced amounts per member for January and
   February.
3. **Which members are barely using what they pay for?** Members who booked fewer hours in
   February than their plan includes.
4. **Reconstruct an invoice, for a dispute.** Zainab Musah's January invoice: the plan she was
   on when it was raised, and why the amount differs from February's.
5. **Which plan was a member on, on a given date?** For example, Bright Asare on 2025-01-10.

## Files

- `data/bookings.csv`: the bookings export, one row per booked hour. Each row repeats the
  member's details and notes. The plan column always shows the member's current plan.
- `data/invoices.csv`: the invoices raised.
- `data/plans.csv`: the plans, their monthly fees and included room hours.
- `data/plan_changes.csv`: the manager's log of plan changes.

---

## My answers

I answered every question in `sql/queries.sql`, one query per question, each with a
one-line note. The numbers below are what those queries return on the seed data. You
can reproduce them by running `schema.sql`, `seed.sql` and then `queries.sql` (see the
README).

### The double-booking

I found it in `bookings.csv`: bookings 44 and 45 both have **Room A on 2025-02-20 at
11:00**, one for Nii Armah and one for Zainab Musah. I kept booking 44, because it has
the lower ID and was probably made first, and left out 45.

I didn't want this rule to depend on anyone remembering to check, so I made it a
constraint. `booking` stores each booking as a time range, and the exclusion constraint
`booking_no_double_booking` refuses any booking whose range overlaps another booking
of the same room or desk. That also catches a longer booking that overlaps just one
booked hour. To prove it, `seed.sql` tries to insert booking 45 and shows that the
database refuses it, and `constraint_checks.sql` tries both cases again.

### 1. How well is each room used?

| Room | Hours booked | Hours available | Utilisation |
|------|-------------:|----------------:|------------:|
| Room B | 14 | 160 | 8.75% |
| Room A | 6 | 160 | 3.75% |

February 2025 has 20 weekdays, so each room was available for 20 × 8 = 160 hours. I
generate those hour slots in SQL with `generate_series` rather than typing in 160, and
then left-join the bookings onto them. That way a room nobody booked still shows up,
with 0 hours. I count only booked hours that fall inside 09:00-17:00 on weekdays. Both
rooms are clearly under-used.

### 2. How much revenue does each member bring?

| Member | Company | January | February | Total (GHS) |
|--------|---------|--------:|---------:|------:|
| Bright Asare | Volta Labs | 2000.00 | 2000.00 | 4000.00 |
| Efua | Green Ghana | 2000.00 | 2000.00 | 4000.00 |
| Linda Owusu | Owusu & Co | 900.00 | 900.00 | 1800.00 |
| Nii Armah | Armah Digital | 900.00 | 900.00 | 1800.00 |
| Tunde Bello | Bello Logistics | 900.00 | 900.00 | 1800.00 |
| Zainab Musah | Sahel Foods | 900.00 | 300.00 | 1200.00 |
| Kojo Anane | (freelancer) | 300.00 | 300.00 | 600.00 |
| Naa Dedei | (freelancer) | 300.00 | 300.00 | 600.00 |

I add up each invoice from its lines instead of storing a total, so the amount can
never drift from what was actually charged. Voided invoices are left out. I start from
`member` and left-join the invoices, so a member with no invoices would still appear
with 0. Efua is worth noticing: she brings as much revenue as anyone, but she appears
only in `invoices.csv` and not in the bookings export at all.

### 3. Which members are barely using what they pay for?

| Member | Plan | Included room hours | Room hours booked | Unused |
|--------|------|-----:|-----:|-----:|
| Efua | STUDIO | 30 | 0 | 30 |
| Bright Asare | STUDIO | 30 | 4 | 26 |
| Tunde Bello | RESIDENT | 10 | 1 | 9 |
| Nii Armah | RESIDENT | 10 | 3 | 7 |
| Linda Owusu | RESIDENT | 10 | 5 | 5 |
| Zainab Musah | FLEX | 4 | 1 | 3 |
| Kojo Anane | FLEX | 4 | 2 | 2 |

Seven of the eight members booked fewer room hours than their plan includes. Naa Dedei
is the only one missing: she used all 4 of her 4 hours. I count only **room** hours,
because that is what the plans include: `plans.csv` names the allowance `included_room_hours`
(MODEL.md, A2). I take each member's plan as the one in force at the end of February.
The join to bookings is a left join, which matters here: Efua made no bookings at all,
and an inner join would have silently dropped the member who is wasting the most.

### 4. Reconstruct Zainab Musah's January invoice

| Invoice | Month | Issued | Status | Plan when raised | Monthly fee | Amount |
|---------|-------|--------|--------|------------------|-----:|-----:|
| INV-003 | 2025-01 | 2025-01-31 | PAID | RESIDENT | 900.00 | 900.00 |
| INV-004 | 2025-02 | 2025-02-28 | ISSUED | FLEX | 300.00 | 300.00 |

Her January invoice, INV-003, has one line: MONTHLY_FEE, 1 × 900.00 = 900.00 GHS.

The bookings export shows Zainab on FLEX, so on its own it makes her 900 GHS January
invoice look wrong. It isn't. The plan-change log shows she moved from **RESIDENT to
FLEX on 2025-02-01**. When INV-003 was raised she was on RESIDENT (900 GHS a month), and
by February she was on FLEX (300 GHS). That is the whole difference between the two
invoices.

I can show this because every invoice stores the membership it was raised under, and
each line stores the price charged on that day. Nothing has to be worked out again from
today's plan or today's prices.

### 5. Which plan was a member on, on a given date?

| Member | Date | Plan | From | Until | Monthly fee | Included room hours |
|--------|------|------|------|-------|-----:|-----:|
| Bright Asare | 2025-01-10 | RESIDENT | 2025-01-01 | 2025-01-15 | 900.00 | 10 |

On 2025-01-10 Bright was on RESIDENT. He moved to STUDIO on 2025-01-15. Each plan
holding is stored as a period with `valid_from` and `valid_to` and is never overwritten,
so this is a single date-range lookup. The price comes from the price that was in force
on that date, not the current one. To ask about someone else, change the email and the
date in the `asked` part of the query.
