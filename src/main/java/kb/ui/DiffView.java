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

import kb.sync.LineDiff;

import javax.swing.BorderFactory;
import javax.swing.JEditorPane;
import javax.swing.JScrollPane;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.StyleSheet;
import java.awt.Dimension;
import java.util.List;

/**
 * Shows what differs between two texts, line by line. Used for sync conflicts,
 * a page's history and what agents propose. Characters that can't be seen are
 * spelled out, so that nothing gets by unnoticed.
 */
final class DiffView {

    /** Unchanged lines kept around each change; more are folded. */
    private static final int AROUND = 3;

    private final JEditorPane view = new JEditorPane();
    private final JScrollPane scroll = new JScrollPane(view);

    DiffView(int width, int height) {
        view.setEditable(false);
        scroll.setPreferredSize(new Dimension(width, height));
        scroll.setBorder(BorderFactory.createLineBorder(KbTheme.border()));
    }

    JScrollPane component() {
        return scroll;
    }

    void show(String html) {
        // Anew each time: the theme can have changed.
        HTMLEditorKit kit = new HTMLEditorKit();
        StyleSheet sheet = new StyleSheet();
        sheet.addRule(css());
        kit.setStyleSheet(sheet);
        view.setEditorKit(kit);
        view.setBackground(KbTheme.background());
        view.setText("<html><body>" + html + "</body></html>");
        view.setCaretPosition(0);
    }

    /** What the colors mean. */
    static String legend(String removed, String added) {
        return "<div class='legend'><span class='del'>&nbsp;\u2212 " + esc(removed) + "&nbsp;</span>&nbsp; "
                + "<span class='add'>&nbsp;+ " + esc(added) + "&nbsp;</span></div>";
    }

    /** "Title: old -> new", or nothing if they're the same. */
    static String field(String name, String before, String after) {
        return before.equals(after) ? "" : "<div class='meta'>" + esc(name) + ": <span class='del'>"
                + esc(visible(before)) + "</span> &rarr; <span class='add'>" + esc(visible(after)) + "</span></div>";
    }

    /** @param fold leave out unchanged lines far from any change */
    static String lines(String before, String after, boolean fold) {
        List<LineDiff.Line> lines = LineDiff.diff(before, after);
        boolean[] shown = new boolean[lines.size()];
        boolean any = false;
        for (int i = 0; i < shown.length; i++) {
            if (lines.get(i).kind() != LineDiff.Kind.SAME) {
                any = true;
                for (int k = Math.max(0, i - AROUND); k <= Math.min(shown.length - 1, i + AROUND); k++) {
                    shown[k] = true;
                }
            }
        }
        StringBuilder h = new StringBuilder("<div class='text'>");
        for (int i = 0; i < shown.length; i++) {
            if (fold && any && !shown[i]) {
                int from = i;
                while (i + 1 < shown.length && !shown[i + 1]) {
                    i++;
                }
                int count = i - from + 1;
                if (count > 1) {
                    h.append("<div class='fold'>&nbsp; \u2026 ").append(count).append(" unchanged lines</div>");
                    continue;
                }
            }
            LineDiff.Line line = lines.get(i);
            String text = spaced(esc(visible(line.text())));
            switch (line.kind()) {
                case REMOVED -> h.append("<div class='del'>\u2212 ").append(text).append("</div>");
                case ADDED -> h.append("<div class='add'>+ ").append(text).append("</div>");
                default -> h.append("<div class='same'>&nbsp; ").append(text).append("</div>");
            }
        }
        h.append("</div>");
        return any ? h.toString() : h + "<div class='meta'>The text is the same in both.</div>";
    }

    private static String css() {
        java.awt.Font ui = KbTheme.uiFont();
        java.awt.Font mono = KbTheme.monoFont();
        float del = 0f;
        float add = 135f;
        return "body { font-family: '" + ui.getFamily() + "'; font-size: " + ui.getSize() + "pt; color: "
                + KbTheme.hex(KbTheme.foreground()) + "; margin: 6px; }\n"
                + ".text { font-family: '" + mono.getFamily() + "'; font-size: " + mono.getSize() + "pt; margin: 0; }\n"
                + ".legend { color: " + KbTheme.hex(KbTheme.muted()) + "; margin-bottom: 6px; }\n"
                + ".meta { margin-bottom: 4px; }\n"
                + ".same, .fold { color: " + KbTheme.hex(KbTheme.muted()) + "; }\n"
                + ".del { background-color: " + KbTheme.hex(KbTheme.hueBackground(del)) + "; color: "
                + KbTheme.hex(KbTheme.hueStrong(del)) + "; }\n"
                + ".add { background-color: " + KbTheme.hex(KbTheme.hueBackground(add)) + "; color: "
                + KbTheme.hex(KbTheme.hueStrong(add)) + "; }\n";
    }

    /** Spaces as they are: HTML would run them together. */
    private static String spaced(String s) {
        String t = s.replace("\t", "    ").replace("  ", "&nbsp; ");
        return t.startsWith(" ") ? "&nbsp;" + t.substring(1) : t;
    }

    /** With what can't be seen spelled out: control characters, zero-width
     *  ones, and those that change the direction of the text. */
    static String visible(String s) {
        if (s == null || s.chars().allMatch(c -> c >= ' ' && c < 127 || c == '\n' || c == '\t')) {
            return s;
        }
        StringBuilder b = new StringBuilder();
        s.codePoints().forEach(c -> {
            boolean hidden = switch (Character.getType(c)) {
                case Character.CONTROL -> c != '\n' && c != '\t';
                case Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SURROGATE,
                        Character.PRIVATE_USE, Character.UNASSIGNED -> true;
                default -> false;
            };
            if (hidden) {
                b.append(String.format("[U+%04X]", c));
            } else {
                b.appendCodePoint(c);
            }
        });
        return b.toString();
    }

    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
