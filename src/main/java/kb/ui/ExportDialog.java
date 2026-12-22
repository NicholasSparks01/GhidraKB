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

import kb.export.ReportPages;
import kb.export.ReportPages.Selection;
import kb.model.KbPage;
import kb.model.PageStatus;

import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import java.awt.Component;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.List;
import java.util.TreeSet;

/** Asks which pages to export: all or one with its sub-pages, by tag and by
 *  status. Says how many that is while the user chooses. */
public final class ExportDialog extends JPanel {

    /** A choice in a list: what it's called and what it stands for. */
    private record Option(String name, String value) {
        @Override
        public String toString() {
            return name;
        }
    }

    private final List<KbPage> pages;
    private final KbPage selected;
    private final JRadioButton all = new JRadioButton("All pages");
    private final JRadioButton subtree = new JRadioButton();
    private final JComboBox<Option> tag = new JComboBox<>();
    private final JComboBox<Option> status = new JComboBox<>();
    private final JLabel count = new JLabel(" ");
    private final JButton export = new JButton("Export\u2026");

    /** @param selected the page open in the panel, or null */
    ExportDialog(List<KbPage> pages, KbPage selected, PageStatus.Workflow workflow) {
        super(new GridBagLayout());
        this.pages = pages;
        this.selected = selected;

        ButtonGroup group = new ButtonGroup();
        group.add(all);
        group.add(subtree);
        subtree.setText(selected == null ? "The selected page and its sub-pages"
                : "\u201c" + shorten(selected.getTitle()) + "\u201d and its sub-pages");
        subtree.setEnabled(selected != null);
        all.setSelected(true);

        TreeSet<String> tags = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        TreeSet<String> slugs = new TreeSet<>();
        for (KbPage p : pages) {
            tags.addAll(PageStatus.withoutStatus(p.getTags()));
            String slug = PageStatus.of(p.getTags());
            if (slug != null) {
                slugs.add(slug);
            }
        }
        tag.addItem(new Option("Any", null));
        tags.forEach(t -> tag.addItem(new Option(t, t)));
        status.addItem(new Option("Any", null));
        for (PageStatus.Status s : workflow.statuses()) {
            status.addItem(new Option(s.name(), s.slug()));
            slugs.remove(s.slug());
        }
        slugs.forEach(s -> status.addItem(new Option(workflow.find(s).name(), s)));
        status.addItem(new Option("None set", ReportPages.NO_STATUS));

        add(all, at(0, 0, 2));
        add(subtree, at(0, 1, 2));
        add(new JLabel("Tag:"), at(0, 2, 1));
        add(tag, at(1, 2, 1));
        add(new JLabel("Status:"), at(0, 3, 1));
        add(status, at(1, 3, 1));
        count.setForeground(KbTheme.muted());
        add(count, at(0, 4, 2));
        setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));

        all.addActionListener(e -> update());
        subtree.addActionListener(e -> update());
        tag.addActionListener(e -> update());
        status.addActionListener(e -> update());
        update();
    }

    private static GridBagConstraints at(int x, int y, int width) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = x;
        c.gridy = y;
        c.gridwidth = width;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(4, 0, 4, 10);
        if (x == 1) {
            c.fill = GridBagConstraints.HORIZONTAL;
            c.weightx = 1;
        }
        return c;
    }

    private static String shorten(String title) {
        String t = title == null ? "" : title;
        return t.length() > 40 ? t.substring(0, 39) + "\u2026" : t;
    }

    private void update() {
        int n = ReportPages.count(ReportPages.select(pages, selection()));
        count.setText(n == 0 ? "No pages match." : n == 1 ? "1 page will be exported."
                : n + " pages will be exported.");
        export.setEnabled(n > 0);
    }

    Selection selection() {
        return new Selection(subtree.isSelected() ? selected.getId() : null,
                ((Option) tag.getSelectedItem()).value(), ((Option) status.getSelectedItem()).value());
    }

    /** The tag and status chosen, in words; empty if any will do. */
    String filter() {
        StringBuilder sb = new StringBuilder();
        if (tag.getSelectedIndex() > 0) {
            sb.append("tagged ").append(tag.getSelectedItem());
        }
        if (status.getSelectedIndex() > 0) {
            sb.append(sb.length() > 0 ? ", " : "").append("status: ").append(status.getSelectedItem());
        }
        return sb.toString();
    }

    /** What the user chose. */
    public record Choice(Selection selection, String filter) {
    }

    /** Shows the dialog; null if cancelled. */
    public static Choice show(Component parent, List<KbPage> pages, KbPage selected, PageStatus.Workflow workflow) {
        ExportDialog panel = new ExportDialog(pages, selected, workflow);
        JButton cancel = new JButton("Cancel");
        JOptionPane pane = new JOptionPane(panel, JOptionPane.PLAIN_MESSAGE, JOptionPane.OK_CANCEL_OPTION, null,
                new Object[] { panel.export, cancel }, panel.export);
        panel.export.addActionListener(e -> pane.setValue(panel.export));
        cancel.addActionListener(e -> pane.setValue(cancel));
        pane.createDialog(parent, "Export Report").setVisible(true);
        return pane.getValue() == panel.export ? new Choice(panel.selection(), panel.filter()) : null;
    }
}
