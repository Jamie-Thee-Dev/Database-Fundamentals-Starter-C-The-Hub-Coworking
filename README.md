# The Hub Coworking: Data Foundation

The database for The Hub Coworking (Database Fundamentals applied lab). It answers the
manager's business questions, makes a double-booked room or desk impossible, keeps
the history needed to reconstruct any booking or invoice, and records who changed a
booking or a price, and when.

| Document | What it holds |
|----------|---------------|
| [MODEL.md](MODEL.md) | Conceptual and logical ERDs, findings from the sample data, and the ambiguity log (decisions A1-A15) |
| [DESIGN.md](DESIGN.md) | Design rationale: modelling and normalization choices, referential actions, the coming virtual-office plan, where the free-form notes belong, and the improvement |
| [BUSINESS_QUESTIONS.md](BUSINESS_QUESTIONS.md) | The questions and the rule the database must meet (given), followed by my answers |

## Project layout

```
data/                     sample exports from the business (given, unchanged)
sql/
  schema.sql              tables, keys, constraints, audit triggers (re-runnable)
  seed.sql                loads the sample data; proves the double-booking is refused
  constraint_checks.sql   tries to break each business rule; all changes rolled back
  queries.sql             answers to business questions Q1-Q5, each with a note
  improvement.sql         member_monthly_usage view: overage billing and plan advice
  roles.sql               hub_app, the application's limited login (cannot rewrite history)
java/                     JDBC data-access layer (Maven, Java 21)
  src/main/java/com/amalitech/hubcoworking/
    db/                   connection settings, transactions, error translation
    member/               Member, NewMember, MemberDao (full CRUD)
    booking/              Booking, NewBooking, BookingDao (full CRUD)
    resource/             Resource, ResourceDao (look up a room or desk)
    audit/                AuditEntry, AuditLogDao (read the audit trail)
    Demo.java, Main.java  runnable demo
  src/test/java/...       99 tests against a real PostgreSQL 18.7, including the SQL scripts
```

## Prerequisites

- **PostgreSQL 17 or newer** (developed and tested on **18.7**), installed locally. The
  Windows installer from postgresql.org runs it as the service `postgresql-x64-18` and
  includes the `btree_gist` extension the schema needs.
- **Java 21** or newer, and **Maven 3.9** or newer, for the data-access layer.

The commands below are for **PowerShell on Windows**, run from the project folder. On
another system, drop the folder in front of `psql` and `createdb`.

## 1. Create the database

Put the PostgreSQL tools on the path for this window and create the `hub` database:

```powershell
$env:Path = "C:\Program Files\PostgreSQL\18\bin;" + $env:Path
createdb -h localhost -U postgres hub
```

`createdb` and `psql` ask for the password of the `postgres` user (the one chosen
during installation) each time. Typing it at that prompt keeps it out of every file,
including PowerShell's command history.

## 2. Build and load the database

Run the scripts in this order:

```powershell
psql -h localhost -U postgres -d hub -v ON_ERROR_STOP=1 -f sql/schema.sql
psql -h localhost -U postgres -d hub -v ON_ERROR_STOP=1 -f sql/seed.sql
psql -h localhost -U postgres -d hub -v ON_ERROR_STOP=1 -f sql/improvement.sql
psql -h localhost -U postgres -d hub -v ON_ERROR_STOP=1 -f sql/roles.sql
```

psql shows each check's result as a `NOTICE:` line. `seed.sql` prints two: booking 45
refused as a double-booking, and all 16 invoices matching the fee of the plan they were
raised under. `improvement.sql` prints one: 2 extra room hours on FLEX billed as
120.00 GHS. `roles.sql` prints one: hub_app cannot change the audit log or history.

To start again, run all four scripts in the same order. `schema.sql` drops and
recreates every table, which also drops hub_app's rights on them; `roles.sql` grants
them again. `seed.sql` must follow `schema.sql`: on a
database that already has the data, it stops on the first duplicate. `improvement.sql`
and `roles.sql` can be re-run on their own at any time.

`roles.sql` creates **hub_app**, the login the Java code uses instead of `postgres`. It
can read the data and record bookings, members, plan changes and invoices. It cannot
change or delete the audit log, delete prices, plan holdings or invoices, or drop,
empty or alter tables. On prices it may only set the end date; on plan holdings, the
end date and the business address; on invoices, only the status (paid or void). The
schema's triggers then stop anyone, postgres included, from changing the dates of a
closed period or the lines of a PAID or VOID invoice. DESIGN.md §1 gives the details.

hub_app is created without a password. Set one once; psql asks for it twice, so it
is never typed on a command line:

```powershell
psql -h localhost -U postgres -d hub -c "\password hub_app"
```

## 3. Check the rules and answer the questions

```powershell
psql -h localhost -U postgres -d hub -v ON_ERROR_STOP=1 -f sql/constraint_checks.sql
psql -h localhost -U postgres -d hub -v ON_ERROR_STOP=1 -f sql/queries.sql
```

`constraint_checks.sql` prints 18 `NOTICE:  OK ...` lines among the results of its
checks: 14 `OK refused` (the named rule stopped a bad change; a refusal by any other
rule fails the script), 3 `OK accepted` (a valid booking
next to a refused one, and a whole-hour booking made from a session in another time
zone), and 1 `OK audited` (the audit log recorded who changed a booking). It rolls
back, so it changes nothing. `queries.sql` prints the answers to Q1-Q5 in order.

## 4. Run the Java demo

The demo reads its connection from environment variables. Only the password is
required: the one you set for hub_app. The URL defaults to
`jdbc:postgresql://localhost:5432/hub` and the user to `hub_app`. Optional:
`HUB_DB_URL`, `HUB_DB_USER`.

```powershell
$password = Read-Host "hub_app password" -AsSecureString
$env:HUB_DB_PASSWORD = [System.Net.NetworkCredential]::new("", $password).Password
mvn -f java/pom.xml compile exec:java
```

`Read-Host` asks for the password without showing it, so it is not saved in
PowerShell's command history. It stays in this window's environment until you close
the window.

It creates, reads, updates and deletes a member and a booking, shows the database
refusing a double-booking, and prints the audit trail of who changed the booking. It
needs `seed.sql` loaded, and checks for the rows it uses before creating anything. It
removes what it creates, even when a later step fails, so it can be run repeatedly.

## 5. Run the tests

```powershell
mvn -f java/pom.xml verify
```

The tests do not use your local database. They start their own PostgreSQL 18.7,
which Maven downloads the first time, so they need no setup. Before each test the
database is rebuilt from `sql/schema.sql`, `sql/seed.sql` and `sql/roles.sql`, and the
code under test connects as hub_app, so the tests check the real schema and the real
permissions. `ApplicationRoleTest` checks what hub_app is refused. `SqlScriptsTest` also runs `constraint_checks.sql`, `queries.sql` and
`improvement.sql` and checks their output. The build fails if statement or branch
coverage drops below 100% (AmaliTech Coding Standards §9). `Main`, whose only job is
to call `System.exit`, is excluded from coverage.

If `mvn clean` cannot delete `java/target` inside a OneDrive folder, pause OneDrive
syncing; it locks files while it syncs. `mvn verify` without `clean` works either way.

## Project conventions

- Java follows the AmaliTech Coding Standards, Java Edition. Indentation is **four
  spaces** (agreed project choice under §7.8), the column limit is 100, and there are
  no wildcard imports (§11.1).
- Every SQL statement in Java, in the application and the tests, is parameterized
  where it takes a value; values are never pasted into SQL.
- Database credentials come only from environment variables, and
  `ConnectionSettings` never prints the password. The application logs in as hub_app,
  never as the `postgres` superuser.
- Error messages carry PostgreSQL's main message and SQLSTATE but not its "Detail"
  text, which can quote personal data such as an email address.
- Writes from Java set `app.staff_user`, which the audit triggers record as
  `changed_by`.
- Line endings are LF everywhere (`.gitattributes`).
