package com.taskcatch.nlp;

import java.util.ArrayList;
import java.util.List;

public final class Category {
    public final long id;
    public final String name;
    public final List<String> keywords;

    public Category(long id, String name, String commaSeparatedKeywords) {
        this.id = id;
        this.name = name;
        this.keywords = new ArrayList<>();
        for (String word : commaSeparatedKeywords.split(",")) {
            if (!word.trim().isEmpty()) keywords.add(word.trim());
        }
    }

    public String keywordText() { return String.join(",", keywords); }

    @Override
    public String toString() { return name; }
}
