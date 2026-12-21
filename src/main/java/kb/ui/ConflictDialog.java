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

import kb.model.KbPage;
import kb.sync.ExternalPage;
import kb.sync.LineDiff;
import kb.sync.MarkdownSyncEngine.Resolution;

import javax.swing.BorderFactory;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.StyleSheet;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.util.List;

/**
 * Asks what to do when a page changed both in Ghidra and in its synced
 * file: shows what differs (title, tags and a line diff of the text) and
 * offers to keep either version, or both.
 */
public final class ConflictDialog {

    private static final String KEEP_GHIDRA = "Keep Ghidra Version";
    private static final String KEEP_FILE = "Keep File Version";
    private static final String KEEP_BOTH = "Keep Both";

    private ConflictDialog() {
    }

    public static Resolution ask(Component parent, KbPage page, ExternalPage file) {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.add(new JLabel("<html>\u201c" + esc(page.getTitle()) + "\u201d changed both in Ghidra and in its "
                + "synced file since the last sync.<br>Which version do you want to keep? <b>Keep Both</b> keeps "
                + "Ghidra's here and adds the file's as a new page beside it.</html>"), BorderLayout.NORTH);
        JEditorPane view = new JEditorPane();
        view.setEditable(false);
        HTMLEditorKit kit = new HTMLEditorKit();
        StyleSheet sheet = new StyleSheet();
        sheet.addRule(css());
        kit.setStyleSheet(sheet);
        view.setEditorKit(kit);
        view.setBackground(KbTheme.background());
        view.setText("<html><body>" + html(page, file) + "</body></html>");
        view.setCaretPosition(0);
        JScrollPane scroll = new JScrollPane(view);
        scroll.setPreferredSize(new Dimension(680, 360));
        scroll.setBorder(BorderFactory.createLineBorder(KbTheme.border()));
        panel.add(scroll, BorderLayout.CENTER);
        Object[] options = { KEEP_GHIDRA, KEEP_FILE, KEEP_BOTH };
        int choice = JOptionPane.showOptionDialog(parent, panel, "Knowledge Base Sync Conflict",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, KEEP_GHIDRA);
        return switch (choice) {
            case 1 -> Resolution.KEEP_FILE;
            case 2 -> Resolution.KEEP_BOTH;
            // Closing the dialog keeps Ghidra's version, which loses nothing
            // from the Program (the file's can still be recovered from the
            // vault's history or trash).
            default -> Resolution.KEEP_GHIDRA;
        };
    }

    /** The differences as HTML: removed lines are only in Ghidra's
     *  version, added lines only in the file's. */
    static String html(KbPage page, ExternalPage file) {
        StringBuilder h = new StringBuilder();
        h.append("<div class='legend'><span class='del'>&nbsp;\u2212 only in Ghidra&nbsp;</span>&nbsp; "
                + "<span class='add'>&nbsp;+ only in the file&nbsp;</span></div>");
        if (!file.getTitle().equals(page.getTitle())) {
            h.append("<div class='meta'>Title: <span class='del'>").append(esc(page.getTitle()))
                    .append("</span> &rarr; <span class='add'>").append(esc(file.getTitle())).append("</span></div>");
        }
        if (!file.getTags().equals(page.getTags())) {
            h.append("<div class='meta'>Tags: <span class='del'>").append(esc(String.join(", ", page.getTags())))
                    .append("</span> &rarr; <span class='add'>").append(esc(String.join(", ", file.getTags())))
                    .append("</span></div>");
        }
        h.append("<pre>");
        List<LineDiff.Line> lines = LineDiff.diff(page.getMarkdownBody(), file.getBody());
        boolean any = false;
        for (LineDiff.Line line : lines) {
            String text = esc(line.text()).isEmpty() ? " " : esc(line.text());
            switch (line.kind()) {
                case REMOVED -> {
                    h.append("<span class='del'>\u2212 ").append(text).append("</span>\n");
                    any = true;
                }
                case ADDED -> {
                    h.append("<span class='add'>+ ").append(text).append("</span>\n");
                    any = true;
                }
                default -> h.append("<span class='same'>&nbsp; ").append(text).append("</span>\n");
            }
        }
        h.append("</pre>");
        if (!any) {
            h.append("<div class='meta'>The text is the same in both.</div>");
        }
        return h.toString();
    }

    private static String css() {
        java.awt.Font ui = KbTheme.uiFont();
        java.awt.Font mono = KbTheme.monoFont();
        float del = 0f;
        float add = 135f;
        return "body { font-family: '" + ui.getFamily() + "'; font-size: " + ui.getSize() + "pt; color: "
                + KbTheme.hex(KbTheme.foreground()) + "; margin: 6px; }\n"
                + "pre { font-family: '" + mono.getFamily() + "'; font-size: " + mono.getSize() + "pt; margin: 0; }\n"
                + ".legend { color: " + KbTheme.hex(KbTheme.muted()) + "; margin-bottom: 6px; }\n"
                + ".meta { margin-bottom: 4px; }\n"
                + ".same { color: " + KbTheme.hex(KbTheme.muted()) + "; }\n"
                + ".del { background-color: " + KbTheme.hex(KbTheme.hueBackground(del)) + "; color: "
                + KbTheme.hex(KbTheme.hueStrong(del)) + "; }\n"
                + ".add { background-color: " + KbTheme.hex(KbTheme.hueBackground(add)) + "; color: "
                + KbTheme.hex(KbTheme.hueStrong(add)) + "; }\n";
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
