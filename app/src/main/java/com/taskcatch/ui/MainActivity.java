package com.taskcatch.ui;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.TextView;

import com.taskcatch.R;
import com.taskcatch.data.Task;
import com.taskcatch.nlp.Category;
import com.taskcatch.nlp.Priority;
import com.taskcatch.reminder.ApprovalNotifier;
import com.taskcatch.service.CollisionDetector;
import com.taskcatch.service.ForgottenTaskDetector;
import com.taskcatch.service.RecurrenceEngine;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Modern Productivity Dashboard with 8 sections, dynamic greetings, overflow menu,
 * profile access, search/filter/sort, forgotten detector, and chatbot assistant entry.
 */
public class MainActivity extends BaseActivity {
    private enum Section {
        TODAY(R.string.section_today, R.string.empty_today),
        UPCOMING(R.string.section_upcoming, R.string.empty_upcoming),
        OVERDUE(R.string.section_overdue, R.string.empty_overdue),
        NEEDS_REVIEW(R.string.section_needs_review, R.string.empty_needs_review),
        CAPTURED(R.string.section_captured, R.string.empty_captured),
        FOLLOWUPS(R.string.section_followups, R.string.empty_followups),
        FORGOTTEN(R.string.section_forgotten, R.string.empty_forgotten),
        COMPLETED(R.string.section_completed, R.string.empty_done);

        final int labelRes, emptyRes;
        Section(int labelRes, int emptyRes) {
            this.labelRes = labelRes;
            this.emptyRes = emptyRes;
        }
    }

    private enum SortMode { DUE_DATE, PRIORITY, NEWEST }

    private final List<Task> visibleTasks = new ArrayList<>();
    private final Map<Long, String> categoryNames = new HashMap<>();
    private final Map<Long, String> forgottenReasons = new HashMap<>();
    private final Adapter adapter = new Adapter();

    private Section currentSection = Section.TODAY;
    private SortMode sortMode = SortMode.DUE_DATE;
    private Priority filterPriority = null;
    private Long filterCategoryId = null;
    private boolean filterRecurringOnly = false;
    private String searchQuery = "";

    @Override
    protected void onReady(Bundle state) {
        setContentView(R.layout.activity_main);
        if (state != null) {
            int idx = state.getInt("section", 0);
            if (idx >= 0 && idx < Section.values().length) currentSection = Section.values()[idx];
        }

        ListView list = findViewById(R.id.list);
        list.setAdapter(adapter);
        list.setEmptyView(findViewById(R.id.empty));
        list.setOnItemClickListener((parent, view, position, id) -> edit(visibleTasks.get(position).id));

        click(R.id.menu_btn, this::showOverflowMenu);
        click(R.id.profile_btn, v -> open(ProfileActivity.class));
        click(R.id.assistant_btn, v -> open(ChatActivity.class));
        click(R.id.add, v -> edit(0));
        click(R.id.filter_btn, this::showFilterMenu);
        click(R.id.sort_btn, this::showSortMenu);

        ((EditText) findViewById(R.id.search_input)).addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s.toString().trim().toLowerCase(Locale.getDefault());
                reload();
            }
            @Override public void afterTextChanged(Editable s) { }
        });

        if (Build.VERSION.SDK_INT >= 33 && state == null && checkSelfPermission(
                "android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        if (state == null) handleShared(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleShared(intent);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("section", currentSection.ordinal());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (app.auth.currentUserId() == 0) return;
        showWarning();
        app.taskService.refreshDynamicPriorities(userId);
        reload();
    }

    private void showOverflowMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, R.string.sources);
        menu.getMenu().add(0, 2, 1, R.string.categories);
        menu.getMenu().add(0, 3, 2, R.string.settings);
        menu.getMenu().add(0, 4, 3, R.string.open_assistant);
        menu.getMenu().add(0, 5, 4, R.string.profile);
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: open(SourcesActivity.class); return true;
                case 2: open(CategoriesActivity.class); return true;
                case 3: open(SettingsActivity.class); return true;
                case 4: open(ChatActivity.class); return true;
                case 5: open(ProfileActivity.class); return true;
                default: return false;
            }
        });
        menu.show();
    }

    private void showFilterMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 100, 0, "All Tasks");
        menu.getMenu().add(0, 101, 1, (filterRecurringOnly ? "✓ " : "") + "Recurring Only");
        menu.getMenu().add(0, 102, 2, (filterPriority == Priority.CRITICAL ? "✓ " : "") + "Priority: Critical");
        menu.getMenu().add(0, 103, 3, (filterPriority == Priority.HIGH ? "✓ " : "") + "Priority: High");
        menu.getMenu().add(0, 104, 4, (filterPriority == Priority.MEDIUM ? "✓ " : "") + "Priority: Medium");
        menu.getMenu().add(0, 105, 5, (filterPriority == Priority.LOW ? "✓ " : "") + "Priority: Low");
        int catBase = 200;
        List<Category> cats = app.userData.categories(userId);
        for (int i = 0; i < cats.size(); i++) {
            Category c = cats.get(i);
            boolean active = filterCategoryId != null && filterCategoryId == c.id;
            menu.getMenu().add(0, catBase + i, 10 + i, (active ? "✓ " : "") + "Category: " + c.name);
        }
        menu.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == 100) {
                filterPriority = null;
                filterCategoryId = null;
                filterRecurringOnly = false;
            } else if (id == 101) {
                filterRecurringOnly = !filterRecurringOnly;
            } else if (id >= 102 && id <= 105) {
                Priority chosen = Priority.values()[3 - (id - 102)];
                filterPriority = (filterPriority == chosen) ? null : chosen;
            } else if (id >= catBase) {
                Category c = cats.get(id - catBase);
                filterCategoryId = (filterCategoryId != null && filterCategoryId == c.id) ? null : c.id;
            }
            updateFilterButtonLabel();
            reload();
            return true;
        });
        menu.show();
    }

    private void updateFilterButtonLabel() {
        Button btn = findViewById(R.id.filter_btn);
        int active = (filterPriority != null ? 1 : 0) + (filterCategoryId != null ? 1 : 0)
                + (filterRecurringOnly ? 1 : 0);
        btn.setText(active == 0 ? getString(R.string.filter_all) : "Filter (" + active + ")");
    }

    private void showSortMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(Menu.NONE, 1, 0, (sortMode == SortMode.DUE_DATE ? "✓ " : "") + "Sort: Due Date");
        menu.getMenu().add(Menu.NONE, 2, 1, (sortMode == SortMode.PRIORITY ? "✓ " : "") + "Sort: Priority");
        menu.getMenu().add(Menu.NONE, 3, 2, (sortMode == SortMode.NEWEST ? "✓ " : "") + "Sort: Newest");
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) sortMode = SortMode.DUE_DATE;
            else if (item.getItemId() == 2) sortMode = SortMode.PRIORITY;
            else if (item.getItemId() == 3) sortMode = SortMode.NEWEST;
            reload();
            return true;
        });
        menu.show();
    }

    private void showWarning() {
        TextView warning = findViewById(R.id.warning);
        boolean access = hasNotificationAccess();
        boolean sources = !app.userData.sources(userId).isEmpty();
        boolean reminders = remindersAllowed();
        warning.setVisibility(access && sources && reminders ? View.GONE : View.VISIBLE);
        warning.setText(!access ? R.string.warning_access
                : !sources ? R.string.warning_sources : R.string.warning_reminders);
        warning.setOnClickListener(v -> open(access && !sources ? SourcesActivity.class : SettingsActivity.class));
    }

    private void reload() {
        categoryNames.clear();
        for (Category c : app.userData.categories(userId)) categoryNames.put(c.id, c.name);

        List<Task> all = app.tasks.allForUser(userId);
        List<ForgottenTaskDetector.Candidate> forgottenCandidates = app.taskService.detectForgotten(userId);
        forgottenReasons.clear();
        for (ForgottenTaskDetector.Candidate c : forgottenCandidates) {
            forgottenReasons.put(c.task.id, c.reason);
        }

        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone);
        long now = System.currentTimeMillis();

        Map<Section, List<Task>> buckets = new HashMap<>();
        for (Section s : Section.values()) buckets.put(s, new ArrayList<>());

        for (Task t : all) {
            if (t.status == Task.Status.DONE) {
                buckets.get(Section.COMPLETED).add(t);
                continue;
            }
            if (t.isCapturedCommitment()) {
                buckets.get(Section.CAPTURED).add(t);
            }
            if (t.intent == com.taskcatch.nlp.Intent.FOLLOWUP) {
                buckets.get(Section.FOLLOWUPS).add(t);
            }
            if (t.status == Task.Status.PENDING || t.needsReview || !t.timeConfirmed) {
                buckets.get(Section.NEEDS_REVIEW).add(t);
            }
            if (t.status == Task.Status.SCHEDULED) {
                if (t.dueAt > 0 && t.dueAt < now) {
                    buckets.get(Section.OVERDUE).add(t);
                } else if (t.dueAt > 0) {
                    LocalDate dueDate = Instant.ofEpochMilli(t.dueAt).atZone(zone).toLocalDate();
                    if (dueDate.equals(today)) buckets.get(Section.TODAY).add(t);
                    else buckets.get(Section.UPCOMING).add(t);
                } else {
                    buckets.get(Section.UPCOMING).add(t);
                }
            }
        }
        for (ForgottenTaskDetector.Candidate c : forgottenCandidates) {
            buckets.get(Section.FORGOTTEN).add(c.task);
        }

        ((TextView) findViewById(R.id.greeting)).setText(GreetingHelper.build(
                app.auth.displayName(userId),
                buckets.get(Section.TODAY).size(),
                buckets.get(Section.OVERDUE).size(),
                buckets.get(Section.NEEDS_REVIEW).size(),
                buckets.get(Section.FORGOTTEN).size()));

        renderSectionBar(buckets);

        visibleTasks.clear();
        for (Task t : buckets.get(currentSection)) {
            if (matchesFilterAndSearch(t)) visibleTasks.add(t);
        }
        sortVisibleTasks();

        ((TextView) findViewById(R.id.empty)).setText(currentSection.emptyRes);
        adapter.notifyDataSetChanged();
    }

    private void renderSectionBar(Map<Section, List<Task>> buckets) {
        LinearLayout bar = findViewById(R.id.section_bar);
        bar.removeAllViews();
        int pad = (int) (6 * getResources().getDisplayMetrics().density);
        for (Section section : Section.values()) {
            Button chip = new Button(this);
            int count = buckets.get(section).size();
            chip.setText(getString(section.labelRes) + (count > 0 ? " (" + count + ")" : ""));
            chip.setAllCaps(false);
            chip.setTextSize(13f);
            boolean selected = section == currentSection;
            chip.setBackgroundResource(selected ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
            chip.setTextColor(selected ? Color.WHITE : getColor(R.color.on_surface));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(pad);
            chip.setLayoutParams(lp);
            chip.setMinHeight(0);
            chip.setMinimumHeight(0);
            chip.setOnClickListener(v -> {
                currentSection = section;
                reload();
            });
            bar.addView(chip);
        }
    }

    private boolean matchesFilterAndSearch(Task t) {
        if (filterPriority != null && t.priority != filterPriority) return false;
        if (filterCategoryId != null && t.categoryId != filterCategoryId) return false;
        if (filterRecurringOnly && !t.isRecurring()) return false;
        if (!searchQuery.isEmpty()) {
            String cat = categoryNames.getOrDefault(t.categoryId, "");
            String hay = (t.title + " " + t.message + " " + t.details + " " + cat).toLowerCase(Locale.getDefault());
            if (!hay.contains(searchQuery)) return false;
        }
        return true;
    }

    private void sortVisibleTasks() {
        Comparator<Task> cmp;
        if (sortMode == SortMode.PRIORITY) {
            cmp = (a, b) -> {
                int p = Integer.compare(b.priority.ordinal(), a.priority.ordinal());
                if (p != 0) return p;
                return Long.compare(a.dueAt == 0 ? Long.MAX_VALUE : a.dueAt,
                        b.dueAt == 0 ? Long.MAX_VALUE : b.dueAt);
            };
        } else if (sortMode == SortMode.NEWEST) {
            cmp = (a, b) -> Long.compare(b.createdAt, a.createdAt);
        } else {
            cmp = (a, b) -> {
                long da = a.dueAt == 0 ? Long.MAX_VALUE : a.dueAt;
                long db = b.dueAt == 0 ? Long.MAX_VALUE : b.dueAt;
                int d = Long.compare(da, db);
                return d != 0 ? d : Integer.compare(b.priority.ordinal(), a.priority.ordinal());
            };
        }
        visibleTasks.sort(cmp);
    }

    private void edit(long taskId) { startActivity(TaskEditActivity.intent(this, taskId)); }

    private void handleShared(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        intent.setAction(null);
        if (text != null && !text.toString().trim().isEmpty()) {
            toast(R.string.analysing);
            long now = System.currentTimeMillis();
            app.run(() -> app.taskService.capture(userId, "", text.toString(), now, false), task -> {
                if (isFinishing()) return;
                if (task == null) toast(R.string.already_captured);
                else edit(task.id);
            });
        }
    }

    private String describe(Task task) {
        StringBuilder out = new StringBuilder();
        if (task.dueAt == 0) {
            out.append(getString(R.string.no_date));
        } else {
            Date due = new Date(task.dueAt);
            out.append(DateFormat.getMediumDateFormat(this).format(due));
            if (task.timeConfirmed) {
                out.append(' ').append(DateFormat.getTimeFormat(this).format(due));
            } else {
                out.append(" • ").append(getString(R.string.time_needs_confirmation));
            }
        }
        String category = categoryNames.get(task.categoryId);
        if (category != null) out.append("  •  ").append(category);
        out.append("  •  ").append(sourceName(task.source));
        if (!"English".equals(task.detectedLanguage) && !task.detectedLanguage.isEmpty()) {
            out.append("  •  ").append(task.detectedLanguage);
        }
        return out.toString();
    }

    private CharSequence sourceName(String packageName) {
        if (packageName.isEmpty()) return getString(R.string.manual);
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0));
        } catch (PackageManager.NameNotFoundException uninstalled) {
            return packageName;
        }
    }

    private void applySuggestedTimeAndApprove(Task task, String hhmm) {
        try {
            String[] parts = hhmm.split(":");
            LocalTime picked = LocalTime.of(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
            ZoneId zone = ZoneId.systemDefault();
            LocalDate date = task.dueAt > 0
                    ? Instant.ofEpochMilli(task.dueAt).atZone(zone).toLocalDate()
                    : LocalDate.now(zone);
            long dueAt = date.atTime(picked).atZone(zone).toInstant().toEpochMilli();
            if (dueAt <= System.currentTimeMillis()) {
                toast(R.string.error_past);
                edit(task.id);
                return;
            }
            task.dueAt = dueAt;
            task.timeConfirmed = true;
            task.needsReview = false;
            CollisionDetector.Result collision = app.taskService.checkCollisions(userId, task);
            if (collision.hasConflict()) {
                app.tasks.save(task);
                edit(task.id);
                return;
            }
            app.taskService.approve(task);
            reload();
        } catch (Exception e) {
            edit(task.id);
        }
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return visibleTasks.size(); }
        @Override public Object getItem(int position) { return visibleTasks.get(position); }
        @Override public long getItemId(int position) { return visibleTasks.get(position).id; }

        @Override
        public View getView(int position, View reused, ViewGroup parent) {
            View row = reused != null ? reused
                    : getLayoutInflater().inflate(R.layout.item_task, parent, false);
            Task task = visibleTasks.get(position);

            TextView priBadge = row.findViewById(R.id.priority_badge);
            String[] labels = getResources().getStringArray(R.array.priorities);
            priBadge.setText(labels[task.priority.ordinal()]);
            stylePriorityBadge(priBadge, task.priority);

            TextView recBadge = row.findViewById(R.id.recurrence_badge);
            if (task.isRecurring()) {
                recBadge.setVisibility(View.VISIBLE);
                recBadge.setText("↻ " + RecurrenceEngine.describe(task));
            } else {
                recBadge.setVisibility(View.GONE);
            }

            TextView statusBadge = row.findViewById(R.id.status_badge);
            if (!task.timeConfirmed) {
                statusBadge.setVisibility(View.VISIBLE);
                statusBadge.setText(R.string.time_needs_confirmation);
            } else if (task.status == Task.Status.SCHEDULED && task.dueAt > 0 && task.dueAt < System.currentTimeMillis()) {
                statusBadge.setVisibility(View.VISIBLE);
                statusBadge.setText(R.string.section_overdue);
            } else {
                statusBadge.setVisibility(View.GONE);
            }

            ((TextView) row.findViewById(R.id.title)).setText(task.title);
            ((TextView) row.findViewById(R.id.meta)).setText(describe(task));

            TextView noteLine = row.findViewById(R.id.note_line);
            String note = currentSection == Section.FORGOTTEN && forgottenReasons.containsKey(task.id)
                    ? forgottenReasons.get(task.id)
                    : !task.interpretedDateNote.isEmpty() ? task.interpretedDateNote
                    : task.priorityReason;
            if (note != null && !note.isEmpty()) {
                noteLine.setVisibility(View.VISIBLE);
                noteLine.setText(note);
            } else {
                noteLine.setVisibility(View.GONE);
            }

            // Quick selectable time chips for vague times in Pending / Needs Review
            LinearLayout timeRow = row.findViewById(R.id.quick_time_row);
            timeRow.removeAllViews();
            if (task.status == Task.Status.PENDING && !task.timeConfirmed
                    && task.suggestedTimes != null && !task.suggestedTimes.isEmpty()) {
                timeRow.setVisibility(View.VISIBLE);
                for (String raw : task.suggestedTimes.split(",")) {
                    String t = raw.trim();
                    if (t.isEmpty()) continue;
                    Button b = new Button(MainActivity.this);
                    b.setText(ApprovalNotifier.formatHhmm(t));
                    b.setAllCaps(false);
                    b.setTextSize(12f);
                    b.setFocusable(false);
                    b.setBackgroundResource(R.drawable.bg_secondary);
                    b.setTextColor(getColor(R.color.primary));
                    b.setMinHeight(0);
                    b.setMinimumHeight(0);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.setMarginEnd(8);
                    b.setLayoutParams(lp);
                    b.setOnClickListener(v -> applySuggestedTimeAndApprove(task, t));
                    timeRow.addView(b);
                }
            } else {
                timeRow.setVisibility(View.GONE);
            }

            boolean isForgottenView = currentSection == Section.FORGOTTEN;
            row.findViewById(R.id.forgotten_actions).setVisibility(isForgottenView ? View.VISIBLE : View.GONE);
            row.findViewById(R.id.actions).setVisibility(
                    !isForgottenView && task.status == Task.Status.PENDING ? View.VISIBLE : View.GONE);

            if (isForgottenView) {
                row.findViewById(R.id.fg_complete).setOnClickListener(v -> {
                    app.taskService.complete(task);
                    reload();
                });
                row.findViewById(R.id.fg_reschedule).setOnClickListener(v -> edit(task.id));
                row.findViewById(R.id.fg_snooze).setOnClickListener(v -> {
                    app.taskService.snoozeForgotten(task, 24);
                    reload();
                });
                row.findViewById(R.id.fg_dismiss).setOnClickListener(v -> {
                    app.taskService.dismissForgotten(task);
                    reload();
                });
            } else if (task.status == Task.Status.PENDING) {
                Button approveBtn = row.findViewById(R.id.approve);
                approveBtn.setText(task.timeConfirmed ? R.string.approve : R.string.action_review_edit);
                approveBtn.setOnClickListener(v -> {
                    if (!task.timeConfirmed || task.needsReview
                            || (task.dueAt != 0 && task.dueAt <= System.currentTimeMillis())) {
                        edit(task.id);
                        return;
                    }
                    CollisionDetector.Result col = app.taskService.checkCollisions(userId, task);
                    if (col.hasConflict()) {
                        edit(task.id);
                        return;
                    }
                    app.taskService.approve(task);
                    if (task.dueAt == 0) toast(R.string.saved_no_date);
                    reload();
                });
                row.findViewById(R.id.reject).setOnClickListener(v -> {
                    app.taskService.reject(task);
                    reload();
                });
            }
            return row;
        }

        private void stylePriorityBadge(TextView view, Priority p) {
            switch (p) {
                case CRITICAL:
                    view.setBackgroundColor(getColor(R.color.danger_bg));
                    view.setTextColor(getColor(R.color.danger_text));
                    break;
                case HIGH:
                    view.setBackgroundColor(getColor(R.color.high_bg));
                    view.setTextColor(getColor(R.color.high_text));
                    break;
                case LOW:
                    view.setBackgroundColor(getColor(R.color.low_bg));
                    view.setTextColor(getColor(R.color.low_text));
                    break;
                default:
                    view.setBackgroundColor(getColor(R.color.medium_bg));
                    view.setTextColor(getColor(R.color.medium_text));
            }
        }
    }
}
