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

/** The page's status, first in the tag strip: a colored pill with a dot
 *  and a drop-down arrow, or a dashed "+ Status" when there's none. */
class StatusChip extends JComponent {

    private static final int ARC = 14;

    private final PageStatus.Status status;
    private boolean hovering;

    StatusChip(PageStatus.Status status, java.util.function.Consumer<JComponent> onClick) {
        this.status = status;
        setToolTipText(status == null ? "Set this page's status" : "Status: " + status.name() + " (click to change)");
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setFont(KbTheme.uiFont().deriveFont(status == null ? Font.PLAIN : Font.BOLD,
                KbTheme.uiFont().getSize2D() - 1f));
        setOpaque(false);
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                hovering = true;
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hovering = false;
                repaint();
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                onClick.accept(StatusChip.this);
            }
        });
    }

    private String label() {
        return status == null ? "Status" : status.name();
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics fm = getFontMetrics(getFont());
        return new Dimension(fm.stringWidth(label()) + (status == null ? 30 : 28), fm.getHeight() + 6);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        int w = getWidth();
        int h = getHeight();
        g2.setFont(getFont());
        FontMetrics fm = g2.getFontMetrics();
        int baseline = (h - fm.getHeight()) / 2 + fm.getAscent();
        if (status == null) {
            Color line = hovering ? KbTheme.accent() : KbTheme.border();
            if (hovering) {
                g2.setColor(KbTheme.subtle());
                g2.fillRoundRect(0, 0, w - 1, h - 1, ARC, ARC);
            }
            g2.setColor(line);
            g2.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1f,
                    new float[] { 3f, 2f }, 0f));
            g2.drawRoundRect(0, 0, w - 1, h - 1, ARC, ARC);
            g2.setColor(hovering ? KbTheme.accent() : KbTheme.muted());
            g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.CAP_ROUND));
            int cy = h / 2;
            g2.drawLine(8, cy, 14, cy);
            g2.drawLine(11, cy - 3, 11, cy + 3);
            g2.drawString(label(), 19, baseline);
        } else {
            // Solid, unlike the tag chips beside it, so it reads as a
            // different kind of thing.
            boolean neutral = Float.isNaN(status.hue());
            Color bg = neutral ? KbTheme.blend(KbTheme.subtle(), KbTheme.foreground(), 0.12) : KbTheme.statusColor(status);
            Color text = neutral ? KbTheme.foreground() : KbTheme.isDark() ? KbTheme.background() : Color.WHITE;
            g2.setColor(hovering ? KbTheme.blend(bg, KbTheme.foreground(), 0.12) : bg);
            g2.fillRoundRect(0, 0, w - 1, h - 1, ARC, ARC);
            g2.setColor(text);
            g2.drawString(label(), 10, baseline);
            int ax = w - 13;
            int ay = h / 2 - 1;
            g2.fillPolygon(new int[] { ax, ax + 6, ax + 3 }, new int[] { ay, ay, ay + 3 }, 3);
        }
        g2.dispose();
    }
}
