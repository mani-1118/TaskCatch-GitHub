package com.taskcatch.security;

import java.util.regex.Pattern;

/** Input rules for account forms. Returns the problem found, or null when the input is fine. */
public final class Validator {
    public enum Problem { NAME_REQUIRED, EMAIL_INVALID, PASSWORD_WEAK, PASSWORD_MISMATCH }

    private static final Pattern EMAIL =
            Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}$");

    private Validator() { }

    public static String normaliseEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(java.util.Locale.ROOT);
    }

    public static Problem email(String email) {
        return EMAIL.matcher(normaliseEmail(email)).matches() ? null : Problem.EMAIL_INVALID;
    }

    /** A strong password has the minimum length plus upper case, lower case and a digit. */
    public static Problem password(String password, String confirm, int minLength) {
        boolean upper = false, lower = false, digit = false;
        for (char c : password.toCharArray()) {
            upper |= Character.isUpperCase(c);
            lower |= Character.isLowerCase(c);
            digit |= Character.isDigit(c);
        }
        if (password.length() < minLength || !upper || !lower || !digit) return Problem.PASSWORD_WEAK;
        return password.equals(confirm) ? null : Problem.PASSWORD_MISMATCH;
    }

    public static Problem registration(String name, String email, String password, String confirm,
                                       int minLength) {
        if (name == null || name.trim().isEmpty()) return Problem.NAME_REQUIRED;
        Problem problem = email(email);
        return problem != null ? problem : password(password, confirm, minLength);
    }
}
