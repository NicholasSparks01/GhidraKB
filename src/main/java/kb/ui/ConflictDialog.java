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
import kb.sync.MarkdownSyncEngine.Resolution;

import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Component;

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
        panel.add(new JLabel("<html>\u201c" + DiffView.esc(page.getTitle()) + "\u201d changed both in Ghidra and in its "
                + "synced file since the last sync.<br>Which version do you want to keep? <b>Keep Both</b> keeps "
                + "Ghidra's here and adds the file's as a new page beside it.</html>"), BorderLayout.NORTH);
        DiffView view = new DiffView(680, 360);
        view.show(html(page, file));
        panel.add(view.component(), BorderLayout.CENTER);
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
        return DiffView.legend("only in Ghidra", "only in the file")
                + DiffView.field("Title", page.getTitle(), file.getTitle())
                + DiffView.field("Tags", String.join(", ", page.getTags()), String.join(", ", file.getTags()))
                + DiffView.lines(page.getMarkdownBody(), file.getBody(), false);
    }
}
