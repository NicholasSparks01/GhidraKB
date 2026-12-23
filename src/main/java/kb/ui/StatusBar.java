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
import java.awt.Cursor;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

import ghidra.framework.Application;
import kb.KbVersion;

/** The strip along the bottom of the panel: how many pages there are,
 *  whether (and where) the Knowledge Base syncs to a folder, and which
 *  GhidraKB this is. */
public class StatusBar extends JPanel {

    private final JLabel left = new JLabel(" ");
    private final JLabel right = new JLabel(" ");
    private final JLabel agents = new JLabel();
    private final JLabel proposals = new JLabel();
    private final JLabel version = new JLabel(KbVersion.label());
    private String syncText = " ";
    private boolean syncing;
    private int pages;
    private int newer;

    /** @param openAgents run when the note about agents is clicked
     *  @param openProposals run when the number of proposals is
     *  @param openAbout run when the version is */
    public StatusBar(Runnable openAgents, Runnable openProposals, Runnable openAbout) {
        super(new BorderLayout(12, 0));
        clickable(agents, openAgents);
        clickable(proposals, openProposals);
        proposals.setName("status.proposals");
        add(left, BorderLayout.WEST);
        JPanel end = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        end.setOpaque(false);
        end.add(proposals);
        end.add(agents);
        end.add(right);
        clickable(version, openAbout);
        version.setVisible(true);
        version.setName("status.version");
        version.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 0));
        version.setToolTipText("GhidraKB " + KbVersion.get() + " on Ghidra "
                + (Application.isInitialized() ? Application.getApplicationVersion() : "?")
                + ". Click for more.");
        end.add(version);
        add(end, BorderLayout.EAST);
        applyTheme();
    }

    private static void clickable(JLabel label, Runnable run) {
        label.setVisible(false);
        label.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 12));
        label.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        label.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                run.run();
            }
        });
    }

    /** @param waiting how many proposals from agents there are to decide on */
    public void setProposals(int waiting) {
        proposals.setText(waiting + " to review");
        proposals.setVisible(waiting > 0);
        proposals.setToolTipText("AI agents have proposed changes to this Knowledge Base. Click to decide on them.");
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

    /** @param text whether agents have access; null if that's off
     *  @param problem why it doesn't work, or null */
    public void setAgents(String text, String problem) {
        agents.setText(text);
        agents.setVisible(text != null);
        agents.setToolTipText(problem != null ? problem : "AI agents on this computer that have the token have "
                + "access to the Knowledge Base of every open program. Click to see what they ask, or to turn it off.");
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
        agents.setFont(small);
        agents.setForeground(KbTheme.accent());
        proposals.setFont(small.deriveFont(Font.BOLD));
        proposals.setForeground(KbTheme.accent());
        left.setForeground(KbTheme.muted());
        right.setForeground(KbTheme.muted());
        version.setForeground(KbTheme.muted());
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, KbTheme.border()),
                BorderFactory.createEmptyBorder(3, 10, 3, 10)));
    }
}
