package com.taskcatch.data;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/** Schema. Everything a user owns is removed with the account (cascading foreign keys). */
public final class Database extends SQLiteOpenHelper {
    private static final String NAME = "taskcatch.db";
    private static final int VERSION = 2;

    public Database(Context context) { super(context, NAME, null, VERSION); }

    @Override
    public void onConfigure(SQLiteDatabase db) { db.setForeignKeyConstraintsEnabled(true); }

    @Override
    public void onCreate(SQLiteDatabase db) {
        String owner = "user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE";
        db.execSQL("CREATE TABLE users(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL,"
                + " email TEXT NOT NULL UNIQUE, password_hash TEXT NOT NULL, password_salt TEXT NOT NULL,"
                + " iterations INTEGER NOT NULL, recovery_hash TEXT NOT NULL, recovery_salt TEXT NOT NULL,"
                + " failed_attempts INTEGER NOT NULL DEFAULT 0, locked_until INTEGER NOT NULL DEFAULT 0,"
                + " session_hash TEXT, session_expires INTEGER NOT NULL DEFAULT 0,"
                + " terms_accepted_at INTEGER NOT NULL DEFAULT 0,"
                + " privacy_accepted_at INTEGER NOT NULL DEFAULT 0,"
                + " created_at INTEGER NOT NULL DEFAULT 0,"
                + " bio TEXT NOT NULL DEFAULT '')");
        db.execSQL("CREATE TABLE categories(id INTEGER PRIMARY KEY AUTOINCREMENT, " + owner + ","
                + " name TEXT NOT NULL COLLATE NOCASE, keywords TEXT NOT NULL DEFAULT '',"
                + " UNIQUE(user_id, name))");
        db.execSQL("CREATE TABLE sources(" + owner + ", package TEXT NOT NULL,"
                + " PRIMARY KEY(user_id, package))");
        db.execSQL("CREATE TABLE tasks(id INTEGER PRIMARY KEY AUTOINCREMENT, " + owner + ","
                + " title TEXT NOT NULL, message TEXT NOT NULL, source TEXT NOT NULL,"
                + " category_id INTEGER NOT NULL, intent TEXT NOT NULL DEFAULT 'TASK',"
                + " priority TEXT NOT NULL, priority_manual INTEGER NOT NULL DEFAULT 0,"
                + " priority_reason TEXT NOT NULL DEFAULT '',"
                + " status TEXT NOT NULL, due_at INTEGER NOT NULL,"
                + " time_confirmed INTEGER NOT NULL DEFAULT 1,"
                + " needs_review INTEGER NOT NULL DEFAULT 0,"
                + " suggested_times TEXT NOT NULL DEFAULT '',"
                + " interpreted_date_note TEXT NOT NULL DEFAULT '',"
                + " detected_language TEXT NOT NULL DEFAULT 'English',"
                + " reminder_lead INTEGER NOT NULL,"
                + " reminder_offsets TEXT NOT NULL DEFAULT '',"
                + " duration_minutes INTEGER NOT NULL DEFAULT 30,"
                + " calendar_event_id INTEGER NOT NULL, details TEXT NOT NULL,"
                + " fingerprint TEXT NOT NULL,"
                + " recurrence_rule TEXT NOT NULL DEFAULT 'NONE',"
                + " recurrence_interval INTEGER NOT NULL DEFAULT 1,"
                + " recurrence_days TEXT NOT NULL DEFAULT '',"
                + " recurrence_paused INTEGER NOT NULL DEFAULT 0,"
                + " recurrence_end_at INTEGER NOT NULL DEFAULT 0,"
                + " parent_task_id INTEGER NOT NULL DEFAULT 0,"
                + " source_received_at INTEGER NOT NULL DEFAULT 0,"
                + " forgotten_dismissed_at INTEGER NOT NULL DEFAULT 0,"
                + " forgotten_snoozed_until INTEGER NOT NULL DEFAULT 0,"
                + " forgotten_alerted_at INTEGER NOT NULL DEFAULT 0,"
                + " created_at INTEGER NOT NULL,"
                + " updated_at INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX tasks_by_user ON tasks(user_id, status, due_at)");
        db.execSQL("CREATE TABLE feedback(" + owner + ", text TEXT NOT NULL, intent TEXT NOT NULL,"
                + " category TEXT NOT NULL, PRIMARY KEY(user_id, text))");
        db.execSQL("CREATE TABLE preferences(" + owner + ", name TEXT NOT NULL, value TEXT NOT NULL,"
                + " PRIMARY KEY(user_id, name))");
        createNotificationHistoryTable(db, owner);
    }

    private void createNotificationHistoryTable(SQLiteDatabase db, String owner) {
        db.execSQL("CREATE TABLE IF NOT EXISTS notification_history("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, " + owner + ","
                + " source TEXT NOT NULL, summary TEXT NOT NULL, fingerprint TEXT NOT NULL,"
                + " received_at INTEGER NOT NULL, action_taken TEXT NOT NULL DEFAULT 'NOTIFIED',"
                + " task_id INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX IF NOT EXISTS notif_history_fp ON notification_history(user_id, fingerprint, received_at)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            String[] userCols = {
                    "ALTER TABLE users ADD COLUMN terms_accepted_at INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE users ADD COLUMN privacy_accepted_at INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE users ADD COLUMN created_at INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE users ADD COLUMN bio TEXT NOT NULL DEFAULT ''"
            };
            for (String sql : userCols) db.execSQL(sql);

            String[] taskCols = {
                    "ALTER TABLE tasks ADD COLUMN intent TEXT NOT NULL DEFAULT 'TASK'",
                    "ALTER TABLE tasks ADD COLUMN priority_manual INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE tasks ADD COLUMN priority_reason TEXT NOT NULL DEFAULT ''",
                    "ALTER TABLE tasks ADD COLUMN time_confirmed INTEGER NOT NULL DEFAULT 1",
                    "ALTER TABLE tasks ADD COLUMN needs_review INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE tasks ADD COLUMN suggested_times TEXT NOT NULL DEFAULT ''",
                    "ALTER TABLE tasks ADD COLUMN interpreted_date_note TEXT NOT NULL DEFAULT ''",
                    "ALTER TABLE tasks ADD COLUMN detected_language TEXT NOT NULL DEFAULT 'English'",
                    "ALTER TABLE tasks ADD COLUMN reminder_offsets TEXT NOT NULL DEFAULT ''",
                    "ALTER TABLE tasks ADD COLUMN duration_minutes INTEGER NOT NULL DEFAULT 30",
                    "ALTER TABLE tasks ADD COLUMN recurrence_rule TEXT NOT NULL DEFAULT 'NONE'",
                    "ALTER TABLE tasks ADD COLUMN recurrence_interval INTEGER NOT NULL DEFAULT 1",
                    "ALTER TABLE tasks ADD COLUMN recurrence_days TEXT NOT NULL DEFAULT ''",
                    "ALTER TABLE tasks ADD COLUMN recurrence_paused INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE tasks ADD COLUMN recurrence_end_at INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE tasks ADD COLUMN parent_task_id INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE tasks ADD COLUMN source_received_at INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE tasks ADD COLUMN forgotten_dismissed_at INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE tasks ADD COLUMN forgotten_snoozed_until INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE tasks ADD COLUMN forgotten_alerted_at INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE tasks ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0"
            };
            for (String sql : taskCols) db.execSQL(sql);
            createNotificationHistoryTable(db, "user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE");
        }
    }
}
