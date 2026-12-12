package com.taskcatch.nlp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.taskcatch.config.Settings;
import com.taskcatch.data.Task;
import com.taskcatch.service.ChatbotEngine;
import com.taskcatch.service.CollisionDetector;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.FileInputStream;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

public class MultilingualAndSmartNlpTest {
    private static final String ASSETS = "src/main/assets/";
    // Saturday, Dec 12, 2026 at 11:00
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 12, 11, 0);
    private static Settings config;
    private static Settings lexicon;
    private static TaskExtractor extractor;
    private static DateTimeExtractor dates;
    private static List<Category> categories;

    @BeforeClass
    public static void setup() throws Exception {
        config = new Settings(new FileInputStream(ASSETS + "config/app.properties"));
        lexicon = new Settings(new FileInputStream(ASSETS + "config/lexicon.properties"));
        dates = new DateTimeExtractor(config, lexicon);
        extractor = new TaskExtractor(config, lexicon,
                TrainingSample.read(new FileInputStream(ASSETS + "nlp/intent_training.txt")),
                TrainingSample.read(new FileInputStream(ASSETS + "nlp/category_training.txt")));
        categories = Arrays.asList(
                new Category(1, "General", ""),
                new Category(2, "Finance", "bill,pay,fee,ఫీజు"),
                new Category(3, "Study", "assignment,exam,codechef,practice"),
                new Category(4, "Meeting", "meet,call,zoom"));
    }

    @Test
    public void vagueTimeOffersSuggestionsAndIsUnconfirmed() {
        ExtractionResult r = extractor.analyze("Let's meet in the evening", NOW, categories);
        assertTrue(r.actionable);
        assertFalse(r.timeConfirmed);
        assertTrue(r.needsReview);
        assertTrue(r.suggestedTimes.contains("16:00"));
        assertTrue(r.suggestedTimes.contains("17:00"));
        assertTrue(r.suggestedTimes.contains("18:00"));

        ExtractionResult morning = extractor.analyze("Call me tomorrow morning", NOW, categories);
        assertTrue(morning.actionable);
        assertFalse(morning.timeConfirmed);
        assertTrue(morning.suggestedTimes.contains("09:00"));
    }

    @Test
    public void smartDatesAndWeekEndingConvention() {
        // Saturday Dec 12 -> end of week with Friday(5) convention = Dec 18; Sunday(7) convention = Dec 13
        DateTimeExtractor.Result fridayEnd = dates.extract("Submit by end of this week", NOW, 5);
        assertEquals(LocalDateTime.of(2026, 12, 18, 9, 0), fridayEnd.due);
        assertTrue(fridayEnd.dateAmbiguous);

        DateTimeExtractor.Result sundayEnd = dates.extract("Submit by end of this week", NOW, 7);
        assertEquals(LocalDateTime.of(2026, 12, 13, 9, 0), sundayEnd.due);

        DateTimeExtractor.Result inThree = dates.extract("Report due in three days", NOW);
        assertEquals(LocalDateTime.of(2026, 12, 15, 9, 0), inThree.due);

        DateTimeExtractor.Result range = dates.extract("Sync 10:30 to 11:30 am tomorrow", NOW);
        assertTrue(range.timeConfirmed);
        assertEquals(60, range.durationMinutes);
    }

    @Test
    public void detectsRecurrenceInText() {
        ExtractionResult r = extractor.analyze("CodeChef practice every Wednesday at 7pm", NOW, categories);
        assertTrue(r.actionable);
        assertEquals("WEEKLY", r.recurrenceRule);
        assertEquals("3", r.recurrenceDays);
        assertTrue(r.timeConfirmed);
    }

    @Test
    public void supportsMultilingualNativeAndRomanizedTasks() {
        // Hindi native + Romanized
        ExtractionResult hiNative = extractor.analyze("कल सुबह 10 बजे तक रिपोर्ट भेज दो", NOW, categories);
        assertTrue(hiNative.actionable);
        assertTrue(hiNative.detectedLanguage.contains("Hindi"));
        assertNotNull(hiNative.due);
        assertEquals(10, hiNative.due.getHour());

        ExtractionResult hiRoman = extractor.analyze("Kal shaam ko assignment bhej dena", NOW, categories);
        assertTrue(hiRoman.actionable);
        assertFalse(hiRoman.timeConfirmed);

        // Telugu native + Romanized
        ExtractionResult teNative = extractor.analyze("రేపు సాయంత్రం ఫీజు కట్టాలి", NOW, categories);
        assertTrue(teNative.actionable);
        assertTrue(teNative.detectedLanguage.contains("Telugu"));
        assertNotNull(teNative.due);

        ExtractionResult teRoman = extractor.analyze("Repu morning assignment submit cheyali", NOW, categories);
        assertTrue(teRoman.actionable);

        // Tamil, Kannada, Malayalam, Bengali, Marathi
        assertTrue(extractor.analyze("நாளை காலை அறிக்கை அனுப்புங்கள்", NOW, categories).actionable);
        assertTrue(extractor.analyze("ನಾಳೆ ಬೆಳಿಗ್ಗೆ ಬಿಲ್ ಕಟ್ಟಿ", NOW, categories).actionable);
        assertTrue(extractor.analyze("നാളെ രാവിലെ ഫീസ് അടയ്ക്കണം", NOW, categories).actionable);
        assertTrue(extractor.analyze("কালকে সকালে ফর্মটা জমা দাও", NOW, categories).actionable);
        assertTrue(extractor.analyze("उद्या सकाळी अहवाल पाठवा", NOW, categories).actionable);
    }

    @Test
    public void filtersPrivacySensitiveNoiseBankingGreetingsAndReactions() {
        assertFalse(extractor.analyze("Rs 2,500.00 debited from A/c XX4321 via UPI Ref 123456", NOW, categories).actionable);
        assertFalse(extractor.analyze("INR 15000 credited to your account. Avl Bal Rs 45000", NOW, categories).actionable);
        assertFalse(extractor.analyze("Liked a message", NOW, categories).actionable);
        assertFalse(extractor.analyze("👍🎉", NOW, categories).actionable);
        assertFalse(extractor.analyze("Shubh prabhat! Have a great day", NOW, categories).actionable);
    }

    @Test
    public void dynamicPriorityExplainsEscalation() {
        LocalDateTime soon = NOW.plusHours(3);
        PriorityEngine.Evaluation critical = PriorityEngine.evaluate(
                "Urgent! Mandatory server fix or else penalty", NOW, soon, NOW.minusDays(4), config, null, null);
        assertEquals(Priority.CRITICAL, critical.priority);
        assertTrue(critical.reason.contains("hour") || critical.reason.contains("Overdue"));
    }

    @Test
    public void falsePositivesAreIgnored() {
        assertFalse(extractor.analyze("Tomorrow is a public holiday", NOW, categories).actionable);
        assertFalse(extractor.analyze("What are you doing tomorrow?", NOW, categories).actionable);
        assertFalse(extractor.analyze("Good morning everyone", NOW, categories).actionable);
        assertFalse(extractor.analyze("How is the weather today?", NOW, categories).actionable);
        assertFalse(extractor.analyze("The sky is blue", NOW, categories).actionable);
    }

    @Test
    public void multilingualAbbreviationsAndShortcuts() {
        ExtractionResult r = extractor.analyze("Meeting at hyd tomorrow 4pm", NOW, categories);
        assertTrue(r.actionable);
        assertTrue(r.entities.contains("Place: Hyderabad"));

        ExtractionResult idkRes = extractor.analyze("idk", NOW, categories);
        assertFalse(idkRes.actionable);
    }

    @Test
    public void professionalChatbotAssistantResponses() {
        ChatbotEngine.TaskBackend dummyBackend = new ChatbotEngine.TaskBackend() {
            @Override public java.util.List<Task> allTasks() { return java.util.Collections.emptyList(); }
            @Override public java.util.List<com.taskcatch.service.ForgottenTaskDetector.Candidate> forgottenTasks() { return java.util.Collections.emptyList(); }
            @Override public CollisionDetector.Result checkCollisions(Task candidate) { return null; }
            @Override public Task createDraftFromMessage(String message) { return null; }
            @Override public Task completeTask(Task task) { return null; }
            @Override public void saveAndApprove(Task task) {}
            @Override public void snoozeTask(Task task, int minutes) {}
            @Override public void deleteTask(Task task) {}
            @Override public int weekEndDay() { return 5; }
        };

        ChatbotEngine.BotReply greeting = ChatbotEngine.respond("Hello", dummyBackend, config, lexicon);
        assertTrue(greeting.text.contains("Hello! I'm your TaskCatch assistant"));

        ChatbotEngine.BotReply trivia = ChatbotEngine.respond("What is the capital of France?", dummyBackend, config, lexicon);
        assertTrue(trivia.text.contains("don't answer general knowledge questions"));

        ChatbotEngine.BotReply normalChat = ChatbotEngine.respond("How are you?", dummyBackend, config, lexicon);
        assertTrue(normalChat.text.contains("Hello! I'm your TaskCatch assistant"));
    }
}
