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
import kb.storage.PageHistory.Version;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.ListSelectionModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * A page's versions, newest first, what changed in or since each, and a button
 * to go back to one.
 */
public final class HistoryDialog extends JPanel {

    private final KbPage now;
    private final List<Version> versions;
    private final JList<Version> list;
    private final DiffView diff = new DiffView(620, 380);
    private final JCheckBox sinceThen = new JCheckBox("Compare with the page as it is now", true);
    private final JButton restore = new JButton("Restore This Version");

    /** @param versions newest first, without the page as it is now */
    HistoryDialog(KbPage now, List<Version> versions) {
        super(new BorderLayout(8, 8));
        this.now = now;
        this.versions = versions;
        list = new JList<>(versions.toArray(Version[]::new));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        SimpleDateFormat date = new SimpleDateFormat("MMM d, yyyy 'at' HH:mm");
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean selected,
                    boolean focused) {
                Version v = (Version) value;
                super.getListCellRendererComponent(l, "<html>" + (v.when() <= 0 ? "Date unknown"
                        : date.format(new Date(v.when()))) + "<br><small>" + DiffView.esc(v.author())
                        + "</small></html>", index, selected, focused);
                setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 12));
                return this;
            }
        });
        list.addListSelectionListener(e -> update());
        sinceThen.addActionListener(e -> update());
        restore.setToolTipText("Give the page this version's text and tags. What it has now stays in its history.");

        JScrollPane left = new JScrollPane(list);
        left.setPreferredSize(new Dimension(190, 380));
        left.setBorder(BorderFactory.createLineBorder(KbTheme.border()));
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, diff.component());
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setResizeWeight(0);
        add(split, BorderLayout.CENTER);
        JPanel below = new JPanel(new BorderLayout());
        below.add(sinceThen, BorderLayout.WEST);
        JLabel kept = new JLabel("The last " + kb.storage.PageHistory.KEPT + " versions are kept.");
        kept.setForeground(KbTheme.muted());
        below.add(kept, BorderLayout.EAST);
        add(below, BorderLayout.SOUTH);
        if (!versions.isEmpty()) {
            list.setSelectedIndex(0);
        }
        update();
    }

    /** Shows a page's history. Returns the version to go back to, or null. */
    public static Version show(Component parent, KbPage page, List<Version> versions) {
        List<Version> earlier = new ArrayList<>(versions);
        earlier.removeIf(v -> v.isCurrent(page));
        if (earlier.isEmpty()) {
            JOptionPane.showMessageDialog(parent, "\u201c" + page.getTitle() + "\u201d has no earlier versions yet.\n\n"
                    + "Each time it's edited, the version before is kept here.", "Page History",
                    JOptionPane.INFORMATION_MESSAGE);
            return null;
        }
        HistoryDialog panel = new HistoryDialog(page, earlier);
        JButton close = new JButton("Close");
        JOptionPane pane = new JOptionPane(panel, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null,
                new Object[] { panel.restore, close }, close);
        panel.restore.addActionListener(e -> pane.setValue(panel.restore));
        close.addActionListener(e -> pane.setValue(close));
        javax.swing.JDialog dialog = pane.createDialog(parent, "Page History \u2013 " + page.getTitle());
        dialog.setResizable(true);
        dialog.setVisible(true);
        dialog.dispose();
        return pane.getValue() == panel.restore ? panel.list.getSelectedValue() : null;
    }

    private void update() {
        Version v = list.getSelectedValue();
        restore.setEnabled(v != null);
        if (v != null) {
            diff.show(sinceThen.isSelected() ? since(v.page(), now) : changedIn(list.getSelectedIndex()));
        }
    }

    private String changedIn(int index) {
        KbPage page = versions.get(index).page();
        if (index + 1 == versions.size()) {
            return "<div class='legend'>The oldest version kept:</div>"
                    + DiffView.lines(text(page), text(page), false).replaceFirst("<div class='meta'>.*", "");
        }
        return html(versions.get(index + 1).page(), page, "removed in this version", "added in this version");
    }

    static String since(KbPage then, KbPage now) {
        return html(then, now, "only in this version", "only in the page now");
    }

    private static String html(KbPage a, KbPage b, String removed, String added) {
        return DiffView.legend(removed, added)
                + DiffView.field("Title", a.getTitle(), b.getTitle())
                + DiffView.field("Tags", String.join(", ", a.getTags()), String.join(", ", b.getTags()))
                + DiffView.lines(text(a), text(b), true);
    }

    private static String text(KbPage p) {
        return p.getMarkdownBody() == null ? "" : p.getMarkdownBody();
    }
}
