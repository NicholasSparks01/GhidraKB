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

import javax.swing.JComponent;
import java.awt.BasicStroke;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;

/**
 * One tag, drawn as a rounded pill in the tag's own stable color (see
 * {@link KbTheme#tagBackground}). Clicking the pill filters the page tree
 * by the tag; hovering shows an "x" at its right end that removes it.
 */
class TagChip extends JComponent {

    private static final int H_PAD = 8;
    private static final int REMOVE_ZONE = 16;
    private static final int ARC = 14;

    private final String tag;
    private boolean hovering;
    private boolean overRemoveZone;

    TagChip(String tag, Runnable onClick, Runnable onRemove) {
        this.tag = tag;
        // A bare JComponent has no UI delegate to give it a font.
        setFont(KbTheme.uiFont().deriveFont(Font.PLAIN, KbTheme.uiFont().getSize2D() - 1f));
        setOpaque(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                hovering = true;
                updateRemoveZone(e.getX());
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hovering = false;
                overRemoveZone = false;
                repaint();
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (overRemoveZone) {
                    onRemove.run();
                } else {
                    onClick.run();
                }
            }
        });
        addMouseMotionListener(new MouseMotionAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                updateRemoveZone(e.getX());
            }
        });
    }

    private void updateRemoveZone(int x) {
        boolean was = overRemoveZone;
        overRemoveZone = hovering && x >= getWidth() - REMOVE_ZONE;
        setToolTipText(overRemoveZone ? "Remove tag \"" + tag + "\"" : "Show pages tagged \"" + tag + "\"");
        if (was != overRemoveZone) {
            repaint();
        }
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics fm = getFontMetrics(getFont());
        return new Dimension(H_PAD + fm.stringWidth(tag) + H_PAD + REMOVE_ZONE - 6, fm.getHeight() + 6);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        int w = getWidth();
        int h = getHeight();

        java.awt.Color bg = KbTheme.tagBackground(tag);
        java.awt.Color fg = KbTheme.tagForeground(tag);
        g2.setColor(hovering ? KbTheme.blend(bg, fg, 0.12) : bg);
        g2.fillRoundRect(0, 0, w - 1, h - 1, ARC, ARC);
        g2.setColor(KbTheme.blend(bg, fg, 0.25));
        g2.drawRoundRect(0, 0, w - 1, h - 1, ARC, ARC);

        g2.setColor(fg);
        g2.setFont(getFont());
        FontMetrics fm = g2.getFontMetrics();
        int textY = (h - fm.getHeight()) / 2 + fm.getAscent();
        g2.drawString(tag, H_PAD, textY);

        if (hovering) {
            int cx = w - REMOVE_ZONE / 2 - 2;
            int cy = h / 2;
            int r = 3;
            g2.setColor(overRemoveZone ? KbTheme.error() : KbTheme.blend(fg, bg, 0.3));
            g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.CAP_ROUND));
            g2.drawLine(cx - r, cy - r, cx + r, cy + r);
            g2.drawLine(cx - r, cy + r, cx + r, cy - r);
        }
        g2.dispose();
    }
}
