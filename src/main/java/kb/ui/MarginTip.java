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

import kb.mentions.MentionIndex.Mark;

import java.util.List;

/** What hovering over a margin icon says: the pages it stands for. */
public final class MarginTip {

    private static final int MOST = 8;

    private MarginTip() {
    }

    /** As HTML, or null for none. */
    public static String of(List<Mark> marks) {
        return marks.isEmpty() ? null : "<html>" + lines(marks);
    }

    /** The same to go inside other HTML (the Listing puts everything about
     *  one spot into one tip). */
    public static String lines(List<Mark> marks) {
        StringBuilder html = new StringBuilder("Knowledge Base:");
        for (Mark m : marks.subList(0, Math.min(MOST, marks.size()))) {
            String title = m.page().getTitle();
            html.append("<br>&nbsp;&nbsp;<b>")
                    .append(MarkdownRenderer.escapeHtml(title == null || title.isBlank() ? "(untitled)" : title))
                    .append("</b>").append(m.function() ? " &ndash; about this function" : "");
        }
        if (marks.size() > MOST) {
            html.append("<br>&nbsp;&nbsp;and ").append(marks.size() - MOST).append(" more");
        }
        return html.append("<br><i>Double-click to open</i>").toString();
    }
}
