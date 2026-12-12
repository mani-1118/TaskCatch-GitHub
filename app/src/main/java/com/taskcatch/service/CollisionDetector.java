package com.taskcatch.service;

import com.taskcatch.data.Task;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Detects overlapping or competing scheduled tasks and suggests available free slots.
 */
public final class CollisionDetector {
    public static final class Result {
        public final List<Task> conflicts;
        public final List<Long> suggestedSlots;

        public Result(List<Task> conflicts, List<Long> suggestedSlots) {
            this.conflicts = conflicts;
            this.suggestedSlots = suggestedSlots;
        }

        public boolean hasConflict() {
            return !conflicts.isEmpty();
        }
    }

    private CollisionDetector() { }

    public static Result detect(Task candidate, List<Task> existingScheduled, long nowMillis) {
        return detect(candidate, existingScheduled, nowMillis, ZoneId.systemDefault());
    }

    public static Result detect(Task candidate, List<Task> existingScheduled, long nowMillis, ZoneId zone) {
        List<Task> conflicts = new ArrayList<>();
        if (candidate == null || candidate.dueAt <= 0 || !candidate.timeConfirmed) {
            return new Result(conflicts, new ArrayList<>());
        }
        long durMs = TimeUnit.MINUTES.toMillis(Math.max(15, candidate.durationMinutes));
        long start = candidate.dueAt;
        long end = start + durMs;

        List<Task> active = new ArrayList<>();
        for (Task t : existingScheduled) {
            if (t.id == candidate.id || t.status != Task.Status.SCHEDULED || t.dueAt <= 0 || !t.timeConfirmed) {
                continue;
            }
            active.add(t);
            long tDurMs = TimeUnit.MINUTES.toMillis(Math.max(15, t.durationMinutes));
            long tStart = t.dueAt;
            long tEnd = tStart + tDurMs;
            if (start < tEnd && end > tStart) {
                conflicts.add(t);
            }
        }

        List<Long> suggestions = new ArrayList<>();
        if (!conflicts.isEmpty()) {
            suggestions = suggestFreeSlots(start, durMs, active, nowMillis, zone);
        }
        return new Result(conflicts, suggestions);
    }

    private static List<Long> suggestFreeSlots(long desiredStart, long durMs,
                                               List<Task> active, long nowMillis, ZoneId zone) {
        LocalDate targetDate = Instant.ofEpochMilli(desiredStart).atZone(zone).toLocalDate();
        List<Long> candidates = new ArrayList<>();
        LocalTime cursor = LocalTime.of(8, 0);
        LocalTime endOfDay = LocalTime.of(21, 30);

        while (!cursor.isAfter(endOfDay)) {
            long slotStart = LocalDateTime.of(targetDate, cursor).atZone(zone).toInstant().toEpochMilli();
            long slotEnd = slotStart + durMs;
            if (slotStart > nowMillis + TimeUnit.MINUTES.toMillis(5) && isFree(slotStart, slotEnd, active)) {
                candidates.add(slotStart);
            }
            cursor = cursor.plusMinutes(30);
        }

        candidates.sort(Comparator.comparingLong(s -> Math.abs(s - desiredStart)));
        return candidates.size() > 4 ? new ArrayList<>(candidates.subList(0, 4)) : candidates;
    }

    private static boolean isFree(long start, long end, List<Task> active) {
        for (Task t : active) {
            long tEnd = t.dueAt + TimeUnit.MINUTES.toMillis(Math.max(15, t.durationMinutes));
            if (start < tEnd && end > t.dueAt) return false;
        }
        return true;
    }
}
