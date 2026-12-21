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
package kb.model;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ticking task items ("- [ ] ..." / "- [x] ...") in page markdown. */
public final class TaskLists {

    private static final Pattern TASK_LINE =
            Pattern.compile("^((?:[ \\t]*>[ ]?)*[ \\t]*(?:[-*+]|\\d{1,9}[.)])\\s+\\[)([ xX])(\\].*)$", Pattern.DOTALL); // DOTALL: keep a trailing \r

    /** How many of a page's tasks are ticked. */
    public record Progress(int done, int total) {
        public int open() {
            return total - done;
        }

        public Progress plus(Progress other) {
            return new Progress(done + other.done, total + other.total);
        }
    }

    private TaskLists() {
    }

    /** Counts the task items in markdown, skipping fenced code blocks. */
    public static Progress count(String markdown) {
        if (markdown == null || markdown.isEmpty()) {
            return new Progress(0, 0);
        }
        int done = 0;
        int total = 0;
        boolean inFence = false;
        for (String line : markdown.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                inFence = !inFence;
                continue;
            }
            if (inFence) {
                continue;
            }
            Matcher m = TASK_LINE.matcher(line);
            if (m.matches()) {
                total++;
                if (!m.group(2).equals(" ")) {
                    done++;
                }
            }
        }
        return new Progress(done, total);
    }

    /**
     * Flips the task on line {@code lineIndex} (0-based, counting "\n"
     * line breaks) between open and done. Returns the markdown unchanged
     * if that line isn't a task item -- e.g. the page changed since it was
     * rendered.
     */
    public static String toggle(String markdown, int lineIndex) {
        if (markdown == null || lineIndex < 0) {
            return markdown;
        }
        int start = 0;
        for (int i = 0; i < lineIndex; i++) {
            int nl = markdown.indexOf('\n', start);
            if (nl < 0) {
                return markdown;
            }
            start = nl + 1;
        }
        int end = markdown.indexOf('\n', start);
        if (end < 0) {
            end = markdown.length();
        }
        String line = markdown.substring(start, end);
        Matcher m = TASK_LINE.matcher(line);
        if (!m.matches()) {
            return markdown;
        }
        String mark = m.group(2).equals(" ") ? "x" : " ";
        return markdown.substring(0, start) + m.group(1) + mark + m.group(3) + markdown.substring(end);
    }
}
