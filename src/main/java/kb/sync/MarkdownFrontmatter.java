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
package kb.sync;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Hand-rolled parser/writer for the small, flat frontmatter block this
 * plugin writes at the top of each synced markdown file:
 *
 * <pre>
 * ---
 * id: 3f9e2a1b-44cd-4b21-9876-1234567890ab
 * tags: [Untriaged, networking]
 * created: 2026-06-20T14:32:00Z
 * modified: 2026-06-21T09:15:00Z
 * modifiedBy: alice
 * ---
 * body...
 * </pre>
 *
 * Not a general YAML parser -- the schema is small and flat enough that a
 * real YAML library would be a dependency-bundling exercise for no real
 * benefit. {@code tags} is the one list-valued field; both Obsidian's
 * inline (<code>[a, b]</code>) and block (<code>- a</code> / <code>- b</code>)
 * list forms are accepted when reading, so a user reformatting tags by
 * hand in Obsidian doesn't break parsing.
 *
 * Every other top-level entry (Obsidian properties such as {@code aliases},
 * {@code cssclasses}, or anything a user or plugin adds) is kept verbatim in
 * {@link #extraLines}, together with its indented / list continuation
 * lines, and written back unchanged by {@link #render}. Those entries are
 * never interpreted, so any YAML shape survives the round trip without this
 * class having to understand it. They live only in the file -- they are not
 * stored in the Program.
 */
public class MarkdownFrontmatter {

    public String id;
    public List<String> tags = new ArrayList<>();
    public String created;
    public String modified;
    public String modifiedBy;
    public String body = "";
    /** Unrecognized frontmatter entries, verbatim, one line per element
     *  (without line terminators), in their original order. */
    public List<String> extraLines = new ArrayList<>();

    private static final Set<String> KNOWN_KEYS =
            Set.of("id", "tags", "created", "modified", "modifiedby");

    /** Never returns null. If content has no recognizable frontmatter
     *  block (missing, or an opening "---" with no closing one), the
     *  whole input is treated as the body -- the safe fallback, since
     *  misreading content as frontmatter risks silently dropping it. */
    public static MarkdownFrontmatter parse(String content) {
        MarkdownFrontmatter fm = new MarkdownFrontmatter();
        if (content == null) {
            return fm;
        }
        int firstNewline = content.indexOf('\n');
        String firstLine = (firstNewline < 0 ? content : content.substring(0, firstNewline)).trim();
        if (!firstLine.equals("---") || firstNewline < 0) {
            fm.body = content;
            return fm;
        }

        int searchFrom = firstNewline + 1;
        int closeStart = -1;
        int closeEnd = -1;
        while (true) {
            int lineEnd = content.indexOf('\n', searchFrom);
            String line = (lineEnd < 0 ? content.substring(searchFrom) : content.substring(searchFrom, lineEnd)).trim();
            if (line.equals("---")) {
                closeStart = searchFrom;
                closeEnd = lineEnd < 0 ? content.length() : lineEnd + 1;
                break;
            }
            if (lineEnd < 0) {
                break;
            }
            searchFrom = lineEnd + 1;
        }
        if (closeStart < 0) {
            fm.body = content;
            return fm;
        }

        parseBlock(content.substring(firstNewline + 1, closeStart), fm);
        fm.body = content.substring(closeEnd);
        return fm;
    }

    private static void parseBlock(String block, MarkdownFrontmatter fm) {
        String[] lines = block.split("\n", -1);
        for (int k = 0; k < lines.length; k++) {
            lines[k] = stripCr(lines[k]);
        }
        int i = 0;
        while (i < lines.length) {
            String line = lines[i];
            if (line.isBlank()) {
                i++;
                continue;
            }
            // The entry runs until the next top-level line: everything
            // indented or starting with "-" belongs to it (block lists,
            // nested maps, multi-line scalars), including blank lines that
            // sit between such continuation lines.
            int end = i + 1;
            while (end < lines.length) {
                if (isContinuation(lines[end])) {
                    end++;
                    continue;
                }
                if (lines[end].isBlank()) {
                    int next = end;
                    while (next < lines.length && lines[next].isBlank()) {
                        next++;
                    }
                    if (next < lines.length && isContinuation(lines[next])) {
                        end = next;
                        continue;
                    }
                }
                break;
            }

            String trimmed = line.trim();
            int colon = trimmed.indexOf(':');
            boolean topLevel = !Character.isWhitespace(line.charAt(0));
            String key = colon < 0 ? null : trimmed.substring(0, colon).trim();
            if (!topLevel || key == null || !KNOWN_KEYS.contains(key.toLowerCase())) {
                for (int k = i; k < end; k++) {
                    fm.extraLines.add(lines[k]);
                }
                i = end;
                continue;
            }

            String value = trimmed.substring(colon + 1).trim();
            if (value.isEmpty()) {
                if ("tags".equalsIgnoreCase(key)) {
                    List<String> items = new ArrayList<>();
                    for (int k = i + 1; k < end; k++) {
                        String item = lines[k].trim();
                        if (item.startsWith("-")) {
                            String tag = stripQuotes(item.substring(1).trim());
                            if (!tag.isEmpty()) {
                                items.add(tag);
                            }
                        }
                    }
                    fm.tags = items;
                }
                i = end;
                continue;
            }
            switch (key.toLowerCase()) {
                case "id" -> fm.id = stripQuotes(value);
                case "tags" -> fm.tags = parseInlineList(value);
                case "created" -> fm.created = stripQuotes(value);
                case "modified" -> fm.modified = stripQuotes(value);
                case "modifiedby" -> fm.modifiedBy = stripQuotes(value);
                default -> { /* unreachable: KNOWN_KEYS checked above */ }
            }
            i = end;
        }
    }

    private static boolean isContinuation(String line) {
        return !line.isBlank() && (Character.isWhitespace(line.charAt(0)) || line.startsWith("-"));
    }

    private static String stripCr(String line) {
        return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
    }

    private static List<String> parseInlineList(String value) {
        String inner = value;
        if (inner.startsWith("[") && inner.endsWith("]")) {
            inner = inner.substring(1, inner.length() - 1);
        }
        List<String> result = new ArrayList<>();
        if (inner.isBlank()) {
            return result;
        }
        for (String part : inner.split(",")) {
            String t = stripQuotes(part.trim());
            if (!t.isEmpty()) {
                result.add(t);
            }
        }
        return result;
    }

    private static String stripQuotes(String s) {
        if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\""))
                || (s.startsWith("'") && s.endsWith("'")))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    public String render() {
        StringBuilder sb = new StringBuilder();
        sb.append("---\n");
        if (id != null) {
            sb.append("id: ").append(id).append('\n');
        }
        sb.append("tags: [").append(String.join(", ", tags)).append("]\n");
        if (created != null) {
            sb.append("created: ").append(created).append('\n');
        }
        if (modified != null) {
            sb.append("modified: ").append(modified).append('\n');
        }
        if (modifiedBy != null) {
            sb.append("modifiedBy: ").append(modifiedBy).append('\n');
        }
        for (String extra : extraLines) {
            sb.append(extra).append('\n');
        }
        sb.append("---\n");
        sb.append(body == null ? "" : body);
        return sb.toString();
    }
}
