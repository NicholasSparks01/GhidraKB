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

import kb.ui.KbTheme;

import javax.swing.JComponent;
import javax.swing.Timer;
import javax.swing.ToolTipManager;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;

/**
 * A canvas that can be panned (drag the background) and zoomed (mouse
 * wheel, around the pointer). Subclasses draw, in their own "world"
 * coordinates, and say what's under a point.
 */
abstract class GraphCanvas extends JComponent {

    private static final double MIN_SCALE = 0.05;
    private static final double MAX_SCALE = 4;
    private static final int MARGIN = 40;
    private static final int GLIDE_MS = 220;

    private double scale = 1;
    private double originX;
    private double originY;
    private String message;
    private boolean fitWhenSized;
    /** Until the user pans or zooms, a resize keeps everything in view. */
    private boolean untouched = true;
    private Timer glide;

    // While a button is down: where it went down, and what on.
    private Point pressedAt;
    private Point lastDrag;
    private Object pressed;
    private boolean dragging;
    private Object hover;

    GraphCanvas() {
        setFocusable(true);
        setOpaque(true);
        setPreferredSize(new Dimension(700, 500));
        ToolTipManager.sharedInstance().registerComponent(this);
        Mouse mouse = new Mouse();
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                if ((fitWhenSized || untouched) && getWidth() > 0 && getHeight() > 0) {
                    fitNow();
                }
            }
        });
    }

    // ---- for subclasses ----

    /** What's drawn, in world coordinates; null if there's nothing. */
    abstract Rectangle2D worldBounds();

    /** Draws, with the graphics already in world coordinates. */
    abstract void paintWorld(Graphics2D g);

    /** Draws over that, in screen coordinates (text that mustn't scale). */
    void paintOverlay(Graphics2D g) {
    }

    /** The thing at a world point, or null for the background. */
    abstract Object hit(Point2D world);

    void clicked(Object on, int count) {
    }

    void menuRequested(Object on, Point at) {
    }

    /** Whether dragging this moves it rather than the view. */
    boolean canDrag(Object on) {
        return false;
    }

    void dragged(Object on, double dx, double dy, Point2D world) {
    }

    void dropped(Object on, Point2D world) {
    }

    void hoverChanged() {
        repaint();
    }

    String tooltip(Object on) {
        return null;
    }

    final Object hover() {
        return hover;
    }

    final double scale() {
        return scale;
    }

    final Point2D toWorld(Point p) {
        return new Point2D.Double((p.x - originX) / scale, (p.y - originY) / scale);
    }

    final Point2D toScreen(double x, double y) {
        return new Point2D.Double(x * scale + originX, y * scale + originY);
    }

    /** Shows a message instead of a drawing (null: the drawing). */
    final void setMessage(String text) {
        message = text;
        hover = null;
        repaint();
    }

    // ---- the view ----

    /** Brings everything into view. */
    public final void fit() {
        stopGlide();
        untouched = true;
        fitNow();
    }

    private void fitNow() {
        Rectangle2D b = worldBounds();
        if (getWidth() <= 0 || getHeight() <= 0) {
            fitWhenSized = true;
            return;
        }
        fitWhenSized = false;
        if (b == null) {
            return;
        }
        double s = Math.min((getWidth() - 2.0 * MARGIN) / Math.max(1, b.getWidth()),
                (getHeight() - 2.0 * MARGIN) / Math.max(1, b.getHeight()));
        scale = clamp(Math.min(s, 1.15));
        originX = getWidth() / 2.0 - b.getCenterX() * scale;
        originY = getHeight() / 2.0 - b.getCenterY() * scale;
        repaint();
    }

    public final void zoomIn() {
        zoom(1.25, new Point(getWidth() / 2, getHeight() / 2));
    }

    public final void zoomOut() {
        zoom(0.8, new Point(getWidth() / 2, getHeight() / 2));
    }

    private void zoom(double by, Point around) {
        stopGlide();
        untouched = false;
        Point2D fixed = toWorld(around);
        scale = clamp(scale * by);
        originX = around.x - fixed.getX() * scale;
        originY = around.y - fixed.getY() * scale;
        repaint();
    }

    /** Makes sure this world point can be seen: unless it's well in view
     *  already, glides to put it in the middle, zoomed in enough to read. */
    final void centerOn(double x, double y) {
        stopGlide();
        Point2D now = toScreen(x, y);
        if (scale >= 0.6 && now.getX() > getWidth() * 0.12 && now.getX() < getWidth() * 0.88
                && now.getY() > getHeight() * 0.12 && now.getY() < getHeight() * 0.88) {
            return;
        }
        untouched = false;
        double startScale = scale;
        double endScale = Math.max(scale, 0.8);
        Point2D middle = toWorld(new Point(getWidth() / 2, getHeight() / 2));
        long start = System.nanoTime();
        glide = new Timer(15, null);
        glide.addActionListener(e -> {
            double t = Math.min(1, (System.nanoTime() - start) / 1e6 / GLIDE_MS);
            double ease = 1 - (1 - t) * (1 - t);
            scale = startScale + (endScale - startScale) * ease;
            originX = getWidth() / 2.0 - (middle.getX() + (x - middle.getX()) * ease) * scale;
            originY = getHeight() / 2.0 - (middle.getY() + (y - middle.getY()) * ease) * scale;
            repaint();
            if (t >= 1) {
                stopGlide();
            }
        });
        glide.start();
    }

    private void stopGlide() {
        if (glide != null) {
            glide.stop();
            glide = null;
        }
    }

    private static double clamp(double s) {
        return Math.max(MIN_SCALE, Math.min(MAX_SCALE, s));
    }

    // ---- painting ----

    @Override
    protected final void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        g.setColor(KbTheme.background());
        g.fillRect(0, 0, getWidth(), getHeight());
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        if (message != null) {
            paintMessage(g);
        } else {
            Graphics2D world = (Graphics2D) g.create();
            world.translate(originX, originY);
            world.scale(scale, scale);
            paintWorld(world);
            world.dispose();
            paintOverlay(g);
        }
        g.dispose();
    }

    private void paintMessage(Graphics2D g) {
        String[] lines = message.split("\n");
        int y = getHeight() / 2 - lines.length * 10;
        for (int i = 0; i < lines.length; i++) {
            g.setFont(i == 0 ? KbTheme.uiFont().deriveFont(java.awt.Font.BOLD, KbTheme.uiFont().getSize2D() + 3)
                    : KbTheme.uiFont());
            g.setColor(i == 0 ? KbTheme.foreground() : KbTheme.muted());
            FontMetrics fm = g.getFontMetrics();
            g.drawString(lines[i], (getWidth() - fm.stringWidth(lines[i])) / 2f, y);
            y += fm.getHeight() + 4;
        }
    }

    @Override
    public final String getToolTipText(MouseEvent e) {
        Object on = message == null ? hit(toWorld(e.getPoint())) : null;
        return on == null ? null : tooltip(on);
    }

    static String clip(FontMetrics fm, String text, double width) {
        if (fm.stringWidth(text) <= width) {
            return text;
        }
        int end = text.length();
        while (end > 1 && fm.stringWidth(text.substring(0, end) + "\u2026") > width) {
            end--;
        }
        return text.substring(0, end) + "\u2026";
    }

    private final class Mouse extends MouseAdapter {
        @Override
        public void mousePressed(MouseEvent e) {
            requestFocusInWindow();
            stopGlide();
            pressedAt = e.getPoint();
            lastDrag = e.getPoint();
            dragging = false;
            pressed = message == null ? hit(toWorld(e.getPoint())) : null;
            popup(e);
        }

        @Override
        public void mouseDragged(MouseEvent e) {
            if (pressedAt == null || javax.swing.SwingUtilities.isRightMouseButton(e)) {
                return;
            }
            if (!dragging && pressedAt.distance(e.getPoint()) < 4) {
                return;
            }
            double dx = e.getX() - lastDrag.x;
            double dy = e.getY() - lastDrag.y;
            lastDrag = e.getPoint();
            dragging = true;
            if (pressed != null && canDrag(pressed)) {
                dragged(pressed, dx / scale, dy / scale, toWorld(e.getPoint()));
            } else {
                untouched = false;
                originX += dx;
                originY += dy;
                setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
            }
            repaint();
        }

        @Override
        public void mouseReleased(MouseEvent e) {
            Object on = pressed;
            boolean wasDragging = dragging;
            pressed = null;
            pressedAt = null;
            dragging = false;
            setCursor(Cursor.getDefaultCursor());
            if (popup(e)) {
                return;
            }
            if (wasDragging) {
                if (on != null && canDrag(on)) {
                    dropped(on, toWorld(e.getPoint()));
                }
                repaint();
            } else if (javax.swing.SwingUtilities.isLeftMouseButton(e) && message == null) {
                clicked(on, e.getClickCount());
            }
            hover(e.getPoint());
        }

        private boolean popup(MouseEvent e) {
            if (e.isPopupTrigger() && message == null) {
                menuRequested(hit(toWorld(e.getPoint())), e.getPoint());
                return true;
            }
            return e.isPopupTrigger();
        }

        @Override
        public void mouseMoved(MouseEvent e) {
            hover(e.getPoint());
        }

        @Override
        public void mouseExited(MouseEvent e) {
            hover(null);
        }

        private void hover(Point at) {
            Object on = at == null || message != null ? null : hit(toWorld(at));
            if (!java.util.Objects.equals(on, hover)) {
                hover = on;
                setCursor(on == null ? Cursor.getDefaultCursor() : Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                hoverChanged();
            }
        }

        @Override
        public void mouseWheelMoved(MouseWheelEvent e) {
            if (message == null) {
                zoom(Math.pow(1.15, -e.getPreciseWheelRotation()), e.getPoint());
            }
        }
    }
}
