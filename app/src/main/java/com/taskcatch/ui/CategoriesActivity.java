package com.taskcatch.ui;

import android.app.AlertDialog;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import com.taskcatch.R;
import com.taskcatch.nlp.Category;

import java.util.List;

/** Add, edit and delete categories; the NLP engine uses them immediately. */
public class CategoriesActivity extends BaseActivity {
    @Override
    protected void onReady(Bundle state) {
        setContentView(R.layout.activity_list);
        ((TextView) findViewById(R.id.heading)).setText(R.string.categories);
        ((TextView) findViewById(R.id.hint)).setText(R.string.category_hint);
        findViewById(R.id.search).setVisibility(View.GONE);
        click(R.id.add, v -> edit(null));
        reload();
    }

    private void reload() {
        List<Category> categories = app.userData.categories(userId);
        ListView list = findViewById(R.id.list);
        list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, categories));
        list.setOnItemClickListener((parent, view, position, id) -> edit(categories.get(position)));
    }

    private void edit(Category category) {
        View content = getLayoutInflater().inflate(R.layout.dialog_category, null);
        EditText name = content.findViewById(R.id.name);
        EditText keywords = content.findViewById(R.id.keywords);
        if (category != null) {
            name.setText(category.name);
            keywords.setText(category.keywordText());
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setView(content)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (d, which) -> {
                    String newName = name.getText().toString().trim();
                    if (newName.isEmpty() || !app.userData.saveCategory(userId,
                            category == null ? 0 : category.id, newName,
                            keywords.getText().toString().trim())) {
                        toast(R.string.error_category);
                    }
                    reload();
                });
        // The first category is the fallback and cannot be removed.
        if (category != null && category.id != app.userData.categories(userId).get(0).id) {
            dialog.setNeutralButton(R.string.delete, (d, which) -> {
                app.userData.deleteCategory(userId, category.id);
                reload();
            });
        }
        dialog.show();
    }
}
