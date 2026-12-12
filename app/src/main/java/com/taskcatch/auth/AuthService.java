package com.taskcatch.auth;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.taskcatch.config.Settings;
import com.taskcatch.data.Database;
import com.taskcatch.security.Passwords;
import com.taskcatch.security.Validator;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Local accounts and sessions. The device keeps a random session token; the database keeps
 * only its digest, so neither a password nor a usable token is stored there.
 */
public final class AuthService {
    public enum Result { OK, DUPLICATE, NO_ACCOUNT, WRONG_PASSWORD, WRONG_CODE, LOCKED }

    public static final class UserProfile {
        public final long id;
        public final String name;
        public final String email;
        public final String bio;
        public final long createdAt;
        public final long termsAcceptedAt;
        public final long privacyAcceptedAt;

        public UserProfile(long id, String name, String email, String bio,
                           long createdAt, long termsAcceptedAt, long privacyAcceptedAt) {
            this.id = id;
            this.name = name;
            this.email = email;
            this.bio = bio;
            this.createdAt = createdAt;
            this.termsAcceptedAt = termsAcceptedAt;
            this.privacyAcceptedAt = privacyAcceptedAt;
        }
    }

    private static final int TOKEN_BYTES = 32;
    private static final int RECOVERY_BYTES = 8;

    private final Context context;
    private final Database database;
    private final Settings config;
    private final SharedPreferences session;

    public AuthService(Context context, Database database, Settings config) {
        this.context = context.getApplicationContext();
        this.database = database;
        this.config = config;
        this.session = context.getSharedPreferences("session", Context.MODE_PRIVATE);
    }

    /** On success the recovery code is put in recoveryOut; it is shown once and never stored. */
    public Result register(String name, String email, String password,
                           List<String[]> defaultCategories, StringBuilder recoveryOut) {
        return register(name, email, password, defaultCategories, recoveryOut, System.currentTimeMillis());
    }

    public Result register(String name, String email, String password,
                           List<String[]> defaultCategories, StringBuilder recoveryOut,
                           long acceptedAt) {
        String code = Passwords.newToken(RECOVERY_BYTES);
        String passwordSalt = Passwords.newSalt(), recoverySalt = Passwords.newSalt();
        int iterations = config.integer("auth.hash.iterations");
        long now = System.currentTimeMillis();
        ContentValues v = new ContentValues();
        v.put("name", name.trim());
        v.put("email", Validator.normaliseEmail(email));
        v.put("password_salt", passwordSalt);
        v.put("password_hash", Passwords.hash(password, passwordSalt, iterations));
        v.put("iterations", iterations);
        v.put("recovery_salt", recoverySalt);
        v.put("recovery_hash", Passwords.hash(code, recoverySalt, iterations));
        v.put("terms_accepted_at", acceptedAt);
        v.put("privacy_accepted_at", acceptedAt);
        v.put("created_at", now);

        SQLiteDatabase db = database.getWritableDatabase();
        db.beginTransaction();
        try {
            long userId = db.insertWithOnConflict("users", null, v, SQLiteDatabase.CONFLICT_IGNORE);
            if (userId == -1) return Result.DUPLICATE;
            for (String[] category : defaultCategories) {
                ContentValues c = new ContentValues();
                c.put("user_id", userId);
                c.put("name", category[0]);
                c.put("keywords", category[1]);
                db.insertOrThrow("categories", null, c);
            }
            db.setTransactionSuccessful();
            recoveryOut.append(code);
            return Result.OK;
        } finally {
            db.endTransaction();
        }
    }

    public Result login(String email, String password) {
        return verify(email, password, "password_hash", "password_salt", Result.WRONG_PASSWORD);
    }

    /** Resets the password with the recovery code, then signs in. */
    public Result recover(String email, String code, String newPassword) {
        Result result = verify(email, code.trim().toLowerCase(java.util.Locale.ROOT),
                "recovery_hash", "recovery_salt", Result.WRONG_CODE);
        if (result != Result.OK) return result;
        setPassword(Validator.normaliseEmail(email), newPassword);
        return Result.OK;
    }

    public Result changePassword(long userId, String currentPassword, String newPassword) {
        SQLiteDatabase db = database.getReadableDatabase();
        String email;
        try (Cursor c = db.rawQuery(
                "SELECT email, password_hash, password_salt, iterations FROM users WHERE id=?",
                new String[]{String.valueOf(userId)})) {
            if (!c.moveToFirst()) return Result.NO_ACCOUNT;
            email = c.getString(0);
            if (!Passwords.matches(currentPassword, c.getString(2), c.getInt(3), c.getString(1))) {
                return Result.WRONG_PASSWORD;
            }
        }
        setPassword(email, newPassword);
        return Result.OK;
    }

    private void setPassword(String normalisedEmail, String newPassword) {
        String salt = Passwords.newSalt();
        int iterations = config.integer("auth.hash.iterations");
        ContentValues v = new ContentValues();
        v.put("password_salt", salt);
        v.put("password_hash", Passwords.hash(newPassword, salt, iterations));
        v.put("iterations", iterations);
        database.getWritableDatabase().update("users", v, "email=?", new String[]{normalisedEmail});
    }

    public UserProfile profile(long userId) {
        try (Cursor c = database.getReadableDatabase().rawQuery(
                "SELECT id, name, email, bio, created_at, terms_accepted_at, privacy_accepted_at "
                        + "FROM users WHERE id=?",
                new String[]{String.valueOf(userId)})) {
            if (!c.moveToFirst()) return null;
            return new UserProfile(c.getLong(0), c.getString(1), c.getString(2),
                    c.getString(3), c.getLong(4), c.getLong(5), c.getLong(6));
        }
    }

    public Result updateProfile(long userId, String name, String email, String bio) {
        String normEmail = Validator.normaliseEmail(email);
        SQLiteDatabase db = database.getWritableDatabase();
        try (Cursor c = db.rawQuery("SELECT id FROM users WHERE email=? AND id!=?",
                new String[]{normEmail, String.valueOf(userId)})) {
            if (c.moveToFirst()) return Result.DUPLICATE;
        }
        ContentValues v = new ContentValues();
        v.put("name", name.trim());
        v.put("email", normEmail);
        v.put("bio", bio == null ? "" : bio.trim());
        int updated = db.update("users", v, "id=?", new String[]{String.valueOf(userId)});
        return updated > 0 ? Result.OK : Result.NO_ACCOUNT;
    }

    private Result verify(String email, String secret, String hashColumn, String saltColumn, Result wrong) {
        SQLiteDatabase db = database.getWritableDatabase();
        try (Cursor c = db.rawQuery("SELECT id, " + hashColumn + ", " + saltColumn
                        + ", iterations, failed_attempts, locked_until FROM users WHERE email=?",
                new String[]{Validator.normaliseEmail(email)})) {
            if (!c.moveToFirst()) return Result.NO_ACCOUNT;
            long userId = c.getLong(0);
            long now = System.currentTimeMillis();
            if (c.getLong(5) > now) return Result.LOCKED;
            ContentValues v = new ContentValues();
            boolean ok = Passwords.matches(secret, c.getString(2), c.getInt(3), c.getString(1));
            int failed = ok ? 0 : c.getInt(4) + 1;
            boolean lock = failed >= config.integer("auth.lockout.attempts");
            v.put("failed_attempts", lock ? 0 : failed);
            v.put("locked_until",
                    lock ? now + TimeUnit.MINUTES.toMillis(config.integer("auth.lockout.minutes")) : 0);
            db.update("users", v, "id=?", new String[]{String.valueOf(userId)});
            if (!ok) return lock ? Result.LOCKED : wrong;
            startSession(userId);
            return Result.OK;
        }
    }

    private void startSession(long userId) {
        String token = Passwords.newToken(TOKEN_BYTES);
        ContentValues v = new ContentValues();
        v.put("session_hash", Passwords.sha256(token));
        v.put("session_expires",
                System.currentTimeMillis() + TimeUnit.DAYS.toMillis(config.integer("auth.session.days")));
        database.getWritableDatabase().update("users", v, "id=?", new String[]{String.valueOf(userId)});
        session.edit().putLong("user", userId).putString("token", token).apply();
    }

    /** Id of the signed-in user, or 0 when there is no valid session. */
    public long currentUserId() {
        long userId = session.getLong("user", 0);
        String token = session.getString("token", null);
        if (userId == 0 || token == null) return 0;
        try (Cursor c = database.getReadableDatabase().rawQuery(
                "SELECT 1 FROM users WHERE id=? AND session_hash=? AND session_expires>?",
                new String[]{String.valueOf(userId), Passwords.sha256(token),
                        String.valueOf(System.currentTimeMillis())})) {
            return c.moveToFirst() ? userId : 0;
        }
    }

    /** Keeps an active user signed in, so their reminders keep working. */
    public void extendSession() {
        long userId = currentUserId();
        if (userId == 0) return;
        ContentValues v = new ContentValues();
        v.put("session_expires",
                System.currentTimeMillis() + TimeUnit.DAYS.toMillis(config.integer("auth.session.days")));
        database.getWritableDatabase().update("users", v, "id=?", new String[]{String.valueOf(userId)});
    }

    public String displayName(long userId) {
        try (Cursor c = database.getReadableDatabase().rawQuery(
                "SELECT name FROM users WHERE id=?", new String[]{String.valueOf(userId)})) {
            return c.moveToFirst() ? c.getString(0) : "";
        }
    }

    public void logout() {
        long uid = session.getLong("user", 0);
        ContentValues v = new ContentValues();
        v.putNull("session_hash");
        v.put("session_expires", 0);
        database.getWritableDatabase().update("users", v, "id=?",
                new String[]{String.valueOf(uid)});
        session.edit().clear().apply();
        if (context instanceof com.taskcatch.TaskCatchApp) {
            ((com.taskcatch.TaskCatchApp) context).clearChatHistory(uid);
        }
    }

    public void deleteAccount(long userId) {
        database.getWritableDatabase().delete("users", "id=?", new String[]{String.valueOf(userId)});
        session.edit().clear().apply();
        if (context instanceof com.taskcatch.TaskCatchApp) {
            ((com.taskcatch.TaskCatchApp) context).clearChatHistory(userId);
        }
    }
}
