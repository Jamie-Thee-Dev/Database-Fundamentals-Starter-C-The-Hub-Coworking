package com.amalitech.hubcoworking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.amalitech.hubcoworking.booking.BookingDao;
import com.amalitech.hubcoworking.db.DataAccessException;
import com.amalitech.hubcoworking.db.Database;
import java.sql.PreparedStatement;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What the application's login, hub_app from sql/roles.sql, can and cannot do. */
class ApplicationRoleTest {

    private static final String INSUFFICIENT_PRIVILEGE = "42501";
    private static final String INTEGRITY_VIOLATION = "23000";
    private static final String ADD_LINE_TO_PAID_INVOICE = "INSERT INTO invoice_line"
            + " (invoice_no, line_type, quantity, unit_price_ghs)"
            + " VALUES ('INV-001', 'EXTRA_ROOM_HOURS', 1, 60)";
    private static final String ADD_LINE_TO_ISSUED_INVOICE = "INSERT INTO invoice_line"
            + " (invoice_no, line_type, quantity, unit_price_ghs)"
            + " VALUES ('INV-002', 'EXTRA_ROOM_HOURS', 1, 60)";
    private static final int SEEDED_BOOKING_ID = 46;

    private Database staffDatabase;

    @BeforeEach
    void loadSeedData() {
        staffDatabase = TestDatabase.seeded().actingAs("front-desk.ama");
    }

    @Test
    void cannotDeleteAuditRecords() {
        assertEquals(INSUFFICIENT_PRIVILEGE, refusalOf("DELETE FROM audit_log"));
    }

    @Test
    void cannotRewriteWhoMadeAChange() {
        assertEquals(INSUFFICIENT_PRIVILEGE,
                refusalOf("UPDATE audit_log SET changed_by = 'someone-else'"));
    }

    @Test
    void cannotWriteAuditRecordsDirectly() {
        assertEquals(INSUFFICIENT_PRIVILEGE, refusalOf("INSERT INTO audit_log"
                + " (table_name, row_key, action, changed_by, db_user)"
                + " VALUES ('booking', '1', 'DELETE', 'nobody', 'nobody')"));
    }

    @Test
    void cannotDeleteAnInvoice() {
        assertEquals(INSUFFICIENT_PRIVILEGE, refusalOf("DELETE FROM invoice"));
    }

    @Test
    void cannotMoveAnInvoiceToAnotherMembership() {
        assertEquals(INSUFFICIENT_PRIVILEGE, refusalOf("UPDATE invoice SET membership_id = 1"));
    }

    @Test
    void canVoidAnInvoice() {
        assertEquals(1, run("UPDATE invoice SET status = 'VOID' WHERE invoice_no = 'INV-001'"));
    }

    @Test
    void cannotAddALineToAPaidInvoice() {
        assertEquals(INTEGRITY_VIOLATION, refusalOf(ADD_LINE_TO_PAID_INVOICE));
    }

    @Test
    void canAddALineToAnIssuedInvoice() {
        assertEquals(1, run(ADD_LINE_TO_ISSUED_INVOICE));
    }

    @Test
    void cannotChangeTheEndOfAClosedPlanPeriod() {
        assertEquals(INTEGRITY_VIOLATION, refusalOf("UPDATE membership"
                + " SET valid_to = DATE '2025-01-10' WHERE valid_to IS NOT NULL"));
    }

    @Test
    void cannotChangeWhenABookingWasMade() {
        assertEquals(INSUFFICIENT_PRIVILEGE, refusalOf("UPDATE booking SET created_at = now()"));
    }

    @Test
    void cannotRewriteAPastPrice() {
        assertEquals(INSUFFICIENT_PRIVILEGE,
                refusalOf("UPDATE plan_price SET monthly_fee_ghs = 1"));
    }

    @Test
    void cannotDeletePriceHistory() {
        assertEquals(INSUFFICIENT_PRIVILEGE, refusalOf("DELETE FROM plan_price"));
    }

    @Test
    void canCloseTheCurrentPriceOfAPlan() {
        assertEquals(1, run("UPDATE plan_price SET valid_to = DATE '2025-03-01'"
                + " WHERE plan_code = 'FLEX' AND valid_to IS NULL"));
    }

    @Test
    void cannotRewriteWhichPlanAMemberWasOn() {
        assertEquals(INSUFFICIENT_PRIVILEGE, refusalOf("UPDATE membership SET plan_code = 'FLEX'"));
    }

    @Test
    void cannotDeletePlanHistory() {
        assertEquals(INSUFFICIENT_PRIVILEGE, refusalOf("DELETE FROM membership"));
    }

    @Test
    void cannotDropATable() {
        assertEquals(INSUFFICIENT_PRIVILEGE, refusalOf("DROP TABLE booking"));
    }

    @Test
    void cannotSwitchOffTheAuditTriggers() {
        assertEquals(INSUFFICIENT_PRIVILEGE,
                refusalOf("ALTER TABLE booking DISABLE TRIGGER booking_audit"));
    }

    @Test
    void cannotEmptyATable() {
        assertEquals(INSUFFICIENT_PRIVILEGE, refusalOf("TRUNCATE booking CASCADE"));
    }

    @Test
    void recordsTheDatabaseLoginBesideTheStaffMemberItNames() {
        new BookingDao(staffDatabase).delete(SEEDED_BOOKING_ID);

        assertEquals("front-desk.ama / hub_app", TestDatabase.queryForString(
                "SELECT changed_by || ' / ' || db_user FROM audit_log"
                        + " WHERE table_name = 'booking' AND action = 'DELETE' AND row_key = ?",
                Integer.toString(SEEDED_BOOKING_ID)));
    }

    private String refusalOf(String sql) {
        return assertThrows(DataAccessException.class, () -> run(sql)).sqlState();
    }

    private int run(String sql) {
        return staffDatabase.inTransaction("run " + sql, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                return statement.executeUpdate();
            }
        });
    }
}
