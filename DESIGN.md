# DESIGN.md: Design rationale for The Hub Coworking

The business needs answers (usage, revenue, plans actually used) and history (which
plan a member was on, who changed a booking or price). It also has one rule that must
never break: no room or desk booked twice for the same hour. Every decision below
serves one of those three. Decisions A1-A15 are in [MODEL.md](MODEL.md).

## 1. Key modelling decisions

**Split the flat export into entities.** Each booking row repeated the member's name,
email, company, plan and notes, and the plan column showed only the current plan
(MODEL.md, D3-D4). That repetition is why the same person appears as both
`linda@owusuco.com` and `LINDA@owusuco.com`, and why Zainab's January invoice can no
longer be explained. Member, company, plan, resource, booking and invoice each became
a table, linked by keys.

**Rooms and desks are one `resource` table with a type.** The double-booking rule is
the same for both, so one constraint covers both, and adding a desk or room is a row,
not a table. They share every attribute the business uses today. If they later need
different attributes, for example room capacity, a `room_detail` table keyed by
`resource_id` adds them without touching bookings.

**A booking is a time range, and the database refuses overlaps.** `booking` holds
`starts_at` and `ends_at`. An exclusion constraint (`booking_no_double_booking`)
rejects any booking whose range overlaps another booking of the same resource. That
makes the business's rule true by design: no application code has to remember to
check, and it also catches a three-hour booking that overlaps one existing hour. A
range was chosen over one row per hour (A1) because a meeting is one booking that a
member might dispute, not three.

**History is kept as validity periods, never overwritten.**
- `membership` has one row per period a member held a plan (`valid_from`, `valid_to`).
  A plan change closes one row and opens the next. An exclusion constraint stops a
  member holding two plans on the same day. Business question 5 ("which plan on a
  given date") is then a single range lookup.
- `plan_price` does the same for prices, so a price change never rewrites the past.
- `invoice` records the `membership_id` it was raised under and stores its amounts as
  lines, with the unit price copied in when it is raised (A5, A6). Q4, Zainab's
  disputed invoice, is answered from what was recorded, not reconstructed from guesses.

**Who changed what, and when, is recorded by the database.** Triggers on `booking`,
`plan_price`, `membership`, `invoice` and `invoice_line` write each insert, update and
delete to `audit_log`, with the old and new values, the time, `changed_by` and
`db_user`. The application names the staff member per transaction (`app.staff_user`;
the Java layer does this for every write), and `db_user` records the database login
that made the change. Because triggers do the recording, a change made from any client
is logged, not only changes made through the Java code.

**The audit trail is protected from the application.** The application logs in as
`hub_app` (`sql/roles.sql`), not as `postgres`. hub_app can read `audit_log` but has no
right to insert, update or delete rows in it. The trigger function is
`SECURITY DEFINER`, so it writes the log with the schema owner's rights.

**History cannot be rewritten.** Two layers protect it:
- *Column-level rights for hub_app.* On `plan_price` it may only update `valid_to`; on
  `membership`, `valid_to` and `business_address`; on `invoice`, only `status` (paid or
  void); on `booking`, who, what and when, but not the id or `created_at`. It cannot
  delete prices, plan holdings or invoices (§3), and it owns no table, so it cannot
  drop, empty or alter one, or switch the triggers off.
- *Triggers that bind every login, postgres included.* `valid_to` can be set only while
  a period is still open, so a closed plan holding or price, which Q5 and past
  invoices depend on, never moves. Invoice lines can be added, changed or removed only
  while the invoice is ISSUED, so a PAID or VOID invoice's total never changes.

`ApplicationRoleTest` checks each refusal, and that closing a price, voiding an
invoice and adding a line to an ISSUED invoice still work.

## 2. Normalization to third normal form

- **1NF.** Every column holds one value. Member details, plan and notes no longer
  repeat on each booking. A booking stores a range, not a list of hours.
- **2NF.** Two tables have a composite key. In `plan_price (plan_code, valid_from)`,
  the fee, included hours and extra-hour price depend on the whole key (that plan, from
  that date), not on `plan_code` alone; that is why prices can change over time. In
  `invoice`, `(member_id, billing_month)` is a candidate key beside `invoice_no`, and
  every invoice column depends on the whole of it: one member's invoice for one month.
- **3NF.** No non-key column depends on another non-key column:
  - A company's name lives in `company`, not on each member.
  - A booking refers to the member and resource by key. It does not copy the
    member's email or plan.
  - An invoice's total is not stored. It is the sum of its lines, so it cannot drift.

**Deliberate exceptions, and why they are safe:**
- **`invoice.member_id`** can be derived through `membership_id`, which strictly
  breaks 3NF. It is kept because the rule "one invoice per member per month" needs it
  (`UNIQUE (member_id, billing_month)`). A composite foreign key to
  `membership (membership_id, member_id)` guarantees the two can never disagree.
- **`invoice_line.unit_price_ghs`** is not a copy of `plan_price`. It is a separate
  fact: the price charged on that invoice on that day. If it were read from today's
  price list, a later price change would silently rewrite old invoices, which is the
  dispute problem the brief describes.
- **`audit_log`** stores row snapshots as JSONB. It is an append-only record of
  events, not data the business edits, so normalizing it would gain nothing.

## 3. Referential actions as business rules

| Foreign key | Action | Business reason |
|-------------|--------|-----------------|
| booking → member, resource | RESTRICT | Bookings are billing evidence; deleting a member or room must not erase them |
| membership → member, plan | RESTRICT | Plan history explains past invoices; it must outlive any cleanup |
| invoice → member, membership | RESTRICT | Invoices are financial records. They are voided (`status = 'VOID'`), never deleted |
| plan_price → plan | RESTRICT | A plan with price history cannot disappear |
| member → company | RESTRICT | A company with members cannot be deleted out from under them |
| invoice_line → invoice | CASCADE | A line is part of its invoice and means nothing alone |

CASCADE is used once, for a true part-of relationship. Everywhere else, deleting the
parent would destroy history the brief says must be kept, so the database refuses.

## 4. Taking on the virtual-office membership without a rebuild

The brief says a virtual-office membership is coming, with a business address and
mail handling but no desk. The schema already holds it:

- `plan` has `plan_kind` (`PHYSICAL` or `VIRTUAL`), `includes_desk_access`,
  `includes_mail_handling` and `includes_business_address`. The CHECK constraint
  `virtual_plan_has_no_desk` makes "a virtual plan with a desk" impossible.
- `membership.business_address` holds the address assigned to a virtual member.

Introducing it is data, not DDL:

```sql
INSERT INTO plan (plan_code, plan_kind, includes_desk_access,
                  includes_mail_handling, includes_business_address)
VALUES ('VIRTUAL', 'VIRTUAL', FALSE, TRUE, TRUE);

-- Fee and hours here are placeholders until the manager sets them.
INSERT INTO plan_price (plan_code, valid_from, monthly_fee_ghs,
                        included_room_hours, extra_room_hour_ghs)
VALUES ('VIRTUAL', DATE '2025-04-01', 150, 0, 60);
```

A member moves to it like any plan change: close their current `membership` row and
open a `VIRTUAL` one. Invoices, the usage view, Q2-Q5 and the Java layer need no
change. Price changes work the same way for every plan: close the current
`plan_price` row and add the new one.

**Still open:** can virtual members book meeting rooms? Today any member can. If the
manager says no, a trigger on `booking` that checks the member's current plan enforces
it, again without changing any table.

## 5. Where the free-form notes belong

**Recommendation: keep them in PostgreSQL**, in a `member_note` table, not in a
separate document store.

```sql
CREATE TABLE member_note (
    member_note_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    member_id      INT NOT NULL REFERENCES member (member_id) ON DELETE CASCADE,
    body           TEXT NOT NULL,
    details        JSONB NOT NULL DEFAULT '{}',  -- optional, any shape
    created_by     TEXT NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
```

**Why:**
- **The notes are about members and are read next to member data.** A note is always
  looked up with a member's bookings or invoices. In the same database that is one
  join. In a document store it is a second system to query, keep in sync and secure.
- **Their varying shape is handled by JSONB.** The brief's worry is that the notes
  "vary in shape". A JSONB column stores any shape, can be indexed (GIN), and can be
  queried with SQL when needed, without a schema change per note type.
- **There are few of them, and they are small.** Nothing about the volume or access
  pattern needs a separate store. A second system would add hosting, backups, access
  control and a consistency problem (a deleted member whose notes live on), for no
  benefit at this scale.
- **Personal data stays in one place**, under one access policy and one backup, which
  matters for preferences about named people.

**Not every "note" is a note.** Reading the sample data:
- "Invoice to the company, attention accounts" is a **billing rule**. It should become
  a structured billing contact on `member` or `company`, so invoicing can act on it.
- "Team of four, books Room B weekly" describes a **recurring booking**, a candidate
  for a future feature.
- "Prefers the window desk", "Needs a quiet room for client calls" and "Brings a dog on
  Fridays (approved)" are genuine free-form preferences and arrangements. Those belong
  in `member_note`.

**The sample notes are not loaded.** The brief asks where the notes belong, not for a
notes feature, so `seed.sql` leaves them out and `member_note` is not created. The
classification above records what each sample note says and where it would go, so
nothing in the export is lost; the first step after this lab would be to create
`member_note` and load them, and to add Linda's billing contact.

**When to revisit:** if notes grow into large documents or attachments, or are written
by another system at high volume, a document store could be worth its cost.

## 6. Improvement beyond the brief: `member_monthly_usage`

`sql/improvement.sql` adds a view with one row per member per month. It shows the
room hours used, the hours the plan includes, the extra hours and the charge for them,
and the hours paid for but unused.

**Value to the business:**
- **It stops lost revenue.** Every plan has a price for extra room hours, but nothing
  calculated how many extra hours a member used, so overage was never billed. The view
  gives the exact amount to add to each invoice. A check in the script confirms that 2
  extra hours on FLEX are billed as 120 GHS.
- **It supports plan advice and retention.** Members paying for hours they don't use
  (Efua used 0 of 30 in February, Bright 4 of 30) are the ones at risk of leaving.
  Offering a smaller plan keeps them. Members who keep paying for extra hours can be
  offered a bigger plan.
- **It gives one definition of "hours used".** Future overage invoicing and plan
  reports can read it from one place instead of each working it out. Business question
  3 can be answered as a filter on the view; `queries.sql` keeps its own version so it
  runs without this script.

It follows the same rules as the rest of the model: room hours only (A2), and the plan
in force on the last day of the month (A5).
