package com.taskcatch.service;

import com.taskcatch.data.Task;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Computes next recurring task occurrences and readable schedules.
 */
public final class RecurrenceEngine {
    private RecurrenceEngine() { }

    /**
     * Returns epoch millis for the next occurrence after {@code baseMillis},
     * or 0 if recurrence is NONE, paused, or past {@code task.recurrenceEndAt}.
     */
    public static long nextDueMillis(Task task, long baseMillis) {
        return nextDueMillis(task, baseMillis, ZoneId.systemDefault());
    }

    public static long nextDueMillis(Task task, long baseMillis, ZoneId zone) {
        if (task == null || !task.isRecurring() || task.recurrencePaused) return 0;
        long anchor = baseMillis > 0 ? baseMillis : System.currentTimeMillis();
        LocalDateTime current = LocalDateTime.ofInstant(Instant.ofEpochMilli(anchor), zone);
        LocalDate date = current.toLocalDate();
        LocalTime time = current.toLocalTime();
        int interval = Math.max(1, task.recurrenceInterval);

        LocalDate nextDate;
        switch (task.recurrenceRule) {
            case DAILY:
                nextDate = date.plusDays(1);
                break;
            case WEEKDAYS:
                nextDate = date.plusDays(1);
                while (nextDate.getDayOfWeek() == DayOfWeek.SATURDAY
                        || nextDate.getDayOfWeek() == DayOfWeek.SUNDAY) {
                    nextDate = nextDate.plusDays(1);
                }
                break;
            case WEEKLY:
                nextDate = nextWeeklyDate(date, parseDays(task.recurrenceDays, date.getDayOfWeek().getValue()), interval);
                break;
            case MONTHLY:
                nextDate = date.plusMonths(interval);
                break;
            case CUSTOM:
                nextDate = date.plusDays(interval);
                break;
            default:
                return 0;
        }
        long nextMillis = LocalDateTime.of(nextDate, time).atZone(zone).toInstant().toEpochMilli();
        if (task.recurrenceEndAt > 0 && nextMillis > task.recurrenceEndAt) return 0;
        return nextMillis;
    }

    private static LocalDate nextWeeklyDate(LocalDate fromDate, List<Integer> isoDays, int weekInterval) {
        int currentIso = fromDate.getDayOfWeek().getValue();
        for (int day : isoDays) {
            if (day > currentIso) {
                return fromDate.plusDays(day - currentIso);
            }
        }
        // Wrap to the first selected day after weekInterval weeks.
        int firstDay = isoDays.get(0);
        int daysToNextWeekStart = 7 - currentIso + 1; // days until next Monday
        LocalDate nextMonday = fromDate.plusDays(daysToNextWeekStart + 7L * (weekInterval - 1));
        return nextMonday.plusDays(firstDay - 1L);
    }

    public static List<Integer> parseDays(String csv, int fallbackDay) {
        List<Integer> out = new ArrayList<>();
        if (csv != null && !csv.trim().isEmpty()) {
            for (String part : csv.split(",")) {
                try {
                    int val = Integer.parseInt(part.trim());
                    if (val >= 1 && val <= 7 && !out.contains(val)) out.add(val);
                } catch (NumberFormatException ignored) { }
            }
        }
        if (out.isEmpty() && fallbackDay >= 1 && fallbackDay <= 7) out.add(fallbackDay);
        Collections.sort(out);
        return out;
    }

    public static String describe(Task task) {
        if (task == null || !task.isRecurring()) return "";
        String paused = task.recurrencePaused ? " (Paused)" : "";
        switch (task.recurrenceRule) {
            case DAILY:
                return "Daily" + paused;
            case WEEKDAYS:
                return "Weekdays (Mon–Fri)" + paused;
            case WEEKLY: {
                List<Integer> days = parseDays(task.recurrenceDays, 0);
                StringBuilder sb = new StringBuilder();
                if (task.recurrenceInterval > 1) sb.append("Every ").append(task.recurrenceInterval).append(" weeks");
                else sb.append("Weekly");
                if (!days.isEmpty()) {
                    sb.append(" • ");
                    for (int i = 0; i < days.size(); i++) {
                        if (i > 0) sb.append(", ");
                        sb.append(DayOfWeek.of(days.get(i)).getDisplayName(TextStyle.SHORT, Locale.getDefault()));
                    }
                }
                return sb.append(paused).toString();
            }
            case MONTHLY:
                return (task.recurrenceInterval > 1
                        ? "Every " + task.recurrenceInterval + " months" : "Monthly") + paused;
            case CUSTOM:
                return "Every " + Math.max(1, task.recurrenceInterval) + " day(s)" + paused;
            default:
                return "";
        }
    }
}
