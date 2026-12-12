package com.taskcatch.nlp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.taskcatch.config.Settings;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.FileInputStream;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

public class NlpTest {
    private static final String ASSETS = "src/main/assets/";
    /** A Saturday. */
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 12, 11, 0);
    private static TaskExtractor extractor;
    private static DateTimeExtractor dates;
    private static List<Category> categories;

    @BeforeClass
    public static void load() throws Exception {
        Settings config = new Settings(new FileInputStream(ASSETS + "config/app.properties"));
        Settings lexicon = new Settings(new FileInputStream(ASSETS + "config/lexicon.properties"));
        dates = new DateTimeExtractor(config, lexicon);
        extractor = new TaskExtractor(config, lexicon,
                TrainingSample.read(new FileInputStream(ASSETS + "nlp/intent_training.txt")),
                TrainingSample.read(new FileInputStream(ASSETS + "nlp/category_training.txt")));
        categories = Arrays.asList(new Category(1, "General", ""),
                new Category(2, "Finance", "bill,pay,fee"), new Category(3, "Study", "assignment,exam"));
    }

    private static void due(String text, String expected) {
        LocalDateTime actual = dates.extract(text, NOW).due;
        assertEquals(text, expected == null ? null : LocalDateTime.parse(expected), actual);
    }

    @Test
    public void relativeDates() {
        due("call me tomorrow at 5pm", "2026-12-13T17:00");
        due("day after tomorrow morning", "2026-12-14T09:00");
        due("in 20 minutes", "2026-12-12T11:20");
        due("in two hours", "2026-12-12T13:00");
        due("within 3 days", "2026-12-15T09:00");
        due("tonight", "2026-12-12T21:00");
        due("8 in the evening", "2026-12-12T20:00");
        due("next week", "2026-12-19T09:00");
        due("by end of month", "2026-12-31T09:00");
        due("submit by EOD", "2026-12-12T18:00");
    }

    @Test
    public void weekdaysAndCalendarDates() {
        due("on Friday at 10:30", "2026-12-18T10:30");
        due("next Tue 4 pm", "2026-12-15T16:00");
        due("15th January 2027", "2027-01-15T09:00");
        due("March 3", "2027-03-03T09:00");
        due("on the 20th at noon", "2026-12-20T12:00");
        due("meeting on 05/01", "2027-01-05T09:00");
        due("2026-12-30 14:00", "2026-12-30T14:00");
        due("class 3-4pm", "2026-12-12T15:00");
        due("moved from Monday to Wednesday", "2026-12-16T09:00");
    }

    @Test
    public void ordinaryNumbersAreNotDates() {
        due("I scored 45 marks", null);
        due("Call 9876543210", null);
        due("Version 2.5 is out", null);
        due("We met last Friday", null);
        due("Good morning", null);
        due("31/02", null);
    }

    @Test
    public void detectsTaskAndFillsFields() {
        ExtractionResult r = extractor.analyze("Please pay the hostel fee by Monday, it's urgent",
                NOW, categories);
        assertTrue(r.actionable);
        assertEquals(LocalDateTime.of(2026, 12, 14, 9, 0), r.due);
        assertEquals(Priority.HIGH, r.priority);
        assertEquals("Finance", r.category.name);
        assertTrue(r.title, r.title.startsWith("Pay the hostel fee"));
    }

    @Test
    public void ignoresNoise() {
        assertFalse(extractor.analyze("Your OTP is 119922. Do not share.", NOW, categories).actionable);
        assertFalse(extractor.analyze("Flat discount! Shop now, ends tonight", NOW, categories).actionable);
        assertFalse(extractor.analyze("No need to send the file tomorrow", NOW, categories).actionable);
        assertFalse(extractor.analyze("", NOW, categories).actionable);
        assertNull(extractor.analyze("Please call Ravi", NOW, categories).due);
    }

    @Test
    public void newCategoryWorksWithoutCodeChanges() {
        List<Category> custom = Arrays.asList(new Category(1, "General", ""),
                new Category(9, "Cricket", "nets,practice match"));
        assertEquals("Cricket", extractor.analyze("Come to the nets at 6", NOW, custom).category.name);
    }
}
