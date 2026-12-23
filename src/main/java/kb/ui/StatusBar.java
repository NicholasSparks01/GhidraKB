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

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;

import ghidra.framework.Application;
import kb.KbVersion;

/** The strip along the bottom of the panel: how many pages there are,
 *  whether (and where) the Knowledge Base syncs to a folder, and which
 *  GhidraKB this is. */
public class StatusBar extends JPanel {

    private final JLabel left = new JLabel(" ");
    private final JLabel right = new JLabel(" ");
    private final JLabel version = new JLabel(KbVersion.label());
    private String syncText = " ";
    private boolean syncing;
    private int pages;
    private int newer;

    public StatusBar() {
        super(new BorderLayout(12, 0));
        add(left, BorderLayout.WEST);
        JPanel end = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        end.setOpaque(false);
        end.add(right);
        version.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 0));
        version.setToolTipText("GhidraKB " + KbVersion.get() + " on Ghidra "
                + (Application.isInitialized() ? Application.getApplicationVersion() : "?")
                + " -- please say so when reporting a problem");
        end.add(version);
        add(end, BorderLayout.EAST);
        applyTheme();
    }

    public void setPageCount(int pages) {
        this.pages = pages;
        showPages();
    }

    /** @param newer how many pages only a later GhidraKB can read */
    public void setNewerPages(int newer) {
        this.newer = newer;
        showPages();
    }

    private void showPages() {
        String text = pages == 1 ? "1 page" : pages + " pages";
        left.setText(newer == 0 ? text : text + ", and " + newer + " that " + (newer == 1 ? "needs" : "need")
                + " a newer GhidraKB");
        left.setToolTipText(newer == 0 ? null : "Saved by a newer GhidraKB in a way this one can't read. They're "
                + "left as they are. Update GhidraKB to see them; until then, syncing with a folder is paused.");
    }

    public void setNoProgram() {
        left.setText("No program open");
        left.setToolTipText(null);
        right.setText(" ");
        right.setToolTipText(null);
    }

    /** @param folder the sync folder, or null when sync is off */
    public void setSyncFolder(String folder) {
        if (folder == null || folder.isBlank()) {
            right.setText("Sync off");
            right.setToolTipText("Use the Sync Folder button to keep pages in a folder of markdown files");
        } else {
            String name = java.nio.file.Paths.get(folder).getFileName() == null ? folder
                    : java.nio.file.Paths.get(folder).getFileName().toString();
            right.setText("Synced with " + name);
            right.setToolTipText(folder);
        }
        syncText = right.getText();
        showSyncing();
    }

    /** While a sync pass runs in the background. */
    public void setSyncing(boolean running) {
        syncing = running;
        showSyncing();
    }

    private void showSyncing() {
        if (syncText.startsWith("Synced with ")) {
            right.setText(syncing ? "Syncing with " + syncText.substring("Synced with ".length()) + "\u2026"
                    : syncText);
        }
    }

    @Override
    public void updateUI() {
        super.updateUI();
        applyTheme();
    }

    private void applyTheme() {
        if (left == null) {
            return;
        }
        Font small = KbTheme.uiFont().deriveFont(Font.PLAIN, KbTheme.uiFont().getSize2D() - 1f);
        left.setFont(small);
        right.setFont(small);
        version.setFont(small);
        left.setForeground(KbTheme.muted());
        right.setForeground(KbTheme.muted());
        version.setForeground(KbTheme.muted());
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, KbTheme.border()),
                BorderFactory.createEmptyBorder(3, 10, 3, 10)));
    }
}
