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
import java.awt.Color;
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
 * One rounded, blue tag chip. Hovering over it reveals a small "x" in a
 * reserved zone on its right that removes the tag when clicked.
 *
 * That zone is reserved (just left undrawn until hover) rather than added
 * on hover, so the chip's size -- and therefore every other chip's position
 * in the wrapping row -- never shifts as the mouse moves over it.
 */
class TagChip extends JComponent {

    private static final Color BG = new Color(41, 121, 204);
    private static final Color REMOVE_ZONE_BG = new Color(220, 70, 60);
    private static final Color FG = Color.WHITE;
    private static final Font CHIP_FONT = new Font(Font.SANS_SERIF, Font.PLAIN, 11);
    private static final int H_PAD = 8;
    private static final int REMOVE_ZONE = 16;
    private static final int ARC = 12;

    private final String tag;
    private boolean hovering;
    private boolean overRemoveZone;

    TagChip(String tag, Runnable onRemove) {
        this.tag = tag;
        // Bare JComponent has no UI delegate to install a default font from
        // the look-and-feel, and getFont() returns null until this is added
        // to a parent -- which hasn't happened yet at construction time. Set
        // a concrete font directly instead of trying to derive one.
        setFont(CHIP_FONT);
        setOpaque(false);
        setToolTipText(tag);

        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                hovering = true;
                updateRemoveZone(e.getX());
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hovering = false;
                overRemoveZone = false;
                setCursor(Cursor.getDefaultCursor());
                repaint();
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (overRemoveZone) {
                    onRemove.run();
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
        setCursor(overRemoveZone ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                : Cursor.getDefaultCursor());
        if (was != overRemoveZone) {
            repaint();
        }
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics fm = getFontMetrics(getFont());
        int width = H_PAD + fm.stringWidth(tag) + H_PAD + REMOVE_ZONE;
        int height = fm.getHeight() + 8;
        return new Dimension(width, height);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int w = getWidth();
        int h = getHeight();

        g2.setColor(BG);
        g2.fillRoundRect(0, 0, w, h, ARC, ARC);

        if (hovering && overRemoveZone) {
            g2.setColor(REMOVE_ZONE_BG);
            g2.fillRoundRect(w - REMOVE_ZONE - 2, 1, REMOVE_ZONE + 1, h - 2, ARC, ARC);
        }

        g2.setColor(FG);
        g2.setFont(getFont());
        FontMetrics fm = g2.getFontMetrics();
        int textY = (h - fm.getHeight()) / 2 + fm.getAscent();
        g2.drawString(tag, H_PAD, textY);

        if (hovering) {
            int cx = w - REMOVE_ZONE / 2 - 1;
            int cy = h / 2;
            int r = 4;
            g2.setStroke(new BasicStroke(1.6f));
            g2.drawLine(cx - r, cy - r, cx + r, cy + r);
            g2.drawLine(cx - r, cy + r, cx + r, cy - r);
        }

        g2.dispose();
    }
}
