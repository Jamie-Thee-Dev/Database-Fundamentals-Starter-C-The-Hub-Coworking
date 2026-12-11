package com.amalitech.hubcoworking.member;

/** A member of The Hub. {@code companyId} is null for freelancers. */
public record Member(int id, String fullName, String email, Integer companyId) {
}
