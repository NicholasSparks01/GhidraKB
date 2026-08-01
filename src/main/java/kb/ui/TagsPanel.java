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
    }

    private final Listener listener;
    private JTextField addField;

    public TagsPanel(Listener listener) {
        super(new WrapLayout(4, 4));
        this.listener = listener;
        setOpaque(false);
        setTags(List.of());
    }

    /** Rebuilds the chip strip from scratch. Simplest way to stay correct,
     *  and this panel never holds more than a handful of chips at once. */
    public void setTags(List<String> tags) {
        removeAll();
        addField = null;
        for (String tag : tags) {
            add(new TagChip(tag, () -> listener.onRemoveTag(tag)));
        }
        add(new AddChip(this::startAdding));
        revalidate();
        repaint();
    }

    private void startAdding() {
        remove(getComponentCount() - 1); // the "+" chip just clicked

        addField = new JTextField(8);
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
