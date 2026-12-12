package com.taskcatch.ui;

import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import com.taskcatch.R;
import com.taskcatch.data.Task;
import com.taskcatch.nlp.Category;
import com.taskcatch.nlp.Priority;
import com.taskcatch.nlp.PriorityEngine;
import com.taskcatch.reminder.ApprovalNotifier;
import com.taskcatch.service.CollisionDetector;
import com.taskcatch.service.TaskService;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** View, edit, confirm vague times, resolve collisions, configure recurrence and advance reminders. */
public class TaskEditActivity extends BaseActivity {
    private static final String ID = "task_id";
    private static final String[] DAY_LABELS = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};

    private Task task;
    private List<Category> categories;
    private List<Integer> leads;
    private final Set<Integer> selectedDays = new HashSet<>();
    private boolean initializingPriority = true;

    public static Intent intent(Context context, long taskId) {
        return new Intent(context, TaskEditActivity.class).putExtra(ID, taskId);
    }

    @Override
    protected void onReady(Bundle state) {
        long id = getIntent().getLongExtra(ID, 0);
        task = id == 0 ? app.taskService.newTask(userId) : app.tasks.find(userId, id);
        if (task == null) {
            finish();
            return;
        }
        setContentView(R.layout.activity_task_edit);

        if (task.detectedLanguage != null && !task.detectedLanguage.isEmpty()
                && !"English".equals(task.detectedLanguage)) {
            TextView lang = findViewById(R.id.language_badge);
            lang.setVisibility(View.VISIBLE);
            lang.setText("Detected language: " + task.detectedLanguage);
        }

        categories = app.userData.categories(userId);
        int selectedCat = 0;
        for (int i = 0; i < categories.size(); i++) {
            if (categories.get(i).id == task.categoryId) selectedCat = i;
        }
        fill(R.id.category, categories, selectedCat);

        Spinner prioritySpinner = fill(R.id.priority,
                Arrays.asList(getResources().getStringArray(R.array.priorities)),
                task.priority.ordinal());
        CheckBox manualCheck = findViewById(R.id.priority_manual);
        manualCheck.setChecked(task.priorityManual);
        updatePriorityExplanation();
        prioritySpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long rowId) {
                if (initializingPriority) {
                    initializingPriority = false;
                    return;
                }
                if (pos != task.priority.ordinal()) {
                    task.priority = Priority.values()[pos];
                    task.priorityManual = true;
                    task.priorityReason = "Manual priority override";
                    manualCheck.setChecked(true);
                    updatePriorityExplanation();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        manualCheck.setOnCheckedChangeListener((btn, checked) -> {
            task.priorityManual = checked;
            if (!checked) resetAutoPriority(prioritySpinner);
            else updatePriorityExplanation();
        });
        click(R.id.priority_reset, v -> {
            manualCheck.setChecked(false);
            task.priorityManual = false;
            resetAutoPriority(prioritySpinner);
        });

        leads = leadChoices(task.reminderLeadMinutes);
        fill(R.id.lead, leadLabels(leads), leads.indexOf(task.reminderLeadMinutes));
        loadAdvanceReminders();
        setupRecurrenceUi();

        ((EditText) findViewById(R.id.title)).setText(task.title);
        ((EditText) findViewById(R.id.message)).setText(task.message);
        ((EditText) findViewById(R.id.details)).setText(task.details == null ? "" : task.details);
        show(R.id.message_label, !task.message.isEmpty());
        show(R.id.message, !task.message.isEmpty());

        if (task.interpretedDateNote != null && !task.interpretedDateNote.isEmpty()) {
            TextView interp = findViewById(R.id.interpreted_note);
            interp.setVisibility(View.VISIBLE);
            interp.setText(task.interpretedDateNote);
        }

        boolean saved = task.id != 0;
        ((Button) findViewById(R.id.save)).setText(
                task.status == Task.Status.SCHEDULED ? R.string.save : R.string.approve_schedule);
        show(R.id.complete, task.status == Task.Status.SCHEDULED);
        show(R.id.reject, saved && task.status == Task.Status.PENDING);
        show(R.id.delete, saved);

        setupVagueTimeSuggestions();
        showDue();
        recheckCollisions();

        click(R.id.date, v -> pickDate());
        click(R.id.time, v -> pickTime());
        click(R.id.clear_date, v -> {
            task.dueAt = 0;
            task.timeConfirmed = true;
            showDue();
            setupVagueTimeSuggestions();
            recheckCollisions();
        });
        click(R.id.save, v -> save());
        click(R.id.complete, v -> {
            app.taskService.complete(task);
            finish();
        });
        click(R.id.reject, v -> {
            app.taskService.reject(task);
            finish();
        });
        click(R.id.delete, v -> {
            app.taskService.delete(task);
            finish();
        });
        click(R.id.to_calendar, v -> {
            read();
            try {
                startActivity(app.calendar.insertIntent(task));
            } catch (ActivityNotFoundException e) {
                toast(R.string.no_calendar_app);
            }
        });
    }

    private void resetAutoPriority(Spinner prioritySpinner) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDateTime now = LocalDateTime.now(zone);
        LocalDateTime due = task.dueAt > 0
                ? LocalDateTime.ofInstant(Instant.ofEpochMilli(task.dueAt), zone) : null;
        LocalDateTime created = task.createdAt > 0
                ? LocalDateTime.ofInstant(Instant.ofEpochMilli(task.createdAt), zone) : null;
        PriorityEngine.Evaluation eval = PriorityEngine.evaluate(
                input(R.id.title) + " " + task.message, now, due, created, app.config, null, null);
        task.priority = eval.priority;
        task.priorityReason = eval.reason;
        initializingPriority = true;
        prioritySpinner.setSelection(task.priority.ordinal());
        updatePriorityExplanation();
    }

    private void updatePriorityExplanation() {
        TextView view = findViewById(R.id.priority_reason);
        String reason = task.priorityReason != null && !task.priorityReason.isEmpty()
                ? task.priorityReason : "Computed from deadline and context";
        view.setText(task.priorityManual ? "Manual override active" : "Why: " + reason);
    }

    private void setupVagueTimeSuggestions() {
        LinearLayout panel = findViewById(R.id.vague_panel);
        LinearLayout row = findViewById(R.id.suggested_times_row);
        row.removeAllViews();
        boolean showVague = !task.timeConfirmed && task.suggestedTimes != null && !task.suggestedTimes.isEmpty();
        panel.setVisibility(showVague ? View.VISIBLE : View.GONE);
        if (!showVague) return;

        int pad = (int) (8 * getResources().getDisplayMetrics().density);
        for (String raw : task.suggestedTimes.split(",")) {
            String hhmm = raw.trim();
            if (hhmm.isEmpty()) continue;
            Button chip = new Button(this);
            chip.setText(ApprovalNotifier.formatHhmm(hhmm));
            chip.setAllCaps(false);
            chip.setTextSize(13f);
            chip.setBackgroundResource(R.drawable.bg_chip);
            chip.setTextColor(getColor(R.color.primary));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(pad);
            chip.setLayoutParams(lp);
            chip.setMinHeight(0);
            chip.setMinimumHeight(0);
            chip.setOnClickListener(v -> applySuggestedTime(hhmm));
            row.addView(chip);
        }
    }

    private void applySuggestedTime(String hhmm) {
        try {
            String[] p = hhmm.split(":");
            LocalTime picked = LocalTime.of(Integer.parseInt(p[0]), Integer.parseInt(p[1]));
            LocalDate date = due().toLocalDate();
            setDue(date, picked);
            task.timeConfirmed = true;
            setupVagueTimeSuggestions();
            recheckCollisions();
        } catch (Exception ignored) { }
    }

    private void recheckCollisions() {
        LinearLayout panel = findViewById(R.id.collision_panel);
        LinearLayout slotsRow = findViewById(R.id.collision_slots_row);
        slotsRow.removeAllViews();
        CollisionDetector.Result col = app.taskService.checkCollisions(userId, task);
        if (!col.hasConflict()) {
            panel.setVisibility(View.GONE);
            return;
        }
        panel.setVisibility(View.VISIBLE);
        StringBuilder sb = new StringBuilder("Overlaps with: ");
        for (int i = 0; i < col.conflicts.size(); i++) {
            Task c = col.conflicts.get(i);
            if (i > 0) sb.append(", ");
            sb.append(c.title).append(" (")
                    .append(DateFormat.getTimeFormat(this).format(new Date(c.dueAt))).append(")");
        }
        ((TextView) findViewById(R.id.collision_details)).setText(sb.toString());

        int pad = (int) (8 * getResources().getDisplayMetrics().density);
        for (long slotMillis : col.suggestedSlots) {
            String formatted = DateFormat.getTimeFormat(this).format(new Date(slotMillis));
            Button b = new Button(this);
            b.setText(getString(R.string.collision_use_slot, formatted));
            b.setAllCaps(false);
            b.setTextSize(12f);
            b.setBackgroundResource(R.drawable.bg_chip);
            b.setTextColor(getColor(R.color.on_surface));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(pad);
            b.setLayoutParams(lp);
            b.setMinHeight(0);
            b.setMinimumHeight(0);
            b.setOnClickListener(v -> {
                task.dueAt = slotMillis;
                task.timeConfirmed = true;
                showDue();
                setupVagueTimeSuggestions();
                recheckCollisions();
            });
            slotsRow.addView(b);
        }
    }

    private void loadAdvanceReminders() {
        String csv = task.reminderOffsets == null ? "" : task.reminderOffsets;
        List<String> tokens = Arrays.asList(csv.split(","));
        ((CheckBox) findViewById(R.id.adv_on_day)).setChecked(tokens.contains("ON_THE_DAY"));
        ((CheckBox) findViewById(R.id.adv_1_day)).setChecked(tokens.contains("1440"));
        ((CheckBox) findViewById(R.id.adv_2_days)).setChecked(tokens.contains("2880"));
        ((CheckBox) findViewById(R.id.adv_3_days)).setChecked(tokens.contains("4320"));
        ((CheckBox) findViewById(R.id.adv_daily_until)).setChecked(tokens.contains("DAILY_UNTIL"));
        for (String t : tokens) {
            String s = t.trim();
            if (!s.isEmpty() && !s.equals("ON_THE_DAY") && !s.equals("DAILY_UNTIL")
                    && !s.equals("1440") && !s.equals("2880") && !s.equals("4320")
                    && !s.equals(String.valueOf(task.reminderLeadMinutes))) {
                ((EditText) findViewById(R.id.adv_custom_minutes)).setText(s);
                break;
            }
        }
    }

    private String readAdvanceReminders(int primaryLead) {
        List<String> tokens = new ArrayList<>();
        tokens.add(String.valueOf(primaryLead));
        if (((CheckBox) findViewById(R.id.adv_on_day)).isChecked()) tokens.add("ON_THE_DAY");
        if (((CheckBox) findViewById(R.id.adv_1_day)).isChecked()) tokens.add("1440");
        if (((CheckBox) findViewById(R.id.adv_2_days)).isChecked()) tokens.add("2880");
        if (((CheckBox) findViewById(R.id.adv_3_days)).isChecked()) tokens.add("4320");
        if (((CheckBox) findViewById(R.id.adv_daily_until)).isChecked()) tokens.add("DAILY_UNTIL");
        String custom = input(R.id.adv_custom_minutes).trim();
        if (!custom.isEmpty()) {
            try {
                int mins = Integer.parseInt(custom);
                if (mins >= 0) tokens.add(String.valueOf(mins));
            } catch (NumberFormatException ignored) { }
        }
        return String.join(",", tokens);
    }

    private void setupRecurrenceUi() {
        Spinner ruleSpinner = fill(R.id.recurrence_rule,
                Arrays.asList(getResources().getStringArray(R.array.recurrence_rules)),
                task.recurrenceRule.ordinal());
        EditText interval = findViewById(R.id.recurrence_interval);
        interval.setText(String.valueOf(Math.max(1, task.recurrenceInterval)));
        CheckBox paused = findViewById(R.id.recurrence_paused);
        paused.setChecked(task.recurrencePaused);

        selectedDays.clear();
        if (task.recurrenceDays != null && !task.recurrenceDays.isEmpty()) {
            for (String p : task.recurrenceDays.split(",")) {
                try {
                    selectedDays.add(Integer.parseInt(p.trim()));
                } catch (NumberFormatException ignored) { }
            }
        }

        LinearLayout daysRow = findViewById(R.id.recurrence_days_row);
        daysRow.removeAllViews();
        int pad = (int) (6 * getResources().getDisplayMetrics().density);
        for (int i = 0; i < DAY_LABELS.length; i++) {
            int isoDay = i + 1;
            Button dayBtn = new Button(this);
            dayBtn.setText(DAY_LABELS[i]);
            dayBtn.setAllCaps(false);
            dayBtn.setTextSize(12f);
            dayBtn.setMinHeight(0);
            dayBtn.setMinimumHeight(0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(pad);
            dayBtn.setLayoutParams(lp);
            styleDayButton(dayBtn, selectedDays.contains(isoDay));
            dayBtn.setOnClickListener(v -> {
                if (selectedDays.contains(isoDay)) selectedDays.remove(isoDay);
                else selectedDays.add(isoDay);
                styleDayButton(dayBtn, selectedDays.contains(isoDay));
            });
            daysRow.addView(dayBtn);
        }

        ruleSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long rowId) {
                Task.RecurrenceRule rule = Task.RecurrenceRule.values()[pos];
                boolean active = rule != Task.RecurrenceRule.NONE;
                show(R.id.recurrence_interval, rule == Task.RecurrenceRule.WEEKLY
                        || rule == Task.RecurrenceRule.MONTHLY || rule == Task.RecurrenceRule.CUSTOM);
                show(R.id.recurrence_days_scroll, rule == Task.RecurrenceRule.WEEKLY);
                show(R.id.recurrence_controls, active && task.id != 0);
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });

        click(R.id.recurrence_stop, v -> {
            ruleSpinner.setSelection(0);
            paused.setChecked(false);
            selectedDays.clear();
            app.taskService.stopRecurrence(task);
        });
    }

    private void styleDayButton(Button btn, boolean active) {
        btn.setBackgroundResource(active ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
        btn.setTextColor(active ? Color.WHITE : getColor(R.color.on_surface));
    }

    private void show(int id, boolean visible) {
        findViewById(id).setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private LocalDateTime due() {
        if (task.dueAt == 0) {
            return LocalDateTime.of(LocalDate.now(), app.config.time("nlp.time.default"));
        }
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(task.dueAt), ZoneId.systemDefault());
    }

    private void setDue(LocalDate date, LocalTime time) {
        task.dueAt = date.atTime(time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        showDue();
    }

    private void pickDate() {
        LocalDateTime now = due();
        new DatePickerDialog(this, (picker, year, month, day) -> {
            setDue(LocalDate.of(year, month + 1, day), now.toLocalTime());
            recheckCollisions();
        }, now.getYear(), now.getMonthValue() - 1, now.getDayOfMonth()).show();
    }

    private void pickTime() {
        LocalDateTime now = due();
        new TimePickerDialog(this, (picker, hour, minute) -> {
            setDue(now.toLocalDate(), LocalTime.of(hour, minute));
            task.timeConfirmed = true;
            setupVagueTimeSuggestions();
            recheckCollisions();
        }, now.getHour(), now.getMinute(), DateFormat.is24HourFormat(this)).show();
    }

    private void showDue() {
        boolean dated = task.dueAt != 0;
        Date date = new Date(task.dueAt);
        ((Button) findViewById(R.id.date)).setText(dated
                ? DateFormat.getMediumDateFormat(this).format(date) : getString(R.string.pick_date));
        ((Button) findViewById(R.id.time)).setText(dated
                ? (task.timeConfirmed ? DateFormat.getTimeFormat(this).format(date)
                : getString(R.string.time_needs_confirmation))
                : getString(R.string.pick_time));
        show(R.id.clear_date, dated);
        show(R.id.to_calendar, dated && task.timeConfirmed
                && app.userData.preference(userId, TaskService.CALENDAR, 0) == 0);
    }

    private void read() {
        task.title = input(R.id.title).trim();
        task.message = input(R.id.message).trim();
        task.details = input(R.id.details).trim();
        task.categoryId = categories.get(((Spinner) findViewById(R.id.category)).getSelectedItemPosition()).id;
        task.priority = Priority.values()[((Spinner) findViewById(R.id.priority)).getSelectedItemPosition()];
        task.priorityManual = ((CheckBox) findViewById(R.id.priority_manual)).isChecked();
        task.reminderLeadMinutes = leads.get(((Spinner) findViewById(R.id.lead)).getSelectedItemPosition());
        task.reminderOffsets = readAdvanceReminders(task.reminderLeadMinutes);

        int recIdx = ((Spinner) findViewById(R.id.recurrence_rule)).getSelectedItemPosition();
        task.recurrenceRule = Task.RecurrenceRule.values()[recIdx];
        String intervalStr = input(R.id.recurrence_interval).trim();
        try {
            task.recurrenceInterval = intervalStr.isEmpty() ? 1 : Math.max(1, Integer.parseInt(intervalStr));
        } catch (NumberFormatException e) {
            task.recurrenceInterval = 1;
        }
        List<String> dayNums = new ArrayList<>();
        for (int d = 1; d <= 7; d++) {
            if (selectedDays.contains(d)) dayNums.add(String.valueOf(d));
        }
        if (task.recurrenceRule == Task.RecurrenceRule.WEEKLY && dayNums.isEmpty() && task.dueAt > 0) {
            int iso = due().getDayOfWeek().getValue();
            dayNums.add(String.valueOf(iso));
        }
        task.recurrenceDays = String.join(",", dayNums);
        task.recurrencePaused = ((CheckBox) findViewById(R.id.recurrence_paused)).isChecked();
    }

    private void save() {
        read();
        if (task.title.isEmpty()) {
            toast(R.string.error_title);
        } else if (task.dueAt != 0 && !task.timeConfirmed) {
            toast(R.string.time_unconfirmed_banner);
        } else if (task.dueAt != 0 && task.dueAt <= System.currentTimeMillis()) {
            toast(R.string.error_past);
        } else {
            app.taskService.approve(task);
            if (task.dueAt == 0) toast(R.string.saved_no_date);
            finish();
        }
    }
}
