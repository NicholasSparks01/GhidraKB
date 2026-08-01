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
 * hand in Obsidian doesn't break parsing. Unrecognized keys are ignored
 * rather than rejected, so a user hand-adding their own frontmatter fields
 * doesn't break the round-trip -- those fields just won't survive a
 * rewrite, which is an acceptable, easily-noticed tradeoff for not having
 * to implement a generic passthrough for arbitrary keys.
 */
public class MarkdownFrontmatter {

    public String id;
    public List<String> tags = new ArrayList<>();
    public String created;
    public String modified;
    public String modifiedBy;
    public String body = "";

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
        int i = 0;
        while (i < lines.length) {
            String trimmed = lines[i].trim();
            int colon = trimmed.indexOf(':');
            if (trimmed.isEmpty() || colon < 0) {
                i++;
                continue;
            }
            String key = trimmed.substring(0, colon).trim();
            String value = trimmed.substring(colon + 1).trim();

            if (value.isEmpty()) {
                List<String> items = new ArrayList<>();
                int j = i + 1;
                while (j < lines.length && lines[j].trim().startsWith("-")) {
                    items.add(stripQuotes(lines[j].trim().substring(1).trim()));
                    j++;
                }
                if ("tags".equalsIgnoreCase(key)) {
                    fm.tags = items;
                }
                i = j;
                continue;
            }

            switch (key.toLowerCase()) {
                case "id" -> fm.id = stripQuotes(value);
                case "tags" -> fm.tags = parseInlineList(value);
                case "created" -> fm.created = stripQuotes(value);
                case "modified" -> fm.modified = stripQuotes(value);
                case "modifiedby" -> fm.modifiedBy = stripQuotes(value);
                default -> { /* unrecognized key -- ignore */ }
            }
            i++;
        }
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
        sb.append("---\n");
        sb.append(body == null ? "" : body);
        return sb.toString();
    }
}
