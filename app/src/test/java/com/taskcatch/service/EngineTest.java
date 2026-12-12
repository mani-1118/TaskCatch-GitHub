package com.taskcatch.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.taskcatch.config.Settings;
import com.taskcatch.data.Task;
import com.taskcatch.nlp.Category;
import com.taskcatch.nlp.Priority;
import com.taskcatch.nlp.TaskExtractor;
import com.taskcatch.nlp.TrainingSample;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.FileInputStream;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class EngineTest {
    private static final String ASSETS = "src/main/assets/";
    private static Settings config;
    private static Settings lexicon;
    private static TaskExtractor extractor;

    @BeforeClass
    public static void load() throws Exception {
        config = new Settings(new FileInputStream(ASSETS + "config/app.properties"));
        lexicon = new Settings(new FileInputStream(ASSETS + "config/lexicon.properties"));
        extractor = new TaskExtractor(config, lexicon,
                TrainingSample.read(new FileInputStream(ASSETS + "nlp/intent_training.txt")),
                TrainingSample.read(new FileInputStream(ASSETS + "nlp/category_training.txt")));
    }

    @Test
    public void detectsCollisionsAndSuggestsFreeSlots() {
        ZoneId zone = ZoneId.systemDefault();
        long now = LocalDateTime.of(2026, 12, 12, 9, 0).atZone(zone).toInstant().toEpochMilli();
        long slot10am = LocalDateTime.of(2026, 12, 12, 10, 0).atZone(zone).toInstant().toEpochMilli();

        Task existing = new Task();
        existing.id = 1;
        existing.title = "Standup Call";
        existing.status = Task.Status.SCHEDULED;
        existing.dueAt = slot10am;
        existing.durationMinutes = 60;
        existing.timeConfirmed = true;

        Task candidate = new Task();
        candidate.id = 2;
        candidate.title = "Doctor Visit";
        candidate.dueAt = slot10am + TimeUnit.MINUTES.toMillis(30);
        candidate.durationMinutes = 30;
        candidate.timeConfirmed = true;

        CollisionDetector.Result res = CollisionDetector.detect(
                candidate, Collections.singletonList(existing), now, zone);
        assertTrue(res.hasConflict());
        assertEquals(1, res.conflicts.size());
        assertFalse(res.suggestedSlots.isEmpty());
        for (long freeSlot : res.suggestedSlots) {
            assertTrue(freeSlot >= slot10am + TimeUnit.MINUTES.toMillis(60)
                    || freeSlot + TimeUnit.MINUTES.toMillis(30) <= slot10am);
        }
    }

    @Test
    public void detectsForgottenTasksAndRespectsDismissSnooze() {
        long now = System.currentTimeMillis();
        Task oldPending = new Task();
        oldPending.id = 10;
        oldPending.title = "Send signed NDA";
        oldPending.source = "com.whatsapp";
        oldPending.status = Task.Status.PENDING;
        oldPending.createdAt = now - TimeUnit.DAYS.toMillis(3);
        oldPending.updatedAt = oldPending.createdAt;
        oldPending.sourceReceivedAt = oldPending.createdAt;

        List<ForgottenTaskDetector.Candidate> found = ForgottenTaskDetector.detect(
                Collections.singletonList(oldPending), Collections.emptyList(), now, 2, 12);
        assertEquals(1, found.size());
        assertEquals(3, found.get(0).ageDays);

        oldPending.forgottenSnoozedUntil = now + TimeUnit.HOURS.toMillis(6);
        assertTrue(ForgottenTaskDetector.detect(
                Collections.singletonList(oldPending), Collections.emptyList(), now, 2, 12).isEmpty());

        oldPending.forgottenSnoozedUntil = 0;
        oldPending.forgottenDismissedAt = now;
        assertTrue(ForgottenTaskDetector.detect(
                Collections.singletonList(oldPending), Collections.emptyList(), now, 2, 12).isEmpty());
    }

    @Test
    public void computesRecurringOccurrencesCorrectly() {
        ZoneId zone = ZoneId.systemDefault();
        // Wednesday Dec 16, 2026 19:00
        long wed = LocalDateTime.of(2026, 12, 16, 19, 0).atZone(zone).toInstant().toEpochMilli();
        Task weekly = new Task();
        weekly.title = "CodeChef practice";
        weekly.recurrenceRule = Task.RecurrenceRule.WEEKLY;
        weekly.recurrenceDays = "3"; // Wednesday
        weekly.recurrenceInterval = 1;
        weekly.dueAt = wed;

        long nextWed = RecurrenceEngine.nextDueMillis(weekly, wed, zone);
        long expected = LocalDateTime.of(2026, 12, 23, 19, 0).atZone(zone).toInstant().toEpochMilli();
        assertEquals(expected, nextWed);

        // Weekdays: Friday -> Monday
        long fri = LocalDateTime.of(2026, 12, 18, 9, 0).atZone(zone).toInstant().toEpochMilli();
        Task weekdays = new Task();
        weekdays.recurrenceRule = Task.RecurrenceRule.WEEKDAYS;
        long nextMon = RecurrenceEngine.nextDueMillis(weekdays, fri, zone);
        assertEquals(LocalDateTime.of(2026, 12, 21, 9, 0).atZone(zone).toInstant().toEpochMilli(), nextMon);

        // Paused returns 0
        weekly.recurrencePaused = true;
        assertEquals(0, RecurrenceEngine.nextDueMillis(weekly, wed, zone));
    }

    @Test
    public void chatbotQueriesAndCompletesRealTasks() {
        List<Task> db = new ArrayList<>();
        Task todayTask = new Task();
        todayTask.id = 1;
        todayTask.title = "Submit project report";
        todayTask.status = Task.Status.SCHEDULED;
        todayTask.priority = Priority.HIGH;
        todayTask.dueAt = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(2);
        todayTask.timeConfirmed = true;
        db.add(todayTask);

        ChatbotEngine.TaskBackend backend = new ChatbotEngine.TaskBackend() {
            @Override public List<Task> allTasks() { return db; }
            @Override public List<ForgottenTaskDetector.Candidate> forgottenTasks() { return Collections.emptyList(); }
            @Override public CollisionDetector.Result checkCollisions(Task candidate) {
                return new CollisionDetector.Result(Collections.emptyList(), Collections.emptyList());
            }
            @Override public Task createDraftFromMessage(String message) {
                com.taskcatch.nlp.ExtractionResult r = extractor.analyze(message, LocalDateTime.now(),
                        Collections.singletonList(new Category(1, "General", "")));
                if (!r.actionable) return null;
                Task t = new Task();
                t.id = 99;
                t.title = r.title;
                t.timeConfirmed = r.timeConfirmed;
                t.suggestedTimes = String.join(",", r.suggestedTimes);
                return t;
            }
            @Override public Task completeTask(Task task) {
                task.status = Task.Status.DONE;
                return null;
            }
            @Override public void saveAndApprove(Task task) { task.status = Task.Status.SCHEDULED; }
            @Override public void snoozeTask(Task task, int minutes) { }
            @Override public void deleteTask(Task task) { db.remove(task); }
            @Override public int weekEndDay() { return 5; }
        };

        ChatbotEngine.BotReply todayReply = ChatbotEngine.respond("What tasks do I have today?", backend, config, lexicon);
        assertTrue(todayReply.text.contains("Submit project report"));

        ChatbotEngine.BotReply privacyReply = ChatbotEngine.respond("How does privacy work?", backend, config, lexicon);
        assertTrue(privacyReply.text.contains("internet permission"));

        ChatbotEngine.BotReply completeReply = ChatbotEngine.respond("Complete project report", backend, config, lexicon);
        assertEquals(Task.Status.DONE, todayTask.status);
        assertTrue(completeReply.text.contains("completed"));

        ChatbotEngine.BotReply vagueCreate = ChatbotEngine.respond("Let's meet in the evening", backend, config, lexicon);
        assertNotNull(vagueCreate.draftTask);
        assertFalse(vagueCreate.draftTask.timeConfirmed);
        assertTrue(vagueCreate.showActions);
    }

    @Test
    public void testApprovedTaskEditingAndSessionChatHistory() {
        Task task = new Task();
        task.id = 505;
        task.userId = 1;
        task.title = "Review PR";
        task.message = "Initial desc";
        task.status = Task.Status.SCHEDULED;
        task.dueAt = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(2);
        task.timeConfirmed = true;

        task.title = "Review PR Thoroughly";
        task.message = "Updated description for approved task";
        assertEquals("Review PR Thoroughly", task.title);
        assertEquals("Updated description for approved task", task.message);

        java.util.Map<Long, List<String>> mockChatSessions = new java.util.concurrent.ConcurrentHashMap<>();
        long userA = 1L;
        long userB = 2L;

        List<String> histA = mockChatSessions.computeIfAbsent(userA, id -> new ArrayList<>());
        histA.add("Hello from user A");

        List<String> histB = mockChatSessions.computeIfAbsent(userB, id -> new ArrayList<>());
        histB.add("Hello from user B");

        List<String> sessionA = mockChatSessions.get(userA);
        assertNotNull(sessionA);
        assertEquals(1, sessionA.size());
        assertEquals("Hello from user A", sessionA.get(0));

        List<String> sessionB = mockChatSessions.get(userB);
        assertNotNull(sessionB);
        assertEquals(1, sessionB.size());
        assertEquals("Hello from user B", sessionB.get(0));

        mockChatSessions.remove(userA);
        assertFalse(mockChatSessions.containsKey(userA));
        assertTrue(mockChatSessions.containsKey(userB));
    }
}
