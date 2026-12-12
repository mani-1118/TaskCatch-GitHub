package com.taskcatch.nlp;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/** Everything the engine understood from one message. */
public final class ExtractionResult {
    public final boolean actionable;
    public final Intent intent;
    /** Probability that the message is actionable, 0..1. */
    public final double confidence;
    public final String title;
    /** Null when no date or time was mentioned. */
    public final LocalDateTime due;
    public final boolean timeExplicit;
    /** False when time is from a vague expression like "in the evening". */
    public final boolean timeConfirmed;
    /** Selectable HH:mm suggestions for vague time expressions. */
    public final List<String> suggestedTimes;
    /** Explanation when a date/time was inferred or ambiguous. */
    public final String interpretedDateNote;
    /** Duration in minutes (e.g. from time ranges like 3-4pm). */
    public final int durationMinutes;
    public final String recurrenceRule;
    public final int recurrenceInterval;
    public final String recurrenceDays;
    public final Priority priority;
    public final String priorityReason;
    public final Category category;
    public final Set<String> entities;
    public final String detectedLanguage;
    public final boolean needsReview;

    ExtractionResult(boolean actionable, Intent intent, double confidence, String title,
                     LocalDateTime due, boolean timeExplicit, boolean timeConfirmed,
                     List<String> suggestedTimes, String interpretedDateNote,
                     int durationMinutes, String recurrenceRule, int recurrenceInterval,
                     String recurrenceDays, Priority priority, String priorityReason,
                     Category category, Set<String> entities, String detectedLanguage,
                     boolean needsReview) {
        this.actionable = actionable;
        this.intent = intent;
        this.confidence = confidence;
        this.title = title;
        this.due = due;
        this.timeExplicit = timeExplicit;
        this.timeConfirmed = timeConfirmed;
        this.suggestedTimes = suggestedTimes == null ? Collections.emptyList() : suggestedTimes;
        this.interpretedDateNote = interpretedDateNote == null ? "" : interpretedDateNote;
        this.durationMinutes = Math.max(5, durationMinutes);
        this.recurrenceRule = recurrenceRule == null ? "NONE" : recurrenceRule;
        this.recurrenceInterval = Math.max(1, recurrenceInterval);
        this.recurrenceDays = recurrenceDays == null ? "" : recurrenceDays;
        this.priority = priority;
        this.priorityReason = priorityReason == null ? "" : priorityReason;
        this.category = category;
        this.entities = entities;
        this.detectedLanguage = detectedLanguage == null ? "English" : detectedLanguage;
        this.needsReview = needsReview;
    }
}
