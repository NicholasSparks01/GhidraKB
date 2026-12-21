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

import kb.graph.GraphNode.Kind;
import kb.ui.KbTheme;

import javax.swing.Icon;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/** The shape each kind of node is drawn with, in the graph and its legend. */
public final class NodeShapes {

    private NodeShapes() {
    }

    /** Centred on (x, y), about 2r across. */
    public static Shape of(Kind kind, double x, double y, double r) {
        return switch (kind) {
            case PAGE -> new RoundRectangle2D.Double(x - r * 0.8, y - r, r * 1.6, r * 2, r * 0.5, r * 0.5);
            case FUNCTION -> new Ellipse2D.Double(x - r, y - r, 2 * r, 2 * r);
            case DATATYPE -> polygon(x, y, r * 1.2, 4, 0);
            case SYMBOL -> polygon(x, y, r * 1.2, 3, -Math.PI / 2);
            case ADDRESS -> new RoundRectangle2D.Double(x - r, y - r * 0.55, 2 * r, r * 1.1, 2, 2);
            case BOOKMARK -> bookmark(x, y, r);
            case SUBSYSTEM -> polygon(x, y, r * 1.15, 6, 0);
        };
    }

    private static Shape polygon(double x, double y, double r, int sides, double start) {
        Path2D p = new Path2D.Double();
        for (int i = 0; i < sides; i++) {
            double a = start + 2 * Math.PI * i / sides;
            if (i == 0) {
                p.moveTo(x + r * Math.cos(a), y + r * Math.sin(a));
            } else {
                p.lineTo(x + r * Math.cos(a), y + r * Math.sin(a));
            }
        }
        p.closePath();
        return p;
    }

    private static Shape bookmark(double x, double y, double r) {
        Path2D p = new Path2D.Double();
        p.moveTo(x - r * 0.7, y - r);
        p.lineTo(x + r * 0.7, y - r);
        p.lineTo(x + r * 0.7, y + r);
        p.lineTo(x, y + r * 0.4);
        p.lineTo(x - r * 0.7, y + r);
        p.closePath();
        return p;
    }

    /** A small one for menus, lists and the legend; {@code on} false draws
     *  it hollow. */
    public static Icon icon(Kind kind, boolean on) {
        return new Icon() {
            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                Shape s = of(kind, x + 7, y + 7, 5);
                Color color = kind == Kind.SUBSYSTEM ? KbTheme.foreground() : GraphColors.node(kind);
                g2.setColor(on ? color : KbTheme.blend(color, KbTheme.background(), 0.5));
                if (on) {
                    g2.fill(s);
                } else {
                    g2.draw(s);
                }
                g2.dispose();
            }

            @Override
            public int getIconWidth() {
                return 14;
            }

            @Override
            public int getIconHeight() {
                return 14;
            }
        };
    }
}
