package com.taskcatch.service;

import com.taskcatch.data.Task;
import com.taskcatch.nlp.Category;
import com.taskcatch.nlp.DateTimeExtractor;
import com.taskcatch.nlp.ExtractionResult;
import com.taskcatch.nlp.TaskExtractor;
import com.taskcatch.config.Settings;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Offline, privacy-preserving assistant connected to the signed-in user's real tasks.
 * Supports creating tasks, finding reminders, managing schedules, and app help.
 */
public final class ChatbotEngine {
    public enum ActionType { NONE, APPROVE_TASK, PICK_TIME, EDIT_TASK, REJECT_TASK, OPEN_SETTINGS }

    public static final class BotReply {
        public final String text;
        public final Task draftTask;
        public final List<Task> referencedTasks;
        public final boolean showActions;

        public BotReply(String text, Task draftTask, List<Task> referencedTasks, boolean showActions) {
            this.text = text;
            this.draftTask = draftTask;
            this.referencedTasks = referencedTasks == null ? Collections.emptyList() : referencedTasks;
            this.showActions = showActions;
        }
    }

    public interface TaskBackend {
        List<Task> allTasks();
        List<ForgottenTaskDetector.Candidate> forgottenTasks();
        CollisionDetector.Result checkCollisions(Task candidate);
        Task createDraftFromMessage(String message);
        Task completeTask(Task task);
        void saveAndApprove(Task task);
        void snoozeTask(Task task, int minutes);
        void deleteTask(Task task);
        int weekEndDay();
    }

    private static final DateTimeFormatter SHORT_DT =
            DateTimeFormatter.ofPattern("EEE, MMM d 'at' h:mm a", Locale.ENGLISH);
    private static final DateTimeFormatter SHORT_DATE =
            DateTimeFormatter.ofPattern("EEE, MMM d", Locale.ENGLISH);

    private ChatbotEngine() { }

    public static BotReply respond(String userInput, TaskBackend backend,
                                   Settings config, Settings lexicon) {
        String raw = userInput == null ? "" : userInput.trim();
        if (raw.isEmpty()) {
            return new BotReply("Ask me about your schedule, type a task to create, or ask how TaskCatch works.",
                    null, null, false);
        }
        String lower = raw.toLowerCase(Locale.ROOT);
        ZoneId zone = ZoneId.systemDefault();
        long now = System.currentTimeMillis();

        // 0. Greetings & Pleasantries
        if (lower.matches("^(?:hi|hello|hey|good\\s+(?:morning|evening|afternoon|night)|how\\s+are\\s+you|what's\\s+up|sup|thanks|thank\\s+you|ok|okay)\\b.*")) {
            return new BotReply("Hello! I'm your TaskCatch assistant. I'm here to help you manage your tasks, schedules, reminders, and app features. How can I assist you today?", null, null, false);
        }

        // 1. App Help & Privacy Queries
        if (lower.matches(".*\\b(how\\s+does|what\\s+is\\s+taskcatch|privacy|notification access|sound|sounds|recurring|collision|forgotten|help|explain)\\b.*")
                && !lower.matches(".*\\b(show|list|find|what tasks|what do i have|any forgotten|any conflict|remind me|complete|reschedule)\\b.*")) {
            return handleHelp(lower);
        }

        // Unrelated or unsupported general questions check
        boolean isTaskIntent = lower.matches(".*\\b(remind|task|todo|to-do|schedule|due|deadline|submit|pay|buy|meet|call|finish|complete|reschedule|snooze|morn|eve|today|tomorrow|monday|tuesday|wednesday|thursday|friday|saturday|sunday)\\b.*")
                || lower.startsWith("remind me") || lower.startsWith("please ") || lower.startsWith("schedule ") || lower.startsWith("buy ") || lower.startsWith("call ") || lower.startsWith("pay ") || lower.startsWith("submit ");
        boolean isGeneralQuestion = lower.endsWith("?") || lower.matches("^(?:what|who|where|when|why|how|which|tell\\s+me|write|calculate|solve|poem|joke)\\b.*");
        if (isGeneralQuestion && !isTaskIntent) {
            return new BotReply("I am TaskCatch's AI assistant, specialized in helping you manage your tasks, schedules, reminders, and app features. I don't answer general knowledge questions or trivia outside of task management.", null, null, false);
        }

        // 2. Manage Schedules: Complete / Done
        Matcher completeMatcher = Pattern.compile(
                "^(?:complete|mark|finish|done)\\s+(?:task\\s+)?(.+?)(?:\\s+(?:as\\s+)?done|\\s+completed)?$",
                Pattern.CASE_INSENSITIVE).matcher(raw);
        if (completeMatcher.find() && !lower.startsWith("complete my") && !lower.contains("?")) {
            String query = completeMatcher.group(1).trim();
            Task target = findBestActiveMatch(backend.allTasks(), query);
            if (target != null) {
                Task next = backend.completeTask(target);
                String msg = "Marked \"" + target.title + "\" as completed.";
                if (next != null && next.dueAt > 0) {
                    msg += "\nNext recurring occurrence scheduled for " + formatDue(next.dueAt, zone) + ".";
                }
                return new BotReply(msg, null, Collections.singletonList(target), false);
            }
            return new BotReply("I couldn't find an active task matching \"" + query + "\".", null, null, false);
        }

        // 3. Manage Schedules: Reschedule
        Matcher rescheduleMatcher = Pattern.compile(
                "^(?:reschedule|move|postpone|shift)\\s+(?:task\\s+)?(.+?)\\s+(?:to|for)\\s+(.+)$",
                Pattern.CASE_INSENSITIVE).matcher(raw);
        if (rescheduleMatcher.find()) {
            String query = rescheduleMatcher.group(1).trim();
            String whenExpr = rescheduleMatcher.group(2).trim();
            Task target = findBestActiveMatch(backend.allTasks(), query);
            if (target == null) {
                return new BotReply("I couldn't find an active task matching \"" + query + "\".", null, null, false);
            }
            DateTimeExtractor dte = new DateTimeExtractor(config, lexicon);
            DateTimeExtractor.Result parsed = dte.extract(whenExpr, LocalDateTime.now(zone), backend.weekEndDay());
            if (parsed.due == null) {
                return new BotReply("I found \"" + target.title + "\", but couldn't understand the time \"" + whenExpr + "\". Try e.g. \"tomorrow 4pm\".",
                        target, Collections.singletonList(target), false);
            }
            target.dueAt = parsed.due.atZone(zone).toInstant().toEpochMilli();
            target.timeConfirmed = parsed.timeConfirmed;
            target.suggestedTimes = String.join(",", parsed.suggestedTimes);
            target.interpretedDateNote = parsed.interpretedNote;
            if (!target.timeConfirmed) {
                return new BotReply("Which time works best for \"" + target.title + "\" on "
                        + formatDate(target.dueAt, zone) + "? Tap a time below to confirm:",
                        target, Collections.singletonList(target), true);
            }
            CollisionDetector.Result col = backend.checkCollisions(target);
            if (col.hasConflict()) {
                return new BotReply("Heads up — \"" + target.title + "\" at " + formatDue(target.dueAt, zone)
                        + " overlaps with \"" + col.conflicts.get(0).title + "\". Open the task to pick a free slot or keep it.",
                        target, Collections.singletonList(target), true);
            }
            backend.saveAndApprove(target);
            return new BotReply("Rescheduled \"" + target.title + "\" to " + formatDue(target.dueAt, zone) + ".",
                    null, Collections.singletonList(target), false);
        }

        // 4. Manage Schedules: Snooze / Delete
        Matcher snoozeMatcher = Pattern.compile("^snooze\\s+(.+?)(?:\\s+(?:for\\s+)?(\\d+)\\s*(?:m|min|mins|minutes))?$",
                Pattern.CASE_INSENSITIVE).matcher(raw);
        if (snoozeMatcher.find()) {
            String query = snoozeMatcher.group(1).trim();
            int mins = snoozeMatcher.group(2) != null ? Integer.parseInt(snoozeMatcher.group(2)) : 30;
            Task target = findBestActiveMatch(backend.allTasks(), query);
            if (target != null) {
                backend.snoozeTask(target, mins);
                return new BotReply("Snoozed \"" + target.title + "\" for " + mins + " minutes.", null, null, false);
            }
            return new BotReply("No active task matched \"" + query + "\".", null, null, false);
        }

        Matcher deleteMatcher = Pattern.compile("^(?:delete|remove)\\s+(?:task\\s+)?(.+)$",
                Pattern.CASE_INSENSITIVE).matcher(raw);
        if (deleteMatcher.find()) {
            String query = deleteMatcher.group(1).trim();
            Task target = findBestActiveMatch(backend.allTasks(), query);
            if (target != null) {
                backend.deleteTask(target);
                return new BotReply("Deleted task \"" + target.title + "\".", null, null, false);
            }
            return new BotReply("No task matched \"" + query + "\".", null, null, false);
        }

        // 5. Query Real User Tasks & Reminders
        if (isQuery(lower)) {
            return handleQuery(lower, backend, zone, now);
        }

        // 6. Otherwise treat as a task / message to parse and draft
        if (!isTaskIntent) {
            return new BotReply("I didn't catch a clear task request in that message. Try typing an actionable task (e.g. \"Submit assignment tomorrow 5pm\") or ask \"What tasks do I have today?\".", null, null, false);
        }
        Task draft = backend.createDraftFromMessage(raw);
        if (draft == null) {
            return new BotReply("That message looks non-actionable or was already captured recently. Try typing a clear task or asking e.g. \"What tasks do I have today?\"",
                    null, null, false);
        }

        StringBuilder reply = new StringBuilder();
        reply.append("I drafted: \"").append(draft.title).append("\"");
        if (draft.dueAt > 0) {
            if (draft.timeConfirmed) {
                reply.append("\nDue: ").append(formatDue(draft.dueAt, zone));
            } else {
                reply.append("\nDate: ").append(formatDate(draft.dueAt, zone))
                        .append(" (Time needs confirmation)");
            }
        } else {
            reply.append("\nNo date/time detected.");
        }
        if (draft.isRecurring()) {
            reply.append("\nRepeats: ").append(RecurrenceEngine.describe(draft));
        }
        reply.append("\nPriority: ").append(draft.priority.name());
        if (!draft.priorityReason.isEmpty()) reply.append(" (").append(draft.priorityReason).append(")");
        if (!draft.interpretedDateNote.isEmpty()) reply.append("\n").append(draft.interpretedDateNote);

        if (draft.timeConfirmed && draft.dueAt > 0) {
            CollisionDetector.Result col = backend.checkCollisions(draft);
            if (col.hasConflict()) {
                reply.append("\n⚠ Conflicts with: ").append(col.conflicts.get(0).title);
            }
        }
        if (!draft.timeConfirmed && !draft.suggestedTimes.isEmpty()) {
            reply.append("\nPick a time below to confirm & schedule, or tap Edit:");
        } else {
            reply.append("\nApprove to schedule, or Edit/Reject:");
        }
        return new BotReply(reply.toString(), draft, Collections.singletonList(draft), true);
    }

    private static boolean isQuery(String lower) {
        return lower.matches(".*\\b(today|tomorrow|overdue|upcoming|forgotten|needs review|pending|conflict|collision|overlap|recurring|summary|status|my tasks|reminders|find|search|show|list|what)\\b.*")
                && !lower.startsWith("remind me")
                && !lower.startsWith("please ")
                && !lower.startsWith("schedule ");
    }

    private static BotReply handleQuery(String lower, TaskBackend backend, ZoneId zone, long now) {
        List<Task> all = backend.allTasks();
        List<Task> matched = new ArrayList<>();
        String header;

        if (lower.contains("forgotten")) {
            List<ForgottenTaskDetector.Candidate> fg = backend.forgottenTasks();
            if (fg.isEmpty()) {
                return new BotReply("Good news — no forgotten tasks are detected right now.", null, null, false);
            }
            StringBuilder sb = new StringBuilder("Potentially forgotten tasks (" + fg.size() + "):\n");
            for (ForgottenTaskDetector.Candidate c : fg) {
                matched.add(c.task);
                sb.append("• ").append(c.task.title).append(" — ").append(c.reason).append('\n');
            }
            return new BotReply(sb.toString().trim(), null, matched, false);
        }

        if (lower.contains("conflict") || lower.contains("collision") || lower.contains("overlap")) {
            List<Task> scheduled = new ArrayList<>();
            for (Task t : all) {
                if (t.status == Task.Status.SCHEDULED && t.dueAt > now && t.timeConfirmed) scheduled.add(t);
            }
            StringBuilder sb = new StringBuilder();
            for (Task t : scheduled) {
                CollisionDetector.Result col = CollisionDetector.detect(t, scheduled, now, zone);
                if (col.hasConflict() && !matched.contains(t)) {
                    matched.add(t);
                    sb.append("• ").append(t.title).append(" (").append(formatDue(t.dueAt, zone))
                            .append(") overlaps with ").append(col.conflicts.get(0).title).append('\n');
                }
            }
            if (matched.isEmpty()) {
                return new BotReply("No schedule conflicts detected among your upcoming tasks.", null, null, false);
            }
            return new BotReply("Schedule conflicts found:\n" + sb.toString().trim(), null, matched, false);
        }

        LocalDate today = LocalDate.now(zone);
        if (lower.contains("today")) {
            header = "Tasks due today:";
            for (Task t : all) {
                if (t.status == Task.Status.SCHEDULED && t.dueAt > 0
                        && Instant.ofEpochMilli(t.dueAt).atZone(zone).toLocalDate().equals(today)) {
                    matched.add(t);
                }
            }
        } else if (lower.contains("tomorrow")) {
            LocalDate tmr = today.plusDays(1);
            header = "Tasks due tomorrow:";
            for (Task t : all) {
                if (t.status == Task.Status.SCHEDULED && t.dueAt > 0
                        && Instant.ofEpochMilli(t.dueAt).atZone(zone).toLocalDate().equals(tmr)) {
                    matched.add(t);
                }
            }
        } else if (lower.contains("overdue")) {
            header = "Overdue tasks:";
            for (Task t : all) {
                if (t.status == Task.Status.SCHEDULED && t.dueAt > 0 && t.dueAt < now) matched.add(t);
            }
        } else if (lower.contains("review") || lower.contains("pending")) {
            header = "Tasks waiting for review:";
            for (Task t : all) {
                if (t.status == Task.Status.PENDING || t.needsReview || !t.timeConfirmed) matched.add(t);
            }
        } else if (lower.contains("recurring") || lower.contains("repeat")) {
            header = "Recurring tasks:";
            for (Task t : all) {
                if (t.status != Task.Status.DONE && t.isRecurring()) matched.add(t);
            }
        } else if (lower.contains("upcoming") || lower.contains("reminder")) {
            header = "Upcoming scheduled reminders:";
            for (Task t : all) {
                if (t.status == Task.Status.SCHEDULED && t.dueAt >= now) matched.add(t);
            }
        } else if (lower.contains("find ") || lower.contains("search ") || lower.contains("about ")) {
            String term = lower.replaceAll(".*\\b(find|search|about)\\s+", "").trim();
            header = "Matching tasks for \"" + term + "\":";
            for (Task t : all) {
                String hay = (t.title + " " + t.message + " " + t.details).toLowerCase(Locale.ROOT);
                if (!term.isEmpty() && hay.contains(term)) matched.add(t);
            }
        } else {
            int todayC = 0, overdueC = 0, upcomingC = 0, reviewC = 0, doneC = 0;
            for (Task t : all) {
                if (t.status == Task.Status.DONE) doneC++;
                else if (t.status == Task.Status.PENDING) reviewC++;
                else if (t.status == Task.Status.SCHEDULED) {
                    if (t.dueAt > 0 && t.dueAt < now) overdueC++;
                    else if (t.dueAt > 0 && Instant.ofEpochMilli(t.dueAt).atZone(zone).toLocalDate().equals(today)) todayC++;
                    else upcomingC++;
                }
            }
            return new BotReply(String.format(Locale.ENGLISH,
                    "Your current task summary:\n• Today: %d\n• Upcoming: %d\n• Overdue: %d\n• Needs Review: %d\n• Completed: %d",
                    todayC, upcomingC, overdueC, reviewC, doneC), null, null, false);
        }

        if (matched.isEmpty()) {
            return new BotReply(header + "\nNone found.", null, null, false);
        }
        StringBuilder sb = new StringBuilder(header).append('\n');
        int limit = Math.min(matched.size(), 8);
        for (int i = 0; i < limit; i++) {
            Task t = matched.get(i);
            sb.append("• ").append(t.title).append(" [").append(t.priority.name()).append("]");
            if (t.dueAt > 0) sb.append(" — ").append(formatDue(t.dueAt, zone));
            if (t.isRecurring()) sb.append(" (").append(RecurrenceEngine.describe(t)).append(")");
            sb.append('\n');
        }
        if (matched.size() > limit) sb.append("…and ").append(matched.size() - limit).append(" more.");
        return new BotReply(sb.toString().trim(), null, matched, false);
    }

    private static BotReply handleHelp(String lower) {
        if (lower.contains("privacy") || lower.contains("notification access")) {
            return new BotReply("Privacy & Notification Capture:\n• TaskCatch has no internet permission and never uploads your messages.\n• It only inspects notification previews from apps you tick in Menu → Sources.\n• OTPs, banking/UPI alerts, greetings, and duplicates are automatically ignored.\n• Nothing is scheduled without your explicit approval.",
                    null, null, false);
        }
        if (lower.contains("sound")) {
            return new BotReply("Notification Sounds:\nOpen Menu → Settings to choose separate pleasant chimes for Approval Requests and Scheduled Reminders, preview them, mute either type, or toggle vibration.",
                    null, null, false);
        }
        if (lower.contains("recurring") || lower.contains("repeat")) {
            return new BotReply("Recurring Tasks:\nYou can say e.g. \"CodeChef practice every Wednesday at 7pm\" or configure Daily, Weekdays, Weekly, Monthly, or Custom intervals when editing a task. Completing an occurrence automatically schedules the next one.",
                    null, null, false);
        }
        if (lower.contains("collision") || lower.contains("conflict")) {
            return new BotReply("Collision Detector:\nWhenever you create, edit, or reschedule a task, TaskCatch checks for overlapping scheduled times and suggests open time slots on the same day.",
                    null, null, false);
        }
        if (lower.contains("forgotten")) {
            return new BotReply("Forgotten Task Detector:\nTaskCatch monitors pending requests and overdue tasks (e.g. requests older than 2 days) and surfaces them in the Forgotten dashboard section with Complete, Reschedule, Snooze, and Dismiss actions.",
                    null, null, false);
        }
        return new BotReply("Here is what I can help you with:\n• Create tasks: \"Remind me to submit assignment tomorrow 5pm\" or \"CodeChef every Wednesday 7pm\"\n• Find reminders: \"What tasks do I have today?\", \"Show overdue\", \"Any conflicts?\", \"Show forgotten tasks\"\n• Manage tasks: \"Complete <task>\", \"Reschedule <task> to Friday 4pm\", \"Snooze <task>\"\n• App help: Ask about privacy, sounds, recurrence, or notification access.",
                null, null, false);
    }

    private static Task findBestActiveMatch(List<Task> all, String query) {
        String q = query.toLowerCase(Locale.ROOT).trim();
        if (q.isEmpty()) return null;
        Task contains = null;
        for (Task t : all) {
            if (t.status == Task.Status.DONE || t.status == Task.Status.REJECTED) continue;
            String title = t.title.toLowerCase(Locale.ROOT);
            if (title.equals(q)) return t;
            if (contains == null && title.contains(q)) contains = t;
        }
        return contains;
    }

    private static String formatDue(long millis, ZoneId zone) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone).format(SHORT_DT);
    }

    private static String formatDate(long millis, ZoneId zone) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone).format(SHORT_DATE);
    }
}
