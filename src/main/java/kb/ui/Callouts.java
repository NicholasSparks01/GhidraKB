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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Callouts: Obsidian's {@code > [!warning] Title} blocks. The kinds and
 * their aliases are Obsidian's, so pages read the same in a synced vault;
 * an unknown kind shows as a note with the kind as its title.
 */
public final class Callouts {

    /** A callout kind: CSS name, default title, a glyph and a hue. */
    public record Kind(String name, String title, String glyph, float hue) {
    }

    private static final Map<String, Kind> KINDS = new LinkedHashMap<>();

    private static void add(Kind kind, String... aliases) {
        KINDS.put(kind.name(), kind);
        for (String a : aliases) {
            KINDS.put(a, kind);
        }
    }

    static {
        add(new Kind("note", "Note", "\u270E", 212));
        add(new Kind("abstract", "Abstract", "\u2630", 190), "summary", "tldr");
        add(new Kind("info", "Info", "\u2139", 205));
        add(new Kind("todo", "Todo", "\u2610", 220));
        add(new Kind("tip", "Tip", "\u2605", 170), "hint", "important");
        add(new Kind("success", "Success", "\u2713", 135), "check", "done");
        add(new Kind("question", "Question", "?", 42), "help", "faq");
        add(new Kind("warning", "Warning", "\u26A0", 30), "caution", "attention");
        add(new Kind("failure", "Failure", "\u2717", 0), "fail", "missing");
        add(new Kind("danger", "Danger", "\u26A1", 355), "error");
        add(new Kind("bug", "Bug", "\u2731", 345));
        add(new Kind("example", "Example", "\u25B8", 272));
        add(new Kind("quote", "Quote", "\u201C", 220), "cite");
    }

    /** "[!kind]" with an optional fold marker (+/-, ignored) and title. */
    private static final Pattern HEADER = Pattern.compile("^\\[!([A-Za-z][\\w-]*)\\][+-]?\\s*(.*)$");

    /** A parsed callout header line. */
    public record Header(Kind kind, String title) {
    }

    private Callouts() {
    }

    /** The distinct kinds (for the stylesheet). */
    public static List<Kind> kinds() {
        return KINDS.values().stream().distinct().toList();
    }

    /** Parses the first line of a quote (with "> " removed) as a callout
     *  header; null if it isn't one. */
    public static Header parse(String firstLine) {
        Matcher m = HEADER.matcher(firstLine.trim());
        if (!m.matches()) {
            return null;
        }
        String raw = m.group(1).toLowerCase(Locale.ROOT);
        Kind kind = KINDS.get(raw);
        String title = m.group(2).trim();
        if (kind == null) {
            kind = KINDS.get("note");
            if (title.isEmpty()) {
                title = Character.toUpperCase(raw.charAt(0)) + raw.substring(1);
            }
        }
        return new Header(kind, title.isEmpty() ? kind.title() : title);
    }
}
