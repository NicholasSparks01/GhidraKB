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

import kb.model.PageTemplates;
import kb.model.PageTemplates.Template;

import javax.swing.BorderFactory;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.AncestorEvent;
import javax.swing.event.AncestorListener;
import java.awt.Component;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;

/** Asks for a new page's title and template. */
public final class NewPageDialog {

    private static final String TEMPLATE_PREF = "KnowledgeBase.lastTemplate";

    /** What the user chose. */
    public record Choice(String title, Template template) {
    }

    private NewPageDialog() {
    }

    /**
     * Shows the dialog. {@code parentTitle} (may be null) names the page
     * the new one goes under. Returns null if cancelled or left untitled.
     */
    public static Choice show(Component parent, String parentTitle, PageTemplates.Context ctx) {
        return show(parent, parentTitle, ctx, null);
    }

    /** As {@link #show(Component, String, PageTemplates.Context)}, starting
     *  on {@code template} (null: the last one used). */
    public static Choice show(Component parent, String parentTitle, PageTemplates.Context ctx,
            Template template) {
        JTextField titleField = new JTextField(28);
        JComboBox<Template> templateBox = new JComboBox<>(PageTemplates.ALL.toArray(new Template[0]));
        JLabel description = new JLabel(" ");
        description.setForeground(KbTheme.muted());

        String last = ghidra.framework.preferences.Preferences.getProperty(TEMPLATE_PREF);
        templateBox.setSelectedItem(template != null ? template : PageTemplates.named(last));

        // A template can suggest a title (e.g. the cursor's function); fill
        // it in only while the user hasn't typed one of their own.
        String[] suggested = { "" };
        Runnable onTemplate = () -> {
            Template t = (Template) templateBox.getSelectedItem();
            description.setText(t.description());
            String s = PageTemplates.suggestedTitle(t, ctx);
            if (titleField.getText().isEmpty() || titleField.getText().equals(suggested[0])) {
                titleField.setText(s);
                titleField.selectAll();
            }
            suggested[0] = s;
        };
        templateBox.addActionListener(e -> onTemplate.run());
        onTemplate.run();

        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(4, 0, 4, 10);
        if (parentTitle != null) {
            c.gridx = 0;
            c.gridy = 0;
            c.gridwidth = 2;
            JLabel under = new JLabel("Under \u201c" + parentTitle + "\u201d");
            under.setForeground(KbTheme.muted());
            panel.add(under, c);
            c.gridwidth = 1;
        }
        c.gridy = 1;
        c.gridx = 0;
        panel.add(new JLabel("Title:"), c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        panel.add(titleField, c);
        c.gridy = 2;
        c.gridx = 0;
        c.fill = GridBagConstraints.NONE;
        c.weightx = 0;
        panel.add(new JLabel("Template:"), c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        panel.add(templateBox, c);
        c.gridy = 3;
        panel.add(description, c);
        panel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));

        titleField.addAncestorListener(new AncestorListener() {
            @Override
            public void ancestorAdded(AncestorEvent e) {
                SwingUtilities.invokeLater(titleField::requestFocusInWindow);
            }

            @Override
            public void ancestorRemoved(AncestorEvent e) {
            }

            @Override
            public void ancestorMoved(AncestorEvent e) {
            }
        });

        int result = JOptionPane.showConfirmDialog(parent, panel,
                parentTitle == null ? "New Page" : "New Sub-Page",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        String title = titleField.getText().trim();
        if (result != JOptionPane.OK_OPTION || title.isEmpty()) {
            return null;
        }
        Template chosen = (Template) templateBox.getSelectedItem();
        ghidra.framework.preferences.Preferences.setProperty(TEMPLATE_PREF, chosen.name());
        ghidra.framework.preferences.Preferences.store();
        return new Choice(title, chosen);
    }
}
