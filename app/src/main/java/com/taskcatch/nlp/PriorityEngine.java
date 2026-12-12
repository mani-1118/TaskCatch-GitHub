package com.taskcatch.nlp;

import com.taskcatch.config.Settings;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Dynamic priority engine that evaluates Critical, High, Medium and Low priority
 * based on deadlines, explicit importance/consequences, delays, and dependencies,
 * and explains why priority changed. Never triggers notifications independently.
 */
public final class PriorityEngine {
    public static final class Evaluation {
        public final Priority priority;
        public final String reason;

        public Evaluation(Priority priority, String reason) {
            this.priority = priority;
            this.reason = reason;
        }
    }

    private static final Pattern DEPENDENCY = Pattern.compile(
            "\\b(depends on|blocked by|waiting on|required for|needed for|prerequisite|before we can|before i can)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CONSEQUENCE = Pattern.compile(
            "\\b(or else|penalty|fine|late fee|last date|last chance|mandatory|compulsory|without fail|account suspended|blocked)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CRITICAL_WORDS = Pattern.compile(
            "\\b(critical|emergency|immediately|right now|urgent!+|asap|final reminder)\\b",
            Pattern.CASE_INSENSITIVE);

    private PriorityEngine() { }

    public static Evaluation evaluate(String text, LocalDateTime now, LocalDateTime due,
                                      LocalDateTime createdAt, Settings config,
                                      Pattern urgentPattern, Pattern relaxedPattern) {
        if (relaxedPattern != null && Words.contains(relaxedPattern, text)) {
            return new Evaluation(Priority.LOW, "Marked low priority (relaxed phrasing)");
        }

        int score = 0;
        List<String> reasons = new ArrayList<>();

        boolean hasUrgent = urgentPattern != null && Words.contains(urgentPattern, text);
        boolean hasCritical = CRITICAL_WORDS.matcher(text).find();
        boolean hasConsequence = CONSEQUENCE.matcher(text).find();
        boolean hasDependency = DEPENDENCY.matcher(text).find();

        if (hasCritical) {
            score += 2;
            reasons.add("Critical/immediate phrasing");
        } else if (hasUrgent) {
            score += 2;
            reasons.add("Urgency keyword detected");
        }

        if (hasConsequence) {
            score += 1;
            reasons.add("Deadline consequence/mandatory requirement");
        }

        if (hasDependency) {
            score += 1;
            reasons.add("Dependency/blocking task detected");
        }

        if (due != null) {
            long hours = Duration.between(now, due).toHours();
            int highWithin = config.integer("nlp.priority.highWithinHours");
            int lowBeyondDays = config.integer("nlp.priority.lowBeyondDays");
            if (hours < 0) {
                long overdueDays = Math.max(0, (-hours) / 24);
                score += overdueDays >= 1 ? 3 : 2;
                reasons.add(overdueDays >= 1
                        ? "Overdue by " + overdueDays + " day(s)"
                        : "Recently overdue");
            } else if (hours <= 6) {
                score += 3;
                reasons.add("Due within " + Math.max(1, hours) + " hour(s)");
            } else if (hours <= highWithin) {
                score += 2;
                reasons.add("Due within " + Math.max(1, hours) + " hour(s)");
            } else if (hours <= 72) {
                score += 1;
                reasons.add("Approaching deadline (<3 days)");
            } else if (hours > 24L * lowBeyondDays && !hasUrgent && !hasCritical && !hasConsequence) {
                score -= 1;
                reasons.add("Due more than " + lowBeyondDays + " days away");
            }
        }

        if (createdAt != null && Duration.between(createdAt, now).toDays() >= 3) {
            score += 1;
            reasons.add("Pending/uncompleted for " + Duration.between(createdAt, now).toDays() + " days");
        }

        Priority priority;
        if (score >= 4) {
            priority = Priority.CRITICAL;
        } else if (score >= 2) {
            priority = Priority.HIGH;
        } else if (score <= -1) {
            priority = Priority.LOW;
        } else {
            priority = Priority.MEDIUM;
        }

        String explanation = reasons.isEmpty() ? "Standard timeline & context" : String.join(" • ", reasons);
        return new Evaluation(priority, explanation);
    }
}
