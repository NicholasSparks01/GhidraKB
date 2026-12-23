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

import static kb.ui.MarkdownRenderer.escapeHtml;

/**
 * What the panel shows for a program that has no pages yet: what this is, and the
 * ways to start. Each is a link, {@code kb-start://<way>}.
 */
public final class WelcomeRenderer {

    public static final String SCHEME = "kb-start://";

    /** Ways to start; the names are the links' targets. */
    public enum Way {
        FUNCTION, PAGE, FOLDER, AGENT, HELP
    }

    private WelcomeRenderer() {
    }

    /** @param function the one at the cursor, or null */
    public static String html(String function) {
        StringBuilder h = new StringBuilder("<div class='welcome'>");
        h.append("<p>").append(KbArt.BOOK.html(96)).append("</p>");
        h.append("<p class='welcome-title'>Start your Knowledge Base</p>");
        h.append("<p class='muted'>What you find out about this program, kept inside it and linked to its code.</p>");
        h.append("<table class='rows' width='100%' cellspacing='0' cellpadding='6'>");
        if (function != null) {
            row(h, Way.FUNCTION, "Write about " + function, "The function at the cursor, with headings to fill in");
        }
        row(h, Way.PAGE, "Write the first page", "Blank, or from a template");
        row(h, Way.FOLDER, "Use a folder of markdown files", "Such as an Obsidian vault. Changes go both ways");
        row(h, Way.AGENT, "Connect an AI agent", "It can read your pages and suggest changes, if you let it");
        h.append("</table>");
        h.append("<p class='muted'>While you write, type <code>[[</code> to link to a function, type, address or page. "
                + "Such links follow when something is renamed.</p>");
        h.append("<p><a href='").append(SCHEME).append(Way.HELP).append("'>What else it can do</a></p>");
        return h.append("</div>").toString();
    }

    private static void row(StringBuilder h, Way way, String title, String text) {
        h.append("<tr><td class='row'><a href='").append(SCHEME).append(way).append("'><b>")
                .append(escapeHtml(title)).append("</b></a><br><span class='muted'>").append(escapeHtml(text))
                .append("</span></td></tr>");
    }
}
