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
package kb.mermaid;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;

/**
 * Draws Mermaid flowcharts and sequence diagrams into images, entirely in
 * Java: no browser, and nothing is sent anywhere. See
 * {@link FlowchartPainter} and {@link SequencePainter}.
 */
public final class MermaidRenderer {

    /** Colors to draw with (from the Ghidra theme). */
    public record Palette(Color background, Color text, Color muted, Color line, Color nodeFill,
            Color nodeStroke, Color noteFill, Color noteStroke, Color frame) {
    }

    /** A drawn diagram: the image (at the requested scale) and its size in
     *  logical pixels. */
    public record Diagram(BufferedImage image, int width, int height) {
    }

    static final int MARGIN = 16;
    static final int MAX_NODES = 400;

    private MermaidRenderer() {
    }

    /** The diagram type named on the first line, e.g. "flowchart". */
    public static String typeOf(String source) {
        for (String line : source.split("\\R")) {
            String s = line.trim();
            if (!s.isEmpty() && !s.startsWith("%%")) {
                return s.split("[\\s;]")[0];
            }
        }
        return "";
    }

    public static Diagram render(String source, Palette palette, Font font, double scale)
            throws MermaidException {
        String type = typeOf(source);
        if (type.equalsIgnoreCase("graph") || type.equalsIgnoreCase("flowchart")) {
            Flowchart chart = Flowchart.parse(source);
            if (chart.nodes().size() > MAX_NODES) {
                throw new MermaidException("This flowchart has more than " + MAX_NODES + " nodes.");
            }
            return new FlowchartPainter(chart, palette, font).paint(scale);
        }
        if (type.equalsIgnoreCase("sequenceDiagram")) {
            return new SequencePainter(SequenceDiagram.parse(source), palette, font).paint(scale);
        }
        throw new MermaidException(type.isEmpty() ? "This diagram is empty."
                : "Only flowcharts and sequence diagrams can be drawn here, not \"" + type + "\".");
    }

    // ----------------------------------------------------------------
    // Shared drawing helpers
    // ----------------------------------------------------------------

    static FontMetrics metrics(Font font) {
        BufferedImage scratch = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = scratch.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        FontMetrics fm = g.getFontMetrics(font);
        g.dispose();
        return fm;
    }

    static int textWidth(FontMetrics fm, String text) {
        int w = 0;
        for (String line : text.split("\n", -1)) {
            w = Math.max(w, fm.stringWidth(line));
        }
        return w;
    }

    static int textHeight(FontMetrics fm, String text) {
        return fm.getHeight() * text.split("\n", -1).length;
    }

    /** Draws (possibly multi-line) text centered on (cx, cy). */
    static void drawText(Graphics2D g, FontMetrics fm, String text, double cx, double cy) {
        String[] lines = text.split("\n", -1);
        double top = cy - lines.length * fm.getHeight() / 2.0;
        for (int i = 0; i < lines.length; i++) {
            float x = (float) (cx - fm.stringWidth(lines[i]) / 2.0);
            float y = (float) (top + i * fm.getHeight() + fm.getAscent());
            g.drawString(lines[i], x, y);
        }
    }

    static BufferedImage image(double w, double h, double scale) {
        return new BufferedImage(Math.max(1, (int) Math.ceil(w * scale)), Math.max(1, (int) Math.ceil(h * scale)),
                BufferedImage.TYPE_INT_RGB);
    }

    static Graphics2D begin(BufferedImage img, double scale, Palette p) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setColor(p.background());
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.scale(scale, scale);
        return g;
    }

    /** A filled arrowhead at {@code tip}, pointing away from {@code from}. */
    static void arrowHead(Graphics2D g, Point2D from, Point2D tip, double size) {
        double angle = Math.atan2(tip.getY() - from.getY(), tip.getX() - from.getX());
        java.awt.geom.Path2D head = new java.awt.geom.Path2D.Double();
        head.moveTo(tip.getX(), tip.getY());
        head.lineTo(tip.getX() - size * Math.cos(angle - 0.42), tip.getY() - size * Math.sin(angle - 0.42));
        head.lineTo(tip.getX() - size * Math.cos(angle + 0.42), tip.getY() - size * Math.sin(angle + 0.42));
        head.closePath();
        g.fill(head);
    }

    /** An open (two-line) arrowhead. */
    static void openHead(Graphics2D g, Point2D from, Point2D tip, double size) {
        double angle = Math.atan2(tip.getY() - from.getY(), tip.getX() - from.getX());
        g.draw(new Line2D.Double(tip.getX(), tip.getY(), tip.getX() - size * Math.cos(angle - 0.5),
                tip.getY() - size * Math.sin(angle - 0.5)));
        g.draw(new Line2D.Double(tip.getX(), tip.getY(), tip.getX() - size * Math.cos(angle + 0.5),
                tip.getY() - size * Math.sin(angle + 0.5)));
    }

    static Stroke solid(float width) {
        return new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    }

    static Stroke dashed(float width, float on, float off) {
        return new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1f, new float[] { on, off }, 0f);
    }

    /** A text label on a background-colored pill, centered on (cx, cy). */
    static void label(Graphics2D g, FontMetrics fm, String text, double cx, double cy, Palette p) {
        double w = textWidth(fm, text) + 8;
        double h = textHeight(fm, text) + 2;
        g.setColor(p.background());
        g.fill(new RoundRectangle2D.Double(cx - w / 2, cy - h / 2, w, h, 6, 6));
        g.setColor(p.muted());
        drawText(g, fm, text, cx, cy);
    }
}
