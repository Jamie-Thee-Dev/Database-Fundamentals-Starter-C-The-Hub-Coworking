package com.amalitech.hubcoworking.member;

import java.util.Locale;
import java.util.Objects;

/**
 * The details of a member to be created. The email is stored in the canonical form the
 * schema requires (trimmed, lower case), so one address is always one member.
 */
public record NewMember(String fullName, String email, Integer companyId) {

    public NewMember {
        fullName = Objects.requireNonNull(fullName, "fullName").strip();
        email = canonicalEmail(email);
    }

    static String canonicalEmail(String email) {
        return Objects.requireNonNull(email, "email").strip().toLowerCase(Locale.ROOT);
    }
}
