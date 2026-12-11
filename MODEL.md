# MODEL.md: The Hub Coworking data model

This file holds what the sample data shows, the ERDs and the ambiguity log. The model
is implemented in [sql/schema.sql](sql/schema.sql); the reasons behind it are in
[DESIGN.md](DESIGN.md).

---

## 1. What the sample data shows

I read all four CSV files before modelling. Each problem below shapes the model.

| # | Finding | Evidence | What the model must do |
|---|---------|----------|------------------------|
| D1 | **Room A is double-booked.** | `bookings.csv` booking IDs 44 and 45: Nii Armah and Zainab Musah both have Room A on 2025-02-20 at 11:00. | The database must refuse the second booking. Only one of these two rows can go into the seed data. |
| D2 | **The same member appears in two forms.** | Row 46: `LINDA@owusuco.com` with no company, while every other Linda row has `linda@owusuco.com` and `Owusu & Co`. | Store each member once. Make email unique without regard to case. |
| D3 | **Member details are repeated on every booking.** | Name, email and plan appear on all 46 rows, with the company and notes columns (sometimes empty). | Split out `member` and `company`. A booking refers to a member by key. |
| D4 | **The plan column only shows the current plan.** | Zainab shows FLEX, but her January invoice is 900, the RESIDENT fee. | Keep membership history with dates. Never overwrite the plan. |
| D5 | **A plan can change in the middle of a month.** | Bright went from RESIDENT to STUDIO on 2025-01-15, and his January invoice is 2000 (STUDIO). | An invoice must record which plan it was raised under, not work it out later. |
| D6 | **A member has invoices but no bookings.** | Efua (`efua@greenghana.org`, Green Ghana) has January and February invoices for 2000, but no bookings and no row anywhere else. | Members exist apart from bookings. Q1 and Q3 need outer joins to include people and rooms with no activity. |
| D7 | **Each row is one hour.** | One row per booked hour, and every start time is on the hour. | Decide whether a booking is one hour or a time range (see A1). |
| D8 | **The plan-change log has an author.** | `plan_changes.changed_by` = Manager. | The brief's audit need ("who changed it and when") already shows in the data. |

---

## 2. Conceptual ERD (entities and relationships, no attributes)

```mermaid
erDiagram
    COMPANY   |o--o{ MEMBER       : employs
    MEMBER    ||--o{ MEMBERSHIP   : holds
    PLAN      ||--o{ MEMBERSHIP   : "is taken as"
    PLAN      ||--o{ PLAN_PRICE   : "is priced by (over time)"
    MEMBER    ||--o{ BOOKING      : makes
    RESOURCE  ||--o{ BOOKING      : "is booked in"
    MEMBER    ||--o{ INVOICE      : "is billed"
    MEMBERSHIP ||--o{ INVOICE     : "is billed under"
    INVOICE   ||--o{ INVOICE_LINE : contains
```

A member has zero or one company: freelancers have none. `AUDIT_LOG` has no
relationships: triggers on booking, plan_price, membership, invoice and invoice_line
write to it, and `changed_by` is the staff member's name as text (A8), not a key.
Staff users are not an entity in this model.

## 3. Logical ERD (attributes and keys)

```mermaid
erDiagram
    COMPANY {
        int company_id PK
        text name UK
    }
    MEMBER {
        int member_id PK
        text full_name
        text email UK "stored lower-case and trimmed"
        int company_id FK "nullable: freelancers"
    }
    PLAN {
        text plan_code PK "FLEX, RESIDENT, STUDIO, VIRTUAL"
        text plan_kind "PHYSICAL or VIRTUAL"
        bool includes_desk_access
        bool includes_mail_handling
        bool includes_business_address
    }
    PLAN_PRICE {
        text plan_code PK, FK
        date valid_from PK
        date valid_to "null = current"
        numeric monthly_fee_ghs
        int included_room_hours
        numeric extra_room_hour_ghs
    }
    MEMBERSHIP {
        int membership_id PK
        int member_id FK
        text plan_code FK
        date valid_from
        date valid_to "null = current; ranges for one member never overlap"
        text business_address "virtual-office members only"
    }
    RESOURCE {
        int resource_id PK
        text name UK "Room A, Desk 1"
        text resource_type "ROOM or DESK"
    }
    BOOKING {
        int booking_id PK
        int member_id FK
        int resource_id FK
        timestamptz starts_at "on the hour"
        timestamptz ends_at "on the hour, later than starts_at"
        timestamptz created_at
    }
    INVOICE {
        text invoice_no PK
        int member_id FK
        int membership_id FK "the plan it was raised under"
        date billing_month "first day of the month"
        date issued_on
        text status "ISSUED, PAID, VOID"
    }
    INVOICE_LINE {
        int invoice_line_id PK
        text invoice_no FK
        text line_type "MONTHLY_FEE, EXTRA_ROOM_HOURS"
        numeric quantity
        numeric unit_price_ghs "copied when the invoice is raised"
    }
    AUDIT_LOG {
        bigint audit_id PK
        text table_name
        text row_key
        text action "INSERT, UPDATE, DELETE"
        jsonb old_values
        jsonb new_values
        text changed_by "staff member named by the application"
        text db_user "database login: cannot be faked"
        timestamptz changed_at
    }
```

Integrity rules the schema enforces:

- **No double-booking:** an exclusion constraint on `booking`: the same `resource_id`
  with overlapping `[starts_at, ends_at)` ranges is rejected. This needs the
  `btree_gist` extension.
- A member can't hold two plans at once: an exclusion constraint on `membership` per
  `member_id` over `daterange(valid_from, valid_to)`. A plan can't have two prices in
  force at once: the same kind of constraint on `plan_price`.
- Bookings start and end on the hour in Accra time, with `ends_at > starts_at`.
- Email is unique ignoring case: a CHECK keeps every email lower-case and trimmed, and
  a UNIQUE constraint does the rest, so `LINDA@owusuco.com` cannot be a second member.
- An invoice's member and membership must agree: a composite foreign key to
  `membership (membership_id, member_id)`.
- One invoice per member per month: `UNIQUE (member_id, billing_month)`.
- An invoice cannot be issued before its billing month starts.

---

## 4. Ambiguity log

Each entry gives the question, the decision taken, and why.

| # | What the brief leaves unclear | Proposed decision | Why |
|---|------------------------------|-------------------|-----|
| A1 | Is a booking one hour, or a range of hours? | A **range** (`starts_at`, `ends_at`) in whole hours. The CSV's 46 rows load as 45 one-hour bookings: row 45 is refused as a double-booking (A14). | A three-hour meeting is one booking that someone might dispute, not three. The exclusion constraint still blocks overlaps at hour level. |
| A2 | Do desk bookings count toward a plan's "included hours"? | **No: only rooms count.** The column is `included_room_hours`, and the overage price is `extra_room_hour_ghs`. | This follows the data's own wording. Q3 therefore compares February **room** hours with `included_room_hours`. |
| A3 | When were members on their current plan, if no change is logged? | From before the earliest data (2025-01-01) until now. | It is the only assumption that explains the invoices. Every unlogged member's January and February invoices match their current plan's fee. |
| A4 | What plan is Efua on? She has no booking rows. | **STUDIO**, inferred from her 2000 GHS invoices. Company: Green Ghana, inferred from the email domain. Surname: unknown. | It's an inference, so it's logged here and in a comment in `seed.sql`. Her name is stored as "Efua" until the manager confirms it. |
| A5 | A plan changes mid-month: which plan does that month's invoice use? | The plan **in force on the day the invoice is raised**, stored on the invoice (`membership_id`). No proration. | Bright changed on 01-15 and paid the full STUDIO fee for January. Storing the membership makes Q4 answerable without guessing. The CSV has no issue date, so the seed uses **the last day of the billing month**. It is the only date that fits both changes: Bright's January invoice is STUDIO (his change was on 01-15), and Zainab's is RESIDENT (her change was on 02-01). `seed.sql` stops if any invoice amount doesn't match its plan's fee. |
| A6 | Should invoice amounts be stored or calculated? | **Stored** as invoice lines, with the unit price copied in when the invoice is raised. | An invoice is a legal record of a past fact. If it were calculated from today's prices, a later price change would quietly rewrite old invoices, which is exactly the dispute problem in the brief. This isn't a 3NF violation, because the price is a fact about the invoice at the time it was raised. |
| A7 | "When a price is changed, who changed it": what prices? | Plan fees go in `plan_price` with validity dates. Every change to `booking`, `plan_price`, `membership`, `invoice` and `invoice_line` is recorded in `audit_log` by trigger, including who made it and when. | History (`plan_price`, `membership`) answers "what was true then". The audit log answers "who changed it". The brief asks for both. |
| A8 | Who is "who" in the audit log? | Two columns. `changed_by` is the staff member, read from a session setting (`app.staff_user`), with the database login as the fallback. `db_user` is the database login itself. | The application knows the staff member, and the trigger has to get that from somewhere; the login alone would record "hub_app" for everyone. But any client can set `app.staff_user`, so `db_user` records the login, which a client cannot fake. |
| A9 | Are bookings allowed outside 09:00-17:00 on weekdays? | **Yes, the table allows them.** Only the utilisation query (Q1) is limited to weekday business hours. | The brief defines *availability* for measuring use, not opening hours. Every row in the data happens to be inside those hours. |
| A10 | Room availability in Q1 | Weekdays 09:00-17:00 = 8 hours × 20 weekdays in February 2025 = **160 hours per room**. | February 2025 starts on a Saturday and has exactly 4 weeks. It's worked out in SQL with `generate_series`, not hardcoded. |
| A11 | Does an invoice go to the member or their company? | **To the member.** The company is an attribute of the member. Linda's "invoice to the company" is a billing rule for a later billing contact (DESIGN.md §5). | Every invoice in the data is keyed by member email. Company billing would be a later improvement. |
| A12 | The virtual-office plan (coming soon) | Add it as **a new row in `plan`** with `plan_kind = VIRTUAL`, no desk access, and mail handling plus a business address. A business address belongs to the member's membership, not the plan. | The change the brief says is coming can then be made with data, not a schema rebuild. Whether virtual members may book meeting rooms is the manager's call; DESIGN.md §4 shows how either answer is enforced without changing a table. |
| A13 | Free-form member notes: relational or document store? | **Recommended: keep them in PostgreSQL**, in a `member_note` table with a JSONB column for the varying parts. The full reasoning is in [DESIGN.md §5](DESIGN.md#5-where-the-free-form-notes-belong). Notes that are really business data, such as "invoice to the company", become structured columns. The sample notes are not loaded: the brief asks where they belong, and DESIGN.md §5 records each one and where it would go. | The notes are read next to member data, there are few of them, and they need the same access control and backup. A second store would add cost and a consistency problem for no benefit. |
| A14 | The double-booked pair (D1): which booking is kept? | Keep **booking 44 (Nii)** and leave out 45. A comment in the seed data shows that inserting 45 fails. | Booking 44 has the lower ID, so it was probably made first. In reality the manager decides. |
| A15 | The duplicate Linda row (D2) | Merge it into the one Linda member. Booking 46 stays (Desk 2, which is free at that time). | It's the same person, typed differently. |
