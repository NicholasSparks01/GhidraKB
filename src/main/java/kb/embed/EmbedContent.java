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
package kb.embed;

import kb.model.KbReference;

import java.util.ArrayList;
import java.util.List;

/**
 * What an embed shows: lines of code, or a table of fields.
 *
 * @param link what the heading links to; null if there's nothing to link to
 * @param title the heading: the function's or type's name
 * @param detail a few words after the title ("decompiled", "24 bytes")
 * @param columns a table's column names, or null for lines of code
 * @param rows each line's text; for a table, one span per cell
 * @param more how many further lines were left out
 * @param problem why there's nothing to show, or null
 * @param pending still being read; {@code rows} is empty
 */
public record EmbedContent(KbReference link, String title, String detail, List<String> columns,
        List<List<Span>> rows, int more, String problem, boolean pending) {

    public enum Style {
        PLAIN, KEYWORD, COMMENT, TYPE, FUNCTION, CONSTANT, GLOBAL, ADDRESS
    }

    /** A stretch of text in one style, linking to {@code link} if set. */
    public record Span(String text, Style style, KbReference link) {
        public Span(String text, Style style) {
            this(text, style, null);
        }
    }

    public static EmbedContent problem(KbReference link, String title, String problem) {
        return new EmbedContent(link, title, "", null, List.of(), 0, problem, false);
    }

    public static EmbedContent pending(Embed embed) {
        return new EmbedContent(null, embed.target(), "", null, List.of(), 0, null, true);
    }

    /** The content as plain text lines, a table's columns lined up. */
    public List<String> textLines() {
        List<String> lines = new ArrayList<>();
        for (List<Span> row : alignedRows()) {
            StringBuilder sb = new StringBuilder();
            for (Span s : row) {
                sb.append(s.text());
            }
            lines.add(sb.toString().stripTrailing());
        }
        return lines;
    }

    /** The rows as lines of text: a table's cells padded to line up (its
     *  column names left out), code as it is. */
    public List<List<Span>> alignedRows() {
        if (columns == null) {
            return rows;
        }
        int[] width = new int[columns.size()];
        for (List<Span> row : rows) {
            for (int c = 0; c < row.size(); c++) {
                width[c] = Math.max(width[c], row.get(c).text().length());
            }
        }
        List<List<Span>> result = new ArrayList<>();
        for (List<Span> row : rows) {
            List<Span> line = new ArrayList<>();
            for (int c = 0; c < row.size(); c++) {
                Span s = row.get(c);
                line.add(s);
                if (c < row.size() - 1) {
                    line.add(new Span(" ".repeat(width[c] - s.text().length() + 2), Style.PLAIN));
                }
            }
            result.add(line);
        }
        return result;
    }
}
