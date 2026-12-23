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

import docking.DialogComponentProvider;
import ghidra.framework.Application;
import ghidra.util.HelpLocation;
import kb.KbVersion;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;

/** Which GhidraKB this is, and where to read more or get help. */
public final class AboutDialog extends DialogComponentProvider {

    public static final String TITLE = "About GhidraKB";

    /** @param guide opens the help */
    public AboutDialog(Runnable guide) {
        super(TITLE, false, true, true, false); // or the help it opens would be blocked
        setHelpLocation(new HelpLocation("KnowledgeBasePlugin", "About"));
        addWorkPanel(build(guide));
        JButton copy = new JButton("Copy Details");
        copy.setToolTipText("Copy the versions, for reporting a problem");
        copy.addActionListener(e -> {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(details()), null);
            setStatusText("Copied: " + details());
        });
        addButton(copy);
        addDismissButton();
        dismissButton.setText("Close");
        setResizable(false);
    }

    /** What a report of a problem should say. */
    static String details() {
        return "GhidraKB " + KbVersion.get() + ", Ghidra "
                + (Application.isInitialized() ? Application.getApplicationVersion() : "?") + ", Java "
                + System.getProperty("java.version") + ", " + System.getProperty("os.name");
    }

    private JComponent build(Runnable guide) {
        JPanel text = new JPanel();
        text.setLayout(new BoxLayout(text, BoxLayout.Y_AXIS));
        JLabel name = new JLabel("GhidraKB");
        name.setFont(name.getFont().deriveFont(Font.BOLD, name.getFont().getSize2D() + 12f));
        add(text, name);
        JLabel version = new JLabel(KbVersion.label());
        version.setName("about.version");
        version.setForeground(KbTheme.muted());
        add(text, version);
        text.add(Box.createVerticalStrut(10));
        add(text, new JLabel("<html><div width='300'>A Knowledge Base for what you're reversing: pages kept inside "
                + "the program and linked to its code.</div></html>"));
        text.add(Box.createVerticalStrut(10));
        JPanel links = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        links.add(link("Guide", "Open the help", guide));
        links.add(web("What's New", "/blob/main/CHANGELOG.md"));
        links.add(web("Report a Problem", "/issues/new/choose"));
        links.add(web("Project Page", ""));
        add(text, links);
        text.add(Box.createVerticalStrut(10));
        JLabel legal = new JLabel("<html><div width='300'>Free and open source, under the Apache License 2.0. Made by "
                + "the GhidraKB contributors, who aren't affiliated with the NSA or the Ghidra project.</div></html>");
        legal.setForeground(KbTheme.muted());
        legal.setFont(legal.getFont().deriveFont(legal.getFont().getSize2D() - 1f));
        add(text, legal);

        JPanel all = new JPanel(new BorderLayout(20, 0));
        all.setBorder(BorderFactory.createEmptyBorder(16, 18, 10, 22));
        all.add(new JLabel(KbArt.DRAGON.icon(170)), BorderLayout.WEST);
        all.add(text, BorderLayout.CENTER);
        return all;
    }

    private JButton web(String text, String path) {
        String address = WebLinks.PROJECT + path;
        return link(text, address, () -> WebLinks.open(getComponent(), address));
    }

    private static JButton link(String text, String tip, Runnable run) {
        JButton b = new JButton(text);
        b.setToolTipText(tip);
        b.setForeground(KbTheme.accent());
        b.setContentAreaFilled(false);
        b.setBorder(BorderFactory.createEmptyBorder(3, 0, 3, 14));
        b.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        b.addActionListener(e -> run.run());
        return b;
    }

    private static void add(JPanel all, JComponent c) {
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        all.add(c);
    }
}
