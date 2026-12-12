package com.taskcatch.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.taskcatch.nlp.Category;
import com.taskcatch.nlp.TrainingSample;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A user's categories, notification sources, preferences and NLP corrections. */
public final class UserData {
    private final Database database;

    public UserData(Database database) { this.database = database; }

    private SQLiteDatabase db() { return database.getWritableDatabase(); }

    private static String[] id(long value) { return new String[]{String.valueOf(value)}; }

    /** The first category (lowest id) is the fallback. */
    public List<Category> categories(long userId) {
        List<Category> out = new ArrayList<>();
        try (Cursor c = db().rawQuery(
                "SELECT id, name, keywords FROM categories WHERE user_id=? ORDER BY id", id(userId))) {
            while (c.moveToNext()) out.add(new Category(c.getLong(0), c.getString(1), c.getString(2)));
        }
        return out;
    }

    /** Creates (categoryId 0) or updates a category. Returns false if the name is already taken. */
    public boolean saveCategory(long userId, long categoryId, String name, String keywords) {
        ContentValues v = new ContentValues();
        v.put("user_id", userId);
        v.put("name", name);
        v.put("keywords", keywords);
        if (categoryId == 0) return db().insert("categories", null, v) != -1;
        return db().updateWithOnConflict("categories", v, "id=?", id(categoryId),
                SQLiteDatabase.CONFLICT_IGNORE) == 1;
    }

    /** Deletes a category and moves its tasks to the fallback. */
    public void deleteCategory(long userId, long categoryId) {
        long fallback = categories(userId).get(0).id;
        if (categoryId == fallback) return;
        ContentValues v = new ContentValues();
        v.put("category_id", fallback);
        db().update("tasks", v, "category_id=?", id(categoryId));
        db().delete("categories", "id=?", id(categoryId));
    }

    public Set<String> sources(long userId) {
        Set<String> out = new HashSet<>();
        try (Cursor c = db().rawQuery("SELECT package FROM sources WHERE user_id=?", id(userId))) {
            while (c.moveToNext()) out.add(c.getString(0));
        }
        return out;
    }

    public void setSource(long userId, String packageName, boolean enabled) {
        if (enabled) {
            ContentValues v = new ContentValues();
            v.put("user_id", userId);
            v.put("package", packageName);
            db().insertWithOnConflict("sources", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        } else {
            db().delete("sources", "user_id=? AND package=?",
                    new String[]{String.valueOf(userId), packageName});
        }
    }

    public long preference(long userId, String name, long fallback) {
        try (Cursor c = db().rawQuery("SELECT value FROM preferences WHERE user_id=? AND name=?",
                new String[]{String.valueOf(userId), name})) {
            return c.moveToFirst() ? Long.parseLong(c.getString(0)) : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public void setPreference(long userId, String name, long value) {
        setTextPreference(userId, name, String.valueOf(value));
    }

    public String textPreference(long userId, String name, String fallback) {
        try (Cursor c = db().rawQuery("SELECT value FROM preferences WHERE user_id=? AND name=?",
                new String[]{String.valueOf(userId), name})) {
            return c.moveToFirst() ? c.getString(0) : fallback;
        }
    }

    public void setTextPreference(long userId, String name, String value) {
        ContentValues v = new ContentValues();
        v.put("user_id", userId);
        v.put("name", name);
        v.put("value", value == null ? "" : value);
        db().insertWithOnConflict("preferences", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Remembers what the user decided about a message, so the classifiers learn from it. */
    public void saveFeedback(long userId, String text, String intent, String category) {
        ContentValues v = new ContentValues();
        v.put("user_id", userId);
        v.put("text", text);
        v.put("intent", intent);
        v.put("category", category);
        db().insertWithOnConflict("feedback", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Appends this user's corrections to the built-in training data. */
    public void addFeedback(long userId, List<TrainingSample> intents, List<TrainingSample> categories) {
        try (Cursor c = db().rawQuery(
                "SELECT text, intent, category FROM feedback WHERE user_id=?", id(userId))) {
            while (c.moveToNext()) {
                intents.add(new TrainingSample(c.getString(1), c.getString(0)));
                if (!c.getString(2).isEmpty()) {
                    categories.add(new TrainingSample(c.getString(2), c.getString(0)));
                }
            }
        }
    }
}
