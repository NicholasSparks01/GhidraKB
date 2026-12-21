/*
 * Copyright 2026 GhidraKB contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package kb.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The page tree's search box, parsed: {@code tag:name} terms (quoted if the
 * tag has spaces: {@code tag:"to do"}) that a page must all have, and the
 * remaining free text to look for in titles, bodies and tags.
 */
public record PageQuery(List<String> tags, String text) {

    private static final Pattern TAG_TERM = Pattern.compile("(?i)\\btag:(\"([^\"]*)\"|(\\S+))");

    public static PageQuery parse(String input) {
        String s = input == null ? "" : input;
        List<String> tags = new ArrayList<>();
        Matcher m = TAG_TERM.matcher(s);
        StringBuilder rest = new StringBuilder();
        int last = 0;
        while (m.find()) {
            String tag = m.group(2) != null ? m.group(2) : m.group(3);
            if (!tag.isBlank()) {
                tags.add(tag.trim().toLowerCase(Locale.ROOT));
            }
            rest.append(s, last, m.start()).append(' ');
            last = m.end();
        }
        rest.append(s.substring(last));
        return new PageQuery(List.copyOf(tags), rest.toString().trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT));
    }

    /** The search-box term for a tag, quoted when it contains spaces. */
    public static String tagToken(String tag) {
        String t = tag.trim();
        return t.matches(".*\\s.*") ? "tag:\"" + t + "\"" : "tag:" + t;
    }

    public boolean isEmpty() {
        return tags.isEmpty() && text.isEmpty();
    }

    /** True if the page has every tag term (case-insensitively). */
    public boolean matchesTags(List<String> pageTags) {
        for (String wanted : tags) {
            if (pageTags.stream().noneMatch(t -> t.trim().equalsIgnoreCase(wanted))) {
                return false;
            }
        }
        return true;
    }
}
