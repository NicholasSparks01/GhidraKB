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
import java.awt.Font;

/**
 * A small section heading ("PAGES", "MENTIONED HERE") with an optional
 * note on the right (a count, the cursor's function). Replaces Swing's
 * titled borders with something lighter that matches the theme, and
 * re-reads its colors whenever the theme changes.
 */
public class SectionHeader extends JPanel {

    private final JLabel title = new JLabel();
    private final JLabel note = new JLabel();

    public SectionHeader(String text) {
        super(new BorderLayout(8, 0));
        title.setText(text.toUpperCase());
        add(title, BorderLayout.WEST);
        add(note, BorderLayout.CENTER);
        note.setHorizontalAlignment(JLabel.RIGHT);
        applyTheme();
    }

    public void setNote(String text) {
        note.setText(text == null ? "" : text);
        note.setToolTipText(text == null || text.isEmpty() ? null : text);
    }

    @Override
    public void updateUI() {
        super.updateUI();
        applyTheme();
    }

    private void applyTheme() {
        if (title == null) {
            return; // called from the JPanel constructor, before fields exist
        }
        Font base = KbTheme.uiFont();
        title.setFont(base.deriveFont(Font.BOLD, base.getSize2D() - 2f));
        note.setFont(base.deriveFont(Font.PLAIN, base.getSize2D() - 2f));
        title.setForeground(KbTheme.muted());
        note.setForeground(KbTheme.muted());
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(8, 10, 4, 8));
    }
}
