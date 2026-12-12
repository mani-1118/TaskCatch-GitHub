package com.taskcatch.security;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Salted, slow password hashing (PBKDF2-HMAC-SHA256) and related helpers. */
public final class Passwords {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int SALT_BYTES = 16;
    private static final int HASH_BITS = 256;

    private Passwords() { }

    public static String newSalt() { return hex(random(SALT_BYTES)); }

    /** Random token used for sessions and recovery codes. */
    public static String newToken(int bytes) { return hex(random(bytes)); }

    public static String hash(String secret, String saltHex, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(secret.toCharArray(), unhex(saltHex), iterations, HASH_BITS);
        try {
            return hex(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Password hashing is unavailable", e);
        } finally {
            spec.clearPassword();
        }
    }

    /** Constant-time check. */
    public static boolean matches(String secret, String saltHex, int iterations, String expectedHash) {
        return MessageDigest.isEqual(unhex(hash(secret, saltHex, iterations)), unhex(expectedHash));
    }

    /** Fast digest for high-entropy values (session tokens, duplicate detection). */
    public static String sha256(String value) {
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(value.getBytes("UTF-8")));
        } catch (GeneralSecurityException | java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] random(int count) {
        byte[] bytes = new byte[count];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(String.format("%02x", b));
        return out.toString();
    }

    private static byte[] unhex(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
