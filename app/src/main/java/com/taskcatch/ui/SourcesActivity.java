package com.taskcatch.ui;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import com.taskcatch.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Lists the apps installed on this phone so the user can choose which ones to watch. */
public class SourcesActivity extends BaseActivity {
    private static final class App {
        final String packageName, label;
        App(String packageName, String label) { this.packageName = packageName; this.label = label; }
        @Override public String toString() { return label; }
    }

    private final List<App> all = new ArrayList<>();
    private final List<App> visible = new ArrayList<>();
    private Set<String> enabled;
    private ArrayAdapter<App> adapter;
    private ListView list;

    @Override
    protected void onReady(Bundle state) {
        setContentView(R.layout.activity_list);
        ((TextView) findViewById(R.id.heading)).setText(R.string.sources);
        ((TextView) findViewById(R.id.hint)).setText(R.string.choose_sources);
        findViewById(R.id.add).setVisibility(View.GONE);
        enabled = app.userData.sources(userId);
        list = findViewById(R.id.list);
        list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        adapter = new ArrayAdapter<>(this, R.layout.item_source, android.R.id.text1, visible);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            String packageName = visible.get(position).packageName;
            boolean on = list.isItemChecked(position);
            app.userData.setSource(userId, packageName, on);
            if (on) enabled.add(packageName);
            else enabled.remove(packageName);
        });
        ((EditText) findViewById(R.id.search)).addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { filter(); }
            @Override public void afterTextChanged(Editable s) { }
        });
        app.run(this::installedApps, found -> {
            if (found == null) toast(R.string.error_generic);
            else all.addAll(found);
            filter();
        });
    }

    private List<App> installedApps() {
        PackageManager pm = getPackageManager();
        Intent launchable = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Map<String, App> byLabel = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ResolveInfo info : pm.queryIntentActivities(launchable, 0)) {
            String packageName = info.activityInfo.packageName;
            if (packageName.equals(getPackageName())) continue;
            String label = info.loadLabel(pm).toString();
            byLabel.put(label + '\n' + packageName, new App(packageName, label));
        }
        return new ArrayList<>(byLabel.values());
    }

    private void filter() {
        String query = input(R.id.search).toLowerCase(Locale.getDefault());
        visible.clear();
        for (App a : all) {
            if (a.label.toLowerCase(Locale.getDefault()).contains(query)) visible.add(a);
        }
        adapter.notifyDataSetChanged();
        for (int i = 0; i < visible.size(); i++) {
            list.setItemChecked(i, enabled.contains(visible.get(i).packageName));
        }
    }
}
