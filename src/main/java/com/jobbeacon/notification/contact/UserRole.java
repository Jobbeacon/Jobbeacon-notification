package com.jobbeacon.notification.contact;

import java.util.Locale;

/** Mirrors the backend's user role; only ADMIN receives system alerts. */
public enum UserRole {
    USER,
    ADMIN;

    /** Missing or unknown values count as USER: never send admin alerts to someone we cannot confirm is an admin. */
    public static UserRole parse(String value) {
        if (value == null || value.isBlank()) {
            return USER;
        }
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return USER;
        }
    }
}
