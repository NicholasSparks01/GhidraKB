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

import static kb.mermaid.MermaidRenderer.MARGIN;

import java.awt.BasicStroke;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Lays out and draws a {@link SequenceDiagram}: one column per participant,
 * spaced so message and note text fits between them, then one row per
 * step from top to bottom, with frames drawn around the steps they hold.
 */
final class SequencePainter {

    private final SequenceDiagram d;
    private final MermaidRenderer.Palette p;
    private final Font font;
    private final Font bold;
    private final FontMetrics fm;
    private final List<SequenceDiagram.Participant> people;
    private final Map<String, Integer> col = new HashMap<>();
    final double[] centers;
    private final double[] boxW;
    private final double boxH;
    private final double width;

    SequencePainter(SequenceDiagram d, MermaidRenderer.Palette p, Font font) {
        this.d = d;
        this.p = p;
        this.font = font;
        this.bold = font.deriveFont(Font.BOLD);
        this.fm = MermaidRenderer.metrics(font);
        this.people = d.participants();
        int n = people.size();
        for (int i = 0; i < n; i++) {
            col.put(people.get(i).id(), i);
        }
        boxW = new double[n];
        double maxH = 0;
        for (int i = 0; i < n; i++) {
            boxW[i] = Math.max(MermaidRenderer.textWidth(fm, people.get(i).label()) + 24, 70);
            maxH = Math.max(maxH, MermaidRenderer.textHeight(fm, people.get(i).label()) + 16);
        }
        boxH = Math.max(maxH, people.stream().anyMatch(SequenceDiagram.Participant::actor)
                ? fm.getHeight() + 28 : 0);

        double[] gap = new double[Math.max(0, n - 1)];
        for (int i = 0; i < n - 1; i++) {
            gap[i] = (boxW[i] + boxW[i + 1]) / 2 + 30;
        }
        double leftExtra = 0;
        double rightExtra = 0;
        for (SequenceDiagram.Step s : d.steps()) {
            if (s instanceof SequenceDiagram.Message m) {
                int a = col.get(m.from());
                int b = col.get(m.to());
                double need = MermaidRenderer.textWidth(fm, label(m)) + 36;
                if (a == b) {
                    if (a == n - 1) {
                        rightExtra = Math.max(rightExtra, need);
                    } else {
                        widen(gap, a, a + 1, need);
                    }
                } else {
                    widen(gap, Math.min(a, b), Math.max(a, b), need);
                }
            } else if (s instanceof SequenceDiagram.Note note) {
                double need = MermaidRenderer.textWidth(fm, note.text()) + 24;
                int a = col.get(note.first());
                switch (note.place()) {
                    case RIGHT -> {
                        if (a == n - 1) {
                            rightExtra = Math.max(rightExtra, need + 10);
                        } else {
                            widen(gap, a, a + 1, need + 20);
                        }
                    }
                    case LEFT -> {
                        if (a == 0) {
                            leftExtra = Math.max(leftExtra, need + 10);
                        } else {
                            widen(gap, a - 1, a, need + 20);
                        }
                    }
                    default -> {
                        if (note.second() != null) {
                            int b = col.get(note.second());
                            widen(gap, Math.min(a, b), Math.max(a, b), need - 60);
                        } else if (a == 0) {
                            leftExtra = Math.max(leftExtra, need / 2);
                        } else if (a == n - 1) {
                            rightExtra = Math.max(rightExtra, need / 2);
                        }
                    }
                }
            }
        }
        centers = new double[n];
        double x = MARGIN + Math.max(boxW[0] / 2, leftExtra) + 10;
        for (int i = 0; i < n; i++) {
            centers[i] = x;
            if (i < n - 1) {
                x += gap[i];
            }
        }
        width = centers[n - 1] + Math.max(boxW[n - 1] / 2, rightExtra) + MARGIN + 10;
    }

    private static void widen(double[] gap, int from, int to, double need) {
        double have = 0;
        for (int i = from; i < to; i++) {
            have += gap[i];
        }
        if (have < need && to > from) {
            double extra = (need - have) / (to - from);
            for (int i = from; i < to; i++) {
                gap[i] += extra;
            }
        }
    }

    private static String label(SequenceDiagram.Message m) {
        return m.number() > 0 ? m.number() + ". " + m.text() : m.text();
    }

    private double rowHeight(SequenceDiagram.Step s) {
        if (s instanceof SequenceDiagram.Message m) {
            double h = MermaidRenderer.textHeight(fm, label(m)) + 20;
            return m.from().equals(m.to()) ? h + 18 : h;
        }
        if (s instanceof SequenceDiagram.Note note) {
            return MermaidRenderer.textHeight(fm, note.text()) + 22;
        }
        if (s instanceof SequenceDiagram.FrameStart) {
            return fm.getHeight() + 18;
        }
        if (s instanceof SequenceDiagram.FrameSection) {
            return fm.getHeight() + 12;
        }
        return 12;
    }

    /** For each frame start and end: the first and last column it spans
     *  (from the steps inside it, nested frames included). */
    private int[][] frameSpans(List<SequenceDiagram.Step> steps) {
        int[][] span = new int[steps.size()][];
        Deque<Integer> open = new ArrayDeque<>();
        for (int i = 0; i < steps.size(); i++) {
            SequenceDiagram.Step s = steps.get(i);
            if (s instanceof SequenceDiagram.FrameStart) {
                open.push(i);
                span[i] = new int[] { Integer.MAX_VALUE, -1 };
            } else if (s instanceof SequenceDiagram.FrameEnd && !open.isEmpty()) {
                int start = open.pop();
                span[i] = span[start];
                if (!open.isEmpty()) {
                    int[] outer = span[open.peek()];
                    outer[0] = Math.min(outer[0], span[start][0]);
                    outer[1] = Math.max(outer[1], span[start][1]);
                }
            } else {
                for (String id : idsOf(s)) {
                    for (int f : open) {
                        span[f][0] = Math.min(span[f][0], col.get(id));
                        span[f][1] = Math.max(span[f][1], col.get(id));
                    }
                }
            }
        }
        for (int i = 0; i < span.length; i++) {
            if (span[i] != null && span[i][1] < 0) {
                span[i][0] = 0;
                span[i][1] = people.size() - 1;
            }
        }
        return span;
    }

    MermaidRenderer.Diagram paint(double scale) {
        List<SequenceDiagram.Step> steps = d.steps();
        double top = MARGIN + boxH + 14;
        double total = top;
        for (SequenceDiagram.Step s : steps) {
            total += rowHeight(s);
        }
        double bottomBoxes = total + 10;
        double height = bottomBoxes + boxH + MARGIN;
        int[][] span = frameSpans(steps);

        BufferedImage img = MermaidRenderer.image(width, height, scale);
        Graphics2D g = MermaidRenderer.begin(img, scale, p);
        g.setFont(font);
        g.setColor(p.muted());
        g.setStroke(MermaidRenderer.dashed(1f, 3f, 3f));
        for (double c : centers) {
            g.draw(new Line2D.Double(c, MARGIN + boxH, c, bottomBoxes));
        }
        double y = top;
        Deque<double[]> frames = new ArrayDeque<>(); // {x0, x1, y0}
        for (int i = 0; i < steps.size(); i++) {
            SequenceDiagram.Step s = steps.get(i);
            if (s instanceof SequenceDiagram.Message m) {
                drawMessage(g, m, y);
            } else if (s instanceof SequenceDiagram.Note note) {
                drawNote(g, note, y);
            } else if (s instanceof SequenceDiagram.FrameStart f) {
                double inset = 8 * frames.size();
                int[] cols = span[i];
                double x0 = centers[cols[0]] - boxW[cols[0]] / 2 - 6 + inset;
                double x1 = centers[cols[1]] + boxW[cols[1]] / 2 + 6 - inset;
                frames.push(new double[] { x0, x1, y + 4 });
                drawFrameTab(g, f, x0, y + 4);
            } else if (s instanceof SequenceDiagram.FrameSection sec && !frames.isEmpty()) {
                double[] f = frames.peek();
                g.setColor(p.frame());
                g.setStroke(MermaidRenderer.dashed(1f, 5f, 3f));
                g.draw(new Line2D.Double(f[0], y + 4, f[1], y + 4));
                if (!sec.label().isEmpty()) {
                    g.setColor(p.muted());
                    MermaidRenderer.drawText(g, fm, "[" + sec.label() + "]", (f[0] + f[1]) / 2,
                            y + 6 + fm.getHeight() / 2.0);
                }
            } else if (s instanceof SequenceDiagram.FrameEnd && !frames.isEmpty()) {
                double[] f = frames.pop();
                g.setColor(p.frame());
                g.setStroke(new BasicStroke(1f));
                g.draw(new Rectangle2D.Double(f[0], f[2], f[1] - f[0], y + 6 - f[2]));
            }
            y += rowHeight(s);
        }
        for (int i = 0; i < people.size(); i++) {
            drawParticipant(g, people.get(i), centers[i], MARGIN, i);
            drawParticipant(g, people.get(i), centers[i], bottomBoxes, i);
        }
        g.dispose();
        return new MermaidRenderer.Diagram(img, (int) Math.ceil(width), (int) Math.ceil(height));
    }

    private void drawFrameTab(Graphics2D g, SequenceDiagram.FrameStart f, double x0, double y0) {
        g.setFont(bold);
        FontMetrics bm = g.getFontMetrics();
        double tabW = bm.stringWidth(f.kind()) + 16;
        double tabH = fm.getHeight() + 4;
        g.setColor(p.noteFill());
        g.fill(new Rectangle2D.Double(x0, y0, tabW, tabH));
        g.setColor(p.frame());
        g.setStroke(new BasicStroke(1f));
        g.draw(new Rectangle2D.Double(x0, y0, tabW, tabH));
        g.setColor(p.text());
        g.drawString(f.kind(), (float) (x0 + 8), (float) (y0 + 2 + bm.getAscent()));
        g.setFont(font);
        if (!f.label().isEmpty()) {
            g.setColor(p.muted());
            g.drawString("[" + f.label() + "]", (float) (x0 + tabW + 8), (float) (y0 + 2 + fm.getAscent()));
        }
    }

    private static List<String> idsOf(SequenceDiagram.Step s) {
        if (s instanceof SequenceDiagram.Message m) {
            return List.of(m.from(), m.to());
        }
        if (s instanceof SequenceDiagram.Note n) {
            return n.second() == null ? List.of(n.first()) : List.of(n.first(), n.second());
        }
        return List.of();
    }

    private void drawParticipant(Graphics2D g, SequenceDiagram.Participant who, double cx, double y, int i) {
        double w = boxW[i];
        if (who.actor()) {
            g.setColor(p.nodeStroke());
            g.setStroke(new BasicStroke(1.4f));
            double headY = y + 2;
            g.draw(new Ellipse2D.Double(cx - 4, headY, 8, 8));
            g.draw(new Line2D.Double(cx, headY + 8, cx, headY + 16));
            g.draw(new Line2D.Double(cx - 7, headY + 11, cx + 7, headY + 11));
            g.draw(new Line2D.Double(cx, headY + 16, cx - 6, headY + 22));
            g.draw(new Line2D.Double(cx, headY + 16, cx + 6, headY + 22));
            g.setColor(p.background());
            g.fill(new Rectangle2D.Double(cx - w / 2, y + boxH - fm.getHeight() - 2, w, fm.getHeight()));
            g.setColor(p.text());
            MermaidRenderer.drawText(g, fm, who.label(), cx, y + boxH - fm.getHeight() / 2.0 - 2);
            return;
        }
        Rectangle2D r = new Rectangle2D.Double(cx - w / 2, y, w, boxH);
        g.setColor(p.nodeFill());
        g.fill(r);
        g.setColor(p.nodeStroke());
        g.setStroke(new BasicStroke(1.3f));
        g.draw(r);
        g.setColor(p.text());
        MermaidRenderer.drawText(g, fm, who.label(), cx, y + boxH / 2);
    }

    private void drawMessage(Graphics2D g, SequenceDiagram.Message m, double y) {
        double xa = centers[col.get(m.from())];
        double xb = centers[col.get(m.to())];
        String text = label(m);
        double textH = MermaidRenderer.textHeight(fm, text);
        double lineY = y + textH + 8;
        g.setColor(p.line());
        g.setStroke(m.dotted() ? MermaidRenderer.dashed(1.3f, 4f, 4f) : new BasicStroke(1.3f));
        Point2D from;
        Point2D tip;
        if (xa == xb) {
            Path2D loop = new Path2D.Double();
            loop.moveTo(xa, lineY);
            loop.lineTo(xa + 32, lineY);
            loop.lineTo(xa + 32, lineY + 18);
            loop.lineTo(xa + 2, lineY + 18);
            g.draw(loop);
            from = new Point2D.Double(xa + 32, lineY + 18);
            tip = new Point2D.Double(xa + 2, lineY + 18);
            g.setColor(p.text());
            String[] lines = text.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                g.drawString(lines[i], (float) (xa + 8), (float) (y + 4 + i * fm.getHeight() + fm.getAscent()));
            }
        } else {
            double dir = Math.signum(xb - xa);
            from = new Point2D.Double(xa, lineY);
            tip = new Point2D.Double(xb - dir * 2, lineY);
            g.draw(new Line2D.Double(from, tip));
            g.setColor(p.text());
            MermaidRenderer.drawText(g, fm, text, (xa + xb) / 2, y + 4 + textH / 2);
        }
        g.setColor(p.line());
        g.setStroke(new BasicStroke(1.3f));
        switch (m.head()) {
            case ARROW -> MermaidRenderer.arrowHead(g, from, tip, 9);
            case OPEN -> MermaidRenderer.openHead(g, from, tip, 9);
            case CROSS -> {
                double cx = tip.getX() - Math.signum(tip.getX() - from.getX()) * 5;
                g.draw(new Line2D.Double(cx - 4, tip.getY() - 4, cx + 4, tip.getY() + 4));
                g.draw(new Line2D.Double(cx - 4, tip.getY() + 4, cx + 4, tip.getY() - 4));
            }
            default -> {
                // a plain line
            }
        }
    }

    private void drawNote(Graphics2D g, SequenceDiagram.Note note, double y) {
        double w = MermaidRenderer.textWidth(fm, note.text()) + 16;
        double nh = MermaidRenderer.textHeight(fm, note.text()) + 10;
        double a = centers[col.get(note.first())];
        double x;
        switch (note.place()) {
            case RIGHT -> x = a + 10;
            case LEFT -> x = a - 10 - w;
            default -> {
                if (note.second() != null) {
                    double b = centers[col.get(note.second())];
                    double lo = Math.min(a, b) - 30;
                    double hi = Math.max(a, b) + 30;
                    w = Math.max(w, hi - lo);
                    x = (lo + hi - w) / 2;
                } else {
                    x = a - w / 2;
                }
            }
        }
        Rectangle2D r = new Rectangle2D.Double(x, y + 6, w, nh);
        g.setColor(p.noteFill());
        g.fill(r);
        g.setColor(p.noteStroke());
        g.setStroke(new BasicStroke(1f));
        g.draw(r);
        g.setColor(p.text());
        MermaidRenderer.drawText(g, fm, note.text(), r.getCenterX(), r.getCenterY());
    }
}
