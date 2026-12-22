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

import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/**
 * The Knowledge Base's own small icons, drawn as vectors in the current
 * theme's colors -- crisp at any UI scale and right in light and dark
 * themes, with no image files to ship.
 */
public final class KbIcons {

    private KbIcons() {
    }

    /** A page (document with a folded corner). */
    public static final Icon PAGE = new Painted(16, (g, c) -> page(g, 3, 1, c, false));

    /** A small page in the lower right corner, the rest see-through: for the
     *  Listing's margin, where it shares the space with bookmarks. */
    public static final Icon MARGIN_BADGE = new Painted(16, (g, c) -> page(g, 7, 5, c, false, 8, 10));

    /** The same page on its own, for the Decompiler's margin. */
    public static final Icon MARGIN_PAGE = new Painted(12, (g, c) -> page(g, 2, 1, c, false, 8, 10));

    /** A page that has sub-pages (a stack of two documents). */
    public static final Icon PAGE_STACK = new Painted(16, (g, c) -> {
        g.setColor(KbTheme.blend(KbTheme.muted(), KbTheme.background(), 0.35));
        g.draw(new RoundRectangle2D.Float(5.5f, 0.5f, 9f, 11f, 2f, 2f));
        page(g, 2, 3, c, true);
    });

    /** New page: a page with a plus. */
    public static final Icon NEW_PAGE = new Painted(16, (g, c) -> {
        page(g, 2, 1, c, false);
        plus(g, 11.5f, 11.5f);
    });

    /** New sub-page: a small page hanging off a parent line, with a plus. */
    public static final Icon NEW_SUB_PAGE = new Painted(16, (g, c) -> {
        g.setColor(KbTheme.muted());
        g.setStroke(new BasicStroke(1.2f));
        g.drawLine(2, 1, 2, 9);
        g.drawLine(2, 9, 5, 9);
        page(g, 5, 4, c, false, 8, 10);
        plus(g, 12f, 12f);
    });

    /** Edit (a pencil). */
    public static final Icon EDIT = new Painted(16, (g, c) -> {
        g.setColor(KbTheme.foreground());
        g.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        Path2D p = new Path2D.Float();
        p.moveTo(3, 13);
        p.lineTo(3.6, 10.4);
        p.lineTo(11, 3);
        p.lineTo(13, 5);
        p.lineTo(5.6, 12.4);
        p.closePath();
        g.draw(p);
        g.drawLine(9, 5, 11, 7);
    });

    /** Done editing (a check mark). */
    public static final Icon DONE = new Painted(16, (g, c) -> {
        g.setColor(KbTheme.accent());
        g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        Path2D p = new Path2D.Float();
        p.moveTo(3, 8.5);
        p.lineTo(6.5, 12);
        p.lineTo(13, 4.5);
        g.draw(p);
    });

    /** Page history (a clock). */
    public static final Icon HISTORY = new Painted(16, (g, c) -> {
        g.setColor(KbTheme.foreground());
        g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawOval(2, 2, 11, 11);
        g.drawLine(8, 5, 8, 8);
        g.drawLine(8, 8, 10, 9);
    });

    /** Discard edits (a cross). */
    public static final Icon DISCARD = new Painted(16, (g, c) -> {
        g.setColor(KbTheme.foreground());
        g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawLine(4, 4, 12, 12);
        g.drawLine(12, 4, 4, 12);
    });

    /** Side-by-side preview (two panes). */
    public static final Icon PREVIEW = new Painted(16, (g, c) -> {
        g.setColor(KbTheme.foreground());
        g.setStroke(new BasicStroke(1.1f));
        g.draw(new RoundRectangle2D.Float(1.5f, 2.5f, 13f, 11f, 2f, 2f));
        g.drawLine(8, 3, 8, 13);
        g.setColor(KbTheme.muted());
        for (int y = 5; y <= 11; y += 2) {
            g.drawLine(3, y, 6, y);
            g.drawLine(10, y, 13, y);
        }
    });

    /** Tag filter (a small tag shape). */
    public static final Icon TAG = new Painted(16, (g, c) -> {
        g.setColor(KbTheme.foreground());
        g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        Path2D p = new Path2D.Float();
        p.moveTo(2, 2);
        p.lineTo(8, 2);
        p.lineTo(14, 8);
        p.lineTo(8, 14);
        p.lineTo(2, 8);
        p.closePath();
        g.draw(p);
        g.fillOval(4, 4, 3, 3);
    });

    /** Four tiles: the dashboard. */
    public static final Icon DASHBOARD = new Painted(16, (g, c) -> {
        Color fill = KbTheme.blend(KbTheme.accent(), KbTheme.background(), KbTheme.isDark() ? 0.15 : 0.0);
        g.setColor(fill);
        g.fillRoundRect(2, 2, 5, 7, 2, 2);
        g.fillRoundRect(9, 2, 5, 4, 2, 2);
        g.setColor(KbTheme.blend(fill, KbTheme.background(), 0.35));
        g.fillRoundRect(2, 11, 5, 3, 2, 2);
        g.fillRoundRect(9, 8, 5, 6, 2, 2);
    });

    /** Linked nodes: the Knowledge Graph. */
    public static final Icon GRAPH = new Painted(16, (g, c) -> {
        g.setColor(KbTheme.muted());
        g.setStroke(new BasicStroke(1.2f));
        g.drawLine(4, 4, 11, 6);
        g.drawLine(4, 4, 5, 12);
        g.drawLine(11, 6, 5, 12);
        g.drawLine(11, 6, 13, 13);
        g.setColor(KbTheme.accent());
        g.fillOval(8, 3, 6, 6);
        g.setColor(KbTheme.foreground());
        g.fillOval(2, 2, 4, 4);
        g.fillOval(3, 10, 4, 4);
        g.fillOval(11, 11, 4, 4);
    });

    /** Joined boxes: the Subsystem Map. */
    public static final Icon SUBSYSTEMS = new Painted(16, (g, c) -> boxes(g));

    public static final Icon NEW_SUBSYSTEM = new Painted(16, (g, c) -> {
        boxes(g);
        plus(g, 12f, 12f);
    });

    /** Corners: fit to the window. */
    public static final Icon FIT = new Painted(16, (g, c) -> {
        g.setColor(KbTheme.foreground());
        g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (int x = 0; x < 2; x++) {
            for (int y = 0; y < 2; y++) {
                int cx = x == 0 ? 2 : 13;
                int cy = y == 0 ? 2 : 13;
                g.drawLine(cx, cy, cx + (x == 0 ? 4 : -4), cy);
                g.drawLine(cx, cy, cx, cy + (y == 0 ? 4 : -4));
            }
        }
        g.setColor(KbTheme.accent());
        g.fillRoundRect(5, 5, 6, 6, 2, 2);
    });

    /** Boxes in a grid: arrange. */
    public static final Icon ARRANGE = new Painted(16, (g, c) -> {
        g.setColor(KbTheme.accent());
        g.fillRoundRect(2, 2, 5, 5, 2, 2);
        g.setColor(KbTheme.blend(KbTheme.accent(), KbTheme.background(), 0.45));
        g.fillRoundRect(9, 2, 5, 5, 2, 2);
        g.fillRoundRect(2, 9, 5, 5, 2, 2);
        g.fillRoundRect(9, 9, 5, 5, 2, 2);
    });

    private static void boxes(Graphics2D g) {
        g.setColor(KbTheme.muted());
        g.setStroke(new BasicStroke(1.2f));
        g.drawLine(5, 5, 11, 11);
        g.setColor(KbTheme.accent());
        g.fillRoundRect(1, 2, 8, 5, 2, 2);
        g.setColor(KbTheme.blend(KbTheme.accent(), KbTheme.background(), 0.4));
        g.fillRoundRect(7, 9, 8, 5, 2, 2);
    }

    /** A colored dot (menus, legends). */
    public static Icon dot(Color color) {
        return new Painted(12, (g, c) -> {
            g.setColor(color);
            g.fillOval(2, 2, 8, 8);
        });
    }

    /** The icon with a small status dot at its bottom right. */
    public static Icon withDot(Icon icon, Color dot) {
        return new Painted(16, (g, c) -> {
            icon.paintIcon(c, g, 0, 0);
            g.setColor(KbTheme.background());
            g.fillOval(9, 9, 7, 7);
            g.setColor(dot);
            g.fillOval(10, 10, 5, 5);
        });
    }

    private static void page(Graphics2D g, float x, float y, Component c, boolean filled) {
        page(g, x, y, c, filled, 10, 13);
    }

    private static void page(Graphics2D g, float x, float y, Component c, boolean filled, float w, float h) {
        float fold = Math.min(4, w / 2.5f);
        Path2D body = new Path2D.Float();
        body.moveTo(x + 0.5, y + 0.5);
        body.lineTo(x + w - fold, y + 0.5);
        body.lineTo(x + w - 0.5, y + fold);
        body.lineTo(x + w - 0.5, y + h - 0.5);
        body.lineTo(x + 0.5, y + h - 0.5);
        body.closePath();
        Color fill = KbTheme.isDark() ? KbTheme.blend(KbTheme.background(), KbTheme.accent(), 0.25)
                : KbTheme.blend(Color.WHITE, KbTheme.accent(), 0.10);
        g.setColor(fill);
        g.fill(body);
        g.setColor(KbTheme.blend(KbTheme.accent(), KbTheme.foreground(), 0.15));
        g.setStroke(new BasicStroke(1f));
        g.draw(body);
        g.drawLine(Math.round(x + w - fold), Math.round(y + 0.5f), Math.round(x + w - fold), Math.round(y + fold));
        g.drawLine(Math.round(x + w - fold), Math.round(y + fold), Math.round(x + w - 0.5f), Math.round(y + fold));
        if (h >= 12) {
            g.setColor(KbTheme.blend(fill, KbTheme.foreground(), 0.35));
            for (float ly = y + 6; ly < y + h - 2; ly += 2.5f) {
                g.drawLine(Math.round(x + 2.5f), Math.round(ly), Math.round(x + w - 2.5f), Math.round(ly));
            }
        }
    }

    private static void plus(Graphics2D g, float cx, float cy) {
        Color green = KbTheme.isDark() ? new Color(0x4ADE80) : new Color(0x15803D);
        g.setColor(KbTheme.background());
        g.fillOval(Math.round(cx - 4.5f), Math.round(cy - 4.5f), 9, 9);
        g.setColor(green);
        g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawLine(Math.round(cx - 3), Math.round(cy), Math.round(cx + 3), Math.round(cy));
        g.drawLine(Math.round(cx), Math.round(cy - 3), Math.round(cx), Math.round(cy + 3));
    }

    private interface Painter {
        void paint(Graphics2D g, Component c);
    }

    private static final class Painted implements Icon {
        private final int size;
        private final Painter painter;

        Painted(int size, Painter painter) {
            this.size = size;
            this.painter = painter;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.translate(x, y);
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                painter.paint(g2, c);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }
    }
}
