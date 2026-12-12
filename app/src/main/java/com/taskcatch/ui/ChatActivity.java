package com.taskcatch.ui;

import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.taskcatch.R;
import com.taskcatch.TaskCatchApp;
import com.taskcatch.config.Settings;
import com.taskcatch.data.Task;
import com.taskcatch.reminder.ApprovalNotifier;
import com.taskcatch.service.ChatbotEngine;
import com.taskcatch.service.CollisionDetector;
import com.taskcatch.service.ForgottenTaskDetector;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

/** Interactive offline TaskCatch Assistant screen. */
public class ChatActivity extends BaseActivity {
    private static final String[] QUICK_PROMPTS = {
            "What tasks do I have today?",
            "Show overdue tasks",
            "Any schedule conflicts?",
            "Show forgotten tasks",
            "How does privacy work?"
    };

    private List<TaskCatchApp.ChatEntry> entries;
    private final ChatAdapter adapter = new ChatAdapter();
    private Settings lexicon;

    @Override
    protected void onReady(Bundle state) {
        setContentView(R.layout.activity_chat);
        try (InputStream in = getAssets().open("config/lexicon.properties")) {
            lexicon = new Settings(in);
        } catch (IOException e) {
            lexicon = app.config;
        }

        // Populate the adapter's backing data before attaching it: ListView may query
        // getCount() synchronously from setAdapter().
        entries = app.getChatHistory(userId);
        if (entries.isEmpty()) {
            entries.add(new TaskCatchApp.ChatEntry(false,
                    "Hi " + app.auth.displayName(userId)
                            + "! Ask me about today's tasks, reminders, conflicts, forgotten items, or type any task/message to schedule.",
                    null, null, false));
        }

        ListView list = findViewById(R.id.chat_list);
        if (list != null) {
            list.setAdapter(adapter);
        }

        LinearLayout chips = findViewById(R.id.prompt_chips);
        if (chips != null) {
            int pad = (int) (8 * getResources().getDisplayMetrics().density);
            for (String prompt : QUICK_PROMPTS) {
                Button b = new Button(this);
                b.setText(prompt);
                b.setAllCaps(false);
                b.setTextSize(12f);
                b.setBackgroundResource(R.drawable.bg_chip);
                b.setTextColor(getColor(R.color.on_surface));
                b.setMinHeight(0);
                b.setMinimumHeight(0);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMarginEnd(pad);
                b.setLayoutParams(lp);
                b.setOnClickListener(v -> submit(prompt));
                chips.addView(b);
            }
        }

        click(R.id.send_btn, v -> {
            EditText input = findViewById(R.id.chat_input);
            if (input == null) return;
            String text = input.getText().toString().trim();
            if (text.isEmpty()) return;
            input.setText("");
            submit(text);
        });
    }

    private void submit(String userText) {
        entries.add(new TaskCatchApp.ChatEntry(true, userText, null, null, false));
        adapter.notifyDataSetChanged();

        ChatbotEngine.TaskBackend backend = new ChatbotEngine.TaskBackend() {
            @Override public List<Task> allTasks() { return app.tasks.allForUser(userId); }
            @Override public List<ForgottenTaskDetector.Candidate> forgottenTasks() {
                return app.taskService.detectForgotten(userId);
            }
            @Override public CollisionDetector.Result checkCollisions(Task candidate) {
                return app.taskService.checkCollisions(userId, candidate);
            }
            @Override public Task createDraftFromMessage(String message) {
                return app.taskService.capture(userId, "", message, System.currentTimeMillis(), false);
            }
            @Override public Task completeTask(Task task) { return app.taskService.complete(task); }
            @Override public void saveAndApprove(Task task) { app.taskService.approve(task); }
            @Override public void snoozeTask(Task task, int minutes) { app.reminders.snooze(task.id, minutes); }
            @Override public void deleteTask(Task task) { app.taskService.delete(task); }
            @Override public int weekEndDay() { return app.taskService.weekEndDay(userId); }
        };

        app.run(() -> ChatbotEngine.respond(userText, backend, app.config, lexicon), reply -> {
            if (isFinishing() || reply == null) return;
            entries.add(new TaskCatchApp.ChatEntry(false, reply.text, reply.draftTask,
                    reply.referencedTasks, reply.showActions));
            adapter.notifyDataSetChanged();
            ListView list = findViewById(R.id.chat_list);
            if (list != null && !entries.isEmpty()) {
                list.setSelection(entries.size() - 1);
            }
        });
    }

    private void confirmSuggestedTime(TaskCatchApp.ChatEntry entry, String hhmm) {
        Task task = entry.draftTask;
        if (task == null) return;
        String[] parts = hhmm.split(":");
        LocalTime picked = LocalTime.of(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
        ZoneId zone = ZoneId.systemDefault();
        LocalDate date = task.dueAt > 0
                ? Instant.ofEpochMilli(task.dueAt).atZone(zone).toLocalDate()
                : LocalDate.now(zone);
        long dueAt = date.atTime(picked).atZone(zone).toInstant().toEpochMilli();
        if (dueAt <= System.currentTimeMillis()) {
            toast(R.string.error_past);
            startActivity(TaskEditActivity.intent(this, task.id));
            return;
        }
        task.dueAt = dueAt;
        task.timeConfirmed = true;
        task.needsReview = false;
        CollisionDetector.Result col = app.taskService.checkCollisions(userId, task);
        if (col.hasConflict()) {
            app.tasks.save(task);
            startActivity(TaskEditActivity.intent(this, task.id));
            return;
        }
        app.taskService.approve(task);
        entry.showActions = false;
        entry.text += "\n✓ Confirmed for " + ApprovalNotifier.formatHhmm(hhmm) + " and scheduled.";
        adapter.notifyDataSetChanged();
    }

    private final class ChatAdapter extends BaseAdapter {
        @Override public int getCount() { return entries.size(); }
        @Override public Object getItem(int position) { return entries.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View reused, ViewGroup parent) {
            View row = reused != null ? reused
                    : getLayoutInflater().inflate(R.layout.item_chat, parent, false);
            TaskCatchApp.ChatEntry entry = entries.get(position);

            LinearLayout bubble = row.findViewById(R.id.bubble);
            TextView msg = row.findViewById(R.id.message_text);
            LinearLayout actions = row.findViewById(R.id.action_row);

            if (bubble != null) {
                ViewGroup.LayoutParams baseLp = bubble.getLayoutParams();
                LinearLayout.LayoutParams lp;
                if (baseLp instanceof LinearLayout.LayoutParams) {
                    lp = (LinearLayout.LayoutParams) baseLp;
                } else {
                    lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                }
                int margin = (int) (40 * getResources().getDisplayMetrics().density);
                if (entry.fromUser) {
                    bubble.setBackgroundResource(R.drawable.bg_chat_user);
                    if (msg != null) msg.setTextColor(Color.WHITE);
                    lp.gravity = Gravity.END;
                    lp.setMargins(margin, 0, 0, 0);
                } else {
                    bubble.setBackgroundResource(R.drawable.bg_chat_bot);
                    if (msg != null) msg.setTextColor(getColor(R.color.on_surface));
                    lp.gravity = Gravity.START;
                    lp.setMargins(0, 0, margin, 0);
                }
                bubble.setLayoutParams(lp);
            }
            if (msg != null) {
                msg.setText(entry.text);
            }

            if (actions != null) {
                actions.removeAllViews();
                if (!entry.fromUser && entry.showActions && entry.draftTask != null) {
                    actions.setVisibility(View.VISIBLE);
                    Task task = entry.draftTask;
                    if (!task.timeConfirmed && !task.suggestedTimes.isEmpty()) {
                        for (String raw : task.suggestedTimes.split(",")) {
                            String hhmm = raw.trim();
                            if (hhmm.isEmpty()) continue;
                            addActionChip(actions, ApprovalNotifier.formatHhmm(hhmm), true,
                                    v -> confirmSuggestedTime(entry, hhmm));
                        }
                    } else {
                        addActionChip(actions, getString(R.string.approve), true, v -> {
                            if (task.dueAt > 0 && task.dueAt <= System.currentTimeMillis()) {
                                startActivity(TaskEditActivity.intent(ChatActivity.this, task.id));
                                return;
                            }
                            app.taskService.approve(task);
                            entry.showActions = false;
                            entry.text += "\n✓ Approved and scheduled.";
                            adapter.notifyDataSetChanged();
                        });
                    }
                    addActionChip(actions, getString(R.string.action_edit), false,
                            v -> startActivity(TaskEditActivity.intent(ChatActivity.this, task.id)));
                    addActionChip(actions, getString(R.string.reject), false, v -> {
                        app.taskService.reject(task);
                        entry.showActions = false;
                        entry.text += "\n✕ Rejected.";
                        adapter.notifyDataSetChanged();
                    });
                } else if (!entry.fromUser && entry.referencedTasks != null && entry.referencedTasks.size() == 1) {
                    actions.setVisibility(View.VISIBLE);
                    Task ref = entry.referencedTasks.get(0);
                    addActionChip(actions, getString(R.string.action_open_task), false,
                            v -> startActivity(TaskEditActivity.intent(ChatActivity.this, ref.id)));
                } else {
                    actions.setVisibility(View.GONE);
                }
            }
            return row;
        }

        private void addActionChip(LinearLayout parent, String label, boolean primary,
                                   View.OnClickListener click) {
            Button b = new Button(ChatActivity.this);
            b.setText(label);
            b.setAllCaps(false);
            b.setTextSize(12f);
            b.setBackgroundResource(primary ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
            b.setTextColor(primary ? Color.WHITE : getColor(R.color.primary));
            b.setMinHeight(0);
            b.setMinimumHeight(0);
            int pad = (int) (6 * getResources().getDisplayMetrics().density);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(pad);
            b.setLayoutParams(lp);
            b.setOnClickListener(click);
            parent.addView(b);
        }
    }
}
