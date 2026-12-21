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

import kb.model.PageStatus;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JPanel;
import javax.swing.JTextField;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.util.List;

/**
 * Displays a page's tags as rounded chips with a "+" control to add a new
 * one and a hover-revealed "x" on each chip to remove it.
 *
 * Pure display + interaction -- persistence is left entirely to the
 * {@link Listener} supplied by the caller, the same split used by
 * {@link KbPageTransferHandler} for drag-and-drop.
 */
public class TagsPanel extends JPanel {

    public interface Listener {
        void onAddTag(String tag);

        void onRemoveTag(String tag);

        /** A tag was clicked (to show the pages that have it). */
        void onTagClicked(String tag);

        /** A status was picked for the page; null removes it. */
        void onStatusChosen(String slug);

        /** "Edit statuses..." was picked. */
        void onEditStatuses();
    }

    private final Listener listener;
    private JTextField addField;
    private List<String> knownTags = List.of();
    private PageStatus.Workflow workflow = PageStatus.Workflow.parse(null);
    private List<String> tags = List.of();
    private boolean showStatus;

    public TagsPanel(Listener listener) {
        super(new WrapLayout(4, 4));
        this.listener = listener;
        setOpaque(false);
        setTags(List.of());
    }

    /** Rebuilds the chip strip from scratch. Simplest way to stay correct,
     *  and this panel never holds more than a handful of chips at once. */
    public void setTags(List<String> tags) {
        setTags(tags, false);
    }

    /** Shows the tags, with the page's status chip first if
     *  {@code showStatus} (status tags themselves aren't shown as tags). */
    public void setTags(List<String> tags, boolean showStatus) {
        this.tags = tags;
        this.showStatus = showStatus;
        removeAll();
        addField = null;
        if (showStatus) {
            PageStatus.Status status = workflow.find(PageStatus.of(tags));
            add(new StatusChip(status, this::showStatusMenu));
        }
        for (String tag : PageStatus.withoutStatus(tags)) {
            add(new TagChip(tag, () -> listener.onTagClicked(tag), () -> listener.onRemoveTag(tag)));
        }
        add(new AddChip(this::startAdding));
        revalidate();
        repaint();
    }

    public void setWorkflow(PageStatus.Workflow workflow) {
        this.workflow = workflow;
        setTags(tags, showStatus);
    }

    private void showStatusMenu(JComponent chip) {
        String current = PageStatus.of(tags);
        JPopupMenu menu = new JPopupMenu();
        for (PageStatus.Status s : workflow.statuses()) {
            JMenuItem item = new JCheckBoxMenuItem(s.name(), KbIcons.dot(KbTheme.statusColor(s)),
                    s.slug().equals(current));
            item.addActionListener(e -> listener.onStatusChosen(s.slug()));
            menu.add(item);
        }
        if (current != null && workflow.statuses().stream().noneMatch(s -> s.slug().equals(current))) {
            PageStatus.Status other = workflow.find(current);
            JMenuItem item = new JCheckBoxMenuItem(other.name(), KbIcons.dot(KbTheme.statusColor(other)), true);
            item.setEnabled(false);
            menu.add(item);
        }
        menu.addSeparator();
        JMenuItem none = new JMenuItem("No status");
        none.setEnabled(current != null);
        none.addActionListener(e -> listener.onStatusChosen(null));
        menu.add(none);
        JMenuItem edit = new JMenuItem("Edit statuses\u2026");
        edit.addActionListener(e -> listener.onEditStatuses());
        menu.add(edit);
        menu.show(chip, 0, chip.getHeight());
    }

    /** Every tag in the Knowledge Base, offered as completions while a new
     *  tag is typed. */
    public void setKnownTags(List<String> tags) {
        knownTags = tags == null ? List.of() : tags;
    }

    private void startAdding() {
        remove(getComponentCount() - 1); // the "+" chip just clicked

        addField = new JTextField(10);
        installInlineCompletion(addField);
        addField.addActionListener(e -> commitAdd());
        addField.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                cancelAdding();
            }
        });
        addField.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
                    cancelAdding();
                }
            }
        });
        add(addField);
        revalidate();
        repaint();
        addField.requestFocusInWindow();
    }

    /** Completes the tag being typed in place with the first known tag it
     *  starts (case-insensitively); the completed part is selected, so
     *  typing on replaces it and Enter accepts it. */
    private void installInlineCompletion(JTextField field) {
        field.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            private boolean completing;

            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                if (completing || e.getOffset() + e.getLength() != field.getDocument().getLength()) {
                    return; // only complete when typing at the end
                }
                javax.swing.SwingUtilities.invokeLater(() -> {
                    String typed = field.getText();
                    String match = completionFor(typed);
                    if (match == null || field.getCaretPosition() != typed.length()) {
                        return;
                    }
                    completing = true;
                    try {
                        field.setText(typed + match.substring(typed.length()));
                        field.select(typed.length(), match.length());
                    } finally {
                        completing = false;
                    }
                });
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
            }
        });
    }

    private String completionFor(String typed) {
        if (typed.isEmpty() || typed.contains(",")) {
            return null;
        }
        String lower = typed.toLowerCase();
        for (String tag : knownTags) {
            if (tag.length() > typed.length() && tag.toLowerCase().startsWith(lower)) {
                return tag;
            }
        }
        return null;
    }

    private void commitAdd() {
        String text = addField.getText().trim();
        cancelAdding();
        if (!text.isEmpty()) {
            listener.onAddTag(text);
        }
    }

    /** No-op if there's no field to cancel -- guards against the field's
     *  own focusLost firing again after commitAdd() already removed it
     *  (removing the focus owner retargets focus, which can post a second,
     *  asynchronous focusLost at the AWT event-queue level). */
    private void cancelAdding() {
        if (addField == null) {
            return;
        }
        remove(addField);
        addField = null;
        add(new AddChip(this::startAdding));
        revalidate();
        repaint();
    }
}
