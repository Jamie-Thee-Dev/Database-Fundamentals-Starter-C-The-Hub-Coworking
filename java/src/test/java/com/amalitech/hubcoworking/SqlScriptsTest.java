package com.amalitech.hubcoworking;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Runs the project's SQL scripts exactly as delivered and checks what they produce. */
class SqlScriptsTest {

    private static final int RULE_CHECK_COUNT = 18;
    private static final int SEEDED_MEMBER_COUNT = 8;
    private static final int Q1_ROOM_USE = 0;
    private static final int Q2_REVENUE = 1;
    private static final int Q3_UNDER_USERS = 2;
    private static final int Q4_INVOICES = 3;
    private static final int Q4_JANUARY_LINES = 4;
    private static final int Q5_PLAN_ON_DATE = 5;

    @BeforeEach
    void loadSeedData() {
        TestDatabase.seeded();
    }

    // The two seed tests load the data again because @BeforeEach does not keep the
    // notices that seed.sql prints, and the notices are what these tests check.
    @Test
    void seedProvesTheDoubleBookingIsRefused() {
        TestDatabase.runScript("schema.sql");

        List<String> notices = TestDatabase.runScript("seed.sql").notices();

        assertTrue(notices.contains(
                "OK: booking 45 (Room A, 2025-02-20 11:00) was refused as a double-booking"));
    }

    @Test
    void seedChecksEveryInvoiceAgainstItsPlanFee() {
        TestDatabase.runScript("schema.sql");

        List<String> notices = TestDatabase.runScript("seed.sql").notices();

        assertTrue(notices.contains(
                "OK: all 16 invoices match the fee of the plan they were raised under"));
    }

    @Test
    void everyConstraintCheckPasses() {
        List<String> notices = TestDatabase.runScript("constraint_checks.sql").notices();

        assertEquals(RULE_CHECK_COUNT, notices.stream().filter(n -> n.startsWith("OK")).count());
    }

    @Test
    void q1ReportsRoomUseIncludingAvailableHours() {
        List<List<String>> rooms = queryResults().get(Q1_ROOM_USE);

        assertEquals(List.of(List.of("Room B", "14", "160", "8.75"),
                List.of("Room A", "6", "160", "3.75")), rooms);
    }

    @Test
    void q2ListsEveryMemberByInvoicedTotal() {
        List<String> members = memberNames(Q2_REVENUE);

        assertEquals(List.of("Bright Asare", "Efua", "Linda Owusu", "Nii Armah", "Tunde Bello",
                "Zainab Musah", "Kojo Anane", "Naa Dedei"), members);
    }

    @Test
    void q2TotalsMatchTheInvoices() {
        List<String> totals = queryResults().get(Q2_REVENUE).stream()
                .map(row -> row.get(4)).toList();

        assertEquals(List.of("4000.00", "4000.00", "1800.00", "1800.00", "1800.00",
                "1200.00", "600.00", "600.00"), totals);
    }

    @Test
    void q2SplitsZainabsRevenueByMonth() {
        List<String> zainab = queryResults().get(Q2_REVENUE).stream()
                .filter(row -> row.get(0).equals("Zainab Musah")).findFirst().orElseThrow();

        assertAll(
                () -> assertAmount("900", zainab.get(2)),
                () -> assertAmount("300", zainab.get(3)),
                () -> assertAmount("1200", zainab.get(4)));
    }

    @Test
    void q3IncludesEfuaWhoBookedNothing() {
        assertTrue(memberNames(Q3_UNDER_USERS).contains("Efua"));
    }

    @Test
    void q3LeavesOutNaaWhoUsedAllHerHours() {
        assertFalse(memberNames(Q3_UNDER_USERS).contains("Naa Dedei"));
    }

    @Test
    void q3ListsSevenUnderUsers() {
        assertEquals(7, memberNames(Q3_UNDER_USERS).size());
    }

    @Test
    void q4ShowsThePlanBehindEachOfZainabsInvoices() {
        List<String> plans = queryResults().get(Q4_INVOICES).stream()
                .map(row -> row.get(4)).toList();

        assertEquals(List.of("RESIDENT", "FLEX"), plans);
    }

    @Test
    void q4ShowsZainabsJanuaryInvoiceLineByLine() {
        List<List<String>> lines = queryResults().get(Q4_JANUARY_LINES);

        assertAll(
                () -> assertEquals(1, lines.size()),
                () -> assertEquals("MONTHLY_FEE", lines.get(0).get(1)),
                () -> assertAmount("900", lines.get(0).get(4)));
    }

    @Test
    void q5FindsBrightsPlanOnTheTenthOfJanuary() {
        List<String> answer = queryResults().get(Q5_PLAN_ON_DATE).get(0);

        assertEquals("RESIDENT", answer.get(2));
    }

    @Test
    void improvementBillsExtraRoomHoursAtThePlanRate() {
        List<String> notices = TestDatabase.runScript("improvement.sql").notices();

        assertEquals(List.of("OK: 2 extra room hours on FLEX are billed as 120.00 GHS"), notices);
    }

    @Test
    void improvementListsEveryMemberForFebruary() {
        List<List<String>> february = TestDatabase.runScript("improvement.sql").tables().get(0);

        assertEquals(SEEDED_MEMBER_COUNT, february.size());
    }

    @Test
    void rolesScriptConfirmsTheAppLoginCannotChangeHistory() {
        List<String> notices = TestDatabase.runScript("roles.sql").notices();

        assertEquals(List.of(
                "OK: hub_app can use the data but cannot change the audit log or history"),
                notices);
    }

    private static void assertAmount(String expected, String actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(actual)),
                () -> "expected " + expected + " but was " + actual);
    }

    private static List<String> memberNames(int resultTable) {
        return queryResults().get(resultTable).stream().map(row -> row.get(0)).toList();
    }

    private static List<List<List<String>>> queryResults() {
        return TestDatabase.runScript("queries.sql").tables();
    }
}
