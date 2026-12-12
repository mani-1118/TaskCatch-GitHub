package com.taskcatch.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SecurityTest {
    @Test
    public void hashesAreSaltedAndVerifiable() {
        String salt = Passwords.newSalt();
        String hash = Passwords.hash("Secret123", salt, 1000);
        assertTrue(Passwords.matches("Secret123", salt, 1000, hash));
        assertFalse(Passwords.matches("secret123", salt, 1000, hash));
        assertNotEquals(hash, Passwords.hash("Secret123", Passwords.newSalt(), 1000));
        assertFalse(hash.contains("Secret123"));
    }

    @Test
    public void validatesForms() {
        assertEquals(Validator.Problem.NAME_REQUIRED,
                Validator.registration(" ", "a@b.co", "Abcdefg1", "Abcdefg1", 8));
        assertEquals(Validator.Problem.EMAIL_INVALID,
                Validator.registration("A", "a@b", "Abcdefg1", "Abcdefg1", 8));
        assertEquals(Validator.Problem.PASSWORD_WEAK,
                Validator.registration("A", "a@b.co", "abcdefgh", "abcdefgh", 8));
        assertEquals(Validator.Problem.PASSWORD_MISMATCH,
                Validator.registration("A", "a@b.co", "Abcdefg1", "Abcdefg2", 8));
        assertNull(Validator.registration("A", " A@B.co ", "Abcdefg1", "Abcdefg1", 8));
    }
}
