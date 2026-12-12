package com.taskcatch;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.taskcatch.auth.AuthService;
import com.taskcatch.calendar.CalendarSync;
import com.taskcatch.config.Settings;
import com.taskcatch.data.Database;
import com.taskcatch.data.Task;
import com.taskcatch.data.TaskRepository;
import com.taskcatch.data.UserData;
import com.taskcatch.nlp.TaskExtractor;
import com.taskcatch.nlp.TrainingSample;
import com.taskcatch.reminder.ReminderScheduler;
import com.taskcatch.service.TaskService;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Creates the shared objects once; every screen and service gets them from here. */
public class TaskCatchApp extends Application {
    public static final class ChatEntry {
        public final boolean fromUser;
        public String text;
        public Task draftTask;
        public List<Task> referencedTasks;
        public boolean showActions;

        public ChatEntry(boolean fromUser, String text, Task draftTask,
                         List<Task> referencedTasks, boolean showActions) {
            this.fromUser = fromUser;
            this.text = text;
            this.draftTask = draftTask;
            this.referencedTasks = referencedTasks;
            this.showActions = showActions;
        }
    }

    public Settings config;
    public TaskRepository tasks;
    public UserData userData;
    public AuthService auth;
    public ReminderScheduler reminders;
    public CalendarSync calendar;
    public TaskService taskService;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private TaskExtractor extractor;
    private volatile long extractorUser = -1;
    private final java.util.Map<Long, List<ChatEntry>> chatHistories = new java.util.concurrent.ConcurrentHashMap<>();

    public List<ChatEntry> getChatHistory(long userId) {
        synchronized (chatHistories) {
            return chatHistories.computeIfAbsent(userId, id -> new ArrayList<>());
        }
    }

    public void clearChatHistory(long userId) {
        synchronized (chatHistories) {
            chatHistories.remove(userId);
        }
    }

    public void clearAllChatHistories() {
        synchronized (chatHistories) {
            chatHistories.clear();
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        config = settings("config/app.properties");
        Database database = new Database(this);
        tasks = new TaskRepository(database);
        userData = new UserData(database);
        auth = new AuthService(this, database, config);
        reminders = new ReminderScheduler(this);
        calendar = new CalendarSync(this);
        taskService = new TaskService(this);
    }

    private Settings settings(String asset) {
        try (InputStream in = getAssets().open(asset)) {
            return new Settings(in);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + asset, e);
        }
    }

    private List<TrainingSample> samples(String asset) throws IOException {
        try (InputStream in = getAssets().open(asset)) {
            return TrainingSample.read(in);
        }
    }

    /** name/keyword pairs given to every new account. */
    public List<String[]> defaultCategories() {
        List<String[]> out = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                getAssets().open("config/categories.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("#") && line.contains("|")) out.add(line.split("\\|", -1));
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read default categories", e);
        }
        return out;
    }

    /** The NLP engine for a user. Trains on first use, so call it off the main thread. */
    public synchronized TaskExtractor extractor(long userId) {
        if (extractor == null || extractorUser != userId) {
            // Set first, so a correction made while training triggers another rebuild.
            extractorUser = userId;
            try {
                List<TrainingSample> intents = samples("nlp/intent_training.txt");
                List<TrainingSample> categories = samples("nlp/category_training.txt");
                userData.addFeedback(userId, intents, categories);
                extractor = new TaskExtractor(config, settings("config/lexicon.properties"),
                        intents, categories);
            } catch (IOException e) {
                throw new IllegalStateException("Cannot load NLP training data", e);
            }
        }
        return extractor;
    }

    /** Forces retraining after the user has corrected something. */
    public void retrain() { extractorUser = -1; }

    /** Runs work in the background and hands the result (or null on failure) to the main thread. */
    public <T> void run(Callable<T> work, Consumer<T> done) {
        worker.execute(() -> {
            T value = null;
            try {
                value = work.call();
            } catch (Exception e) {
                Log.e("TaskCatch", "Background work failed", e);
            }
            T result = value;
            if (done != null) main.post(() -> done.accept(result));
        });
    }
}
