package com.amalitech.hubcoworking.audit;

import java.time.OffsetDateTime;

/**
 * One recorded change: what was done, by whom, and when. The row before and after the
 * change are JSON text; {@code oldValues} is null for an insert, {@code newValues} for a
 * delete.
 */
public record AuditEntry(
        String action, String changedBy, OffsetDateTime changedAt,
        String oldValues, String newValues) {
}
