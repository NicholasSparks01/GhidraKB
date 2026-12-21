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
package kb.ui.graph;

import docking.widgets.textfield.HintTextField;
import kb.links.LinkCompletion.Candidate;
import kb.model.KbReference;
import kb.subsystem.Subsystem;
import kb.ui.KbIcons;
import kb.ui.KbTheme;

import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.AncestorEvent;
import javax.swing.event.AncestorListener;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.List;

/** The Subsystem Map's questions. Each returns null if cancelled. */
public final class SubsystemDialogs {

    public record Details(String name, String description, int color) {
    }

    /** A chosen subsystem ({@code id}), or a new one to make ({@code name}). */
    public record Choice(String id, String name) {
    }

    /** Things picked to add: function entry points, or data type paths. */
    public record Picked(KbReference.Type type, List<String> targets) {
    }

    /** Where the add dialog gets its list. */
    @FunctionalInterface
    public interface Suggestions {
        List<Candidate> suggest(KbReference.Type type, String query, int limit);
    }

    private static final int SHOWN = 200;

    private SubsystemDialogs() {
    }

    /** Name, description and color, starting from these. */
    public static Details details(Component parent, String title, Details start) {
        JTextField name = new JTextField(start.name(), 28);
        JTextArea description = new JTextArea(start.description(), 4, 28);
        description.setLineWrap(true);
        description.setWrapStyleWord(true);
        description.setFont(name.getFont());
        JComboBox<Integer> color = new JComboBox<>();
        for (int i = 0; i < GraphColors.SUBSYSTEM_COLORS; i++) {
            color.addItem(i);
        }
        color.setSelectedItem(Math.floorMod(start.color(), GraphColors.SUBSYSTEM_COLORS));
        color.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected,
                    boolean focused) {
                int c = (Integer) value;
                super.getListCellRendererComponent(list, GraphColors.subsystemColorName(c), index, selected, focused);
                setIcon(KbIcons.dot(GraphColors.subsystem(c)));
                return this;
            }
        });

        JPanel form = new JPanel(new GridBagLayout());
        row(form, 0, "Name:", name);
        row(form, 1, "What it does:", new JScrollPane(description));
        row(form, 2, "Color:", color);
        focusFirst(name);
        while (ask(parent, form, title)) {
            if (!name.getText().isBlank()) {
                return new Details(name.getText().trim(), description.getText().trim(),
                        (Integer) color.getSelectedItem());
            }
            JOptionPane.showMessageDialog(parent, "Give the subsystem a name.", title,
                    JOptionPane.INFORMATION_MESSAGE);
        }
        return null;
    }

    /** Which subsystem to add {@code what} to. */
    public static Choice choose(Component parent, List<Subsystem> subsystems, String what) {
        JComboBox<Object> box = new JComboBox<>();
        box.setEditable(false);
        subsystems.forEach(box::addItem);
        String makeNew = "New subsystem";
        box.addItem(makeNew);
        box.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected,
                    boolean focused) {
                super.getListCellRendererComponent(list, value instanceof Subsystem s ? s.name() : value, index,
                        selected, focused);
                setIcon(value instanceof Subsystem s ? KbIcons.dot(GraphColors.subsystem(s.color())) : null);
                return this;
            }
        });
        JTextField name = new JTextField(24);
        JLabel nameLabel = new JLabel("Name:");
        Runnable show = () -> {
            boolean isNew = makeNew.equals(box.getSelectedItem());
            name.setEnabled(isNew);
            nameLabel.setEnabled(isNew);
        };
        box.addActionListener(e -> {
            show.run();
            if (name.isEnabled()) {
                name.requestFocusInWindow();
            }
        });
        show.run();
        JPanel form = new JPanel(new GridBagLayout());
        row(form, 0, "Add " + what + " to:", box);
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = 1;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(4, 0, 4, 10);
        form.add(nameLabel, c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        form.add(name, c);
        if (subsystems.isEmpty()) {
            focusFirst(name);
        }
        while (ask(parent, form, "Add to Subsystem")) {
            if (box.getSelectedItem() instanceof Subsystem s) {
                return new Choice(s.id(), null);
            }
            if (!name.getText().isBlank()) {
                return new Choice(null, name.getText().trim());
            }
            JOptionPane.showMessageDialog(parent, "Give the new subsystem a name.", "Add to Subsystem",
                    JOptionPane.INFORMATION_MESSAGE);
        }
        return null;
    }

    /** Functions or data types to add, found by name. */
    public static Picked pick(Component parent, String subsystem, Suggestions suggestions) {
        HintTextField search = new HintTextField("Type part of a name");
        search.setColumns(34);
        JRadioButton functions = new JRadioButton("Functions", true);
        JRadioButton types = new JRadioButton("Data types");
        ButtonGroup group = new ButtonGroup();
        group.add(functions);
        group.add(types);
        DefaultListModel<Candidate> model = new DefaultListModel<>();
        JList<Candidate> list = new JList<>(model);
        list.setVisibleRowCount(14);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean selected,
                    boolean focused) {
                Candidate c = (Candidate) value;
                String where = functions.isSelected() ? c.insert() : c.detail();
                String gray = KbTheme.hex(selected ? l.getSelectionForeground() : KbTheme.muted());
                return super.getListCellRendererComponent(l, "<html>" + KbHtml.esc(c.key()) + " &nbsp;<font color='"
                        + gray + "'>" + KbHtml.esc(where) + "</font></html>", index, selected, focused);
            }
        });
        Runnable refresh = () -> {
            model.clear();
            // Functions are offered as address links are: named, but told
            // apart by address, so two with one name are both there.
            KbReference.Type type = functions.isSelected() ? KbReference.Type.ADDRESS : KbReference.Type.DATATYPE;
            for (Candidate c : suggestions.suggest(type, search.getText(), SHOWN)) {
                if (!c.key().equals(c.insert()) || type == KbReference.Type.DATATYPE) {
                    model.addElement(c);
                }
            }
        };
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                refresh.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                refresh.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                refresh.run();
            }
        });
        functions.addActionListener(e -> refresh.run());
        types.addActionListener(e -> refresh.run());
        refresh.run();

        JPanel kind = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        kind.add(functions);
        kind.add(types);
        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.add(search, BorderLayout.NORTH);
        top.add(kind, BorderLayout.SOUTH);
        JLabel hint = new JLabel("Select one or more (Ctrl or Shift for several).");
        hint.setForeground(KbTheme.muted());
        JPanel form = new JPanel(new BorderLayout(0, 6));
        JScrollPane scroll = new JScrollPane(list);
        scroll.setPreferredSize(new Dimension(420, 280));
        form.add(top, BorderLayout.NORTH);
        form.add(scroll, BorderLayout.CENTER);
        form.add(hint, BorderLayout.SOUTH);
        focusFirst(search);
        if (!ask(parent, form, "Add to " + subsystem) || list.isSelectionEmpty()) {
            return null;
        }
        return new Picked(functions.isSelected() ? KbReference.Type.FUNCTION : KbReference.Type.DATATYPE,
                list.getSelectedValuesList().stream().map(Candidate::insert).toList());
    }

    private static boolean ask(Component parent, JComponent form, String title) {
        form.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        return JOptionPane.showConfirmDialog(parent, form, title, JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION;
    }

    private static void row(JPanel form, int y, String label, JComponent field) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = y;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = new Insets(4, 0, 4, 10);
        form.add(new JLabel(label), c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        form.add(field, c);
    }

    private static void focusFirst(JComponent field) {
        field.addAncestorListener(new AncestorListener() {
            @Override
            public void ancestorAdded(AncestorEvent e) {
                SwingUtilities.invokeLater(field::requestFocusInWindow);
            }

            @Override
            public void ancestorRemoved(AncestorEvent e) {
            }

            @Override
            public void ancestorMoved(AncestorEvent e) {
            }
        });
    }
}
