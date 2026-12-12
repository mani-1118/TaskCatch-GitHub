package com.taskcatch.ui;

import java.time.LocalTime;

/** Generates dynamic, context-aware greetings based on time of day and workload. */
final class GreetingHelper {
    private GreetingHelper() { }

    static String build(String fullName, int todayCount, int overdueCount, int reviewCount, int forgottenCount) {
        String first = firstName(fullName);
        int hour = LocalTime.now().getHour();

        if (overdueCount > 0) {
            if (hour < 12) {
                return "Morning reset, " + first + " — " + overdueCount + " overdue item" + plural(overdueCount) + " waiting";
            }
            return "Steady focus, " + first + " — let's clear " + overdueCount + " overdue task" + plural(overdueCount);
        }

        if (forgottenCount > 0) {
            return "Heads up, " + first + " — " + forgottenCount + " task" + plural(forgottenCount) + " may need attention";
        }

        if (hour >= 5 && hour < 12) {
            if (todayCount > 0) {
                return "Rise & shine, " + first + " — " + todayCount + " task" + plural(todayCount) + " lined up today";
            }
            if (reviewCount > 0) {
                return "Good morning, " + first + " — " + reviewCount + " item" + plural(reviewCount) + " ready for review";
            }
            return "Fresh morning slate, " + first + " — ready to capture your day";
        }

        if (hour >= 12 && hour < 17) {
            if (todayCount > 0) {
                return "Afternoon momentum, " + first + " — " + todayCount + " left for today";
            }
            return "Smooth afternoon, " + first + " — everything is on track";
        }

        if (hour >= 17 && hour < 21) {
            if (todayCount > 0) {
                return "Evening wrap-up, " + first + " — " + todayCount + " remaining today";
            }
            return "Calm evening, " + first + " — all today's goals are clear";
        }

        return todayCount > 0
                ? "Quiet night hours, " + first + " — " + todayCount + " task" + plural(todayCount) + " still open"
                : "Peaceful night, " + first + " — tomorrow is well organised";
    }

    private static String firstName(String name) {
        if (name == null || name.trim().isEmpty()) return "there";
        return name.trim().split("\\s+")[0];
    }

    private static String plural(int count) {
        return count == 1 ? "" : "s";
    }
}
