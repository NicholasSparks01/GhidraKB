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
package kb.subsystem;

import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Places the boxes of the Subsystem Map. Boxes an analyst has put
 * somewhere stay there; the rest settle near the ones they're linked to,
 * without overlapping anything. Pure and repeatable.
 */
public final class MapLayout {

    /** A box to place; {@code at} is its fixed centre, or null. */
    public record Box(String id, double width, double height, Subsystem.Position at) {
    }

    /** Two linked boxes. */
    public record Tie(String a, String b) {
    }

    /** The least space between boxes: room for a link's label. */
    static final double GAP = 70;

    private MapLayout() {
    }

    /** Each box's rectangle, in the order given. */
    public static Map<String, Rectangle2D> place(List<Box> boxes, List<Tie> ties) {
        int n = boxes.size();
        double[] x = new double[n];
        double[] y = new double[n];
        boolean[] fixed = new boolean[n];
        Map<String, Integer> index = new LinkedHashMap<>();
        double fixedX = 0;
        double fixedY = 0;
        int fixedCount = 0;
        for (int i = 0; i < n; i++) {
            Box b = boxes.get(i);
            index.put(b.id(), i);
            if (b.at() != null) {
                fixed[i] = true;
                x[i] = b.at().x();
                y[i] = b.at().y();
                fixedX += x[i];
                fixedY += y[i];
                fixedCount++;
            }
        }
        double middleX = fixedCount == 0 ? 0 : fixedX / fixedCount;
        double middleY = fixedCount == 0 ? 0 : fixedY / fixedCount;
        for (int i = 0; i < n; i++) {
            if (!fixed[i]) {
                double angle = -Math.PI / 2 + 2 * Math.PI * i / n;
                double radius = 120 + 60.0 * n;
                x[i] = middleX + Math.cos(angle) * radius * 1.3;
                y[i] = middleY + Math.sin(angle) * radius;
            }
        }
        List<int[]> pairs = new ArrayList<>();
        for (Tie t : ties) {
            Integer a = index.get(t.a());
            Integer b = index.get(t.b());
            if (a != null && b != null && !a.equals(b)) {
                pairs.add(new int[] { a, b });
            }
        }
        int[] degree = new int[n];
        for (int[] p : pairs) {
            degree[p[0]]++;
            degree[p[1]]++;
        }
        int steps = 300;
        for (int step = 0; step < steps; step++) {
            double heat = 1 - (double) step / steps;
            double[] fx = new double[n];
            double[] fy = new double[n];
            for (int i = 0; i < n; i++) {
                fx[i] = (middleX - x[i]) * 0.04;
                fy[i] = (middleY - y[i]) * 0.07; // wider than tall, like a window
                for (int j = 0; j < n; j++) {
                    if (i != j) {
                        double dx = x[i] - x[j];
                        double dy = y[i] - y[j];
                        double d2 = Math.max(100, dx * dx + dy * dy);
                        double reach = reach(boxes.get(i), boxes.get(j));
                        fx[i] += dx * reach * reach / d2 * 0.12;
                        fy[i] += dy * reach * reach / d2 * 0.12;
                    }
                }
            }
            for (int[] p : pairs) {
                double dx = x[p[1]] - x[p[0]];
                double dy = y[p[1]] - y[p[0]];
                // Eased for boxes linked to many, or they'd all pile up.
                double pull = 0.12 / Math.sqrt(Math.min(degree[p[0]], degree[p[1]]));
                fx[p[0]] += dx * pull;
                fy[p[0]] += dy * pull;
                fx[p[1]] -= dx * pull;
                fy[p[1]] -= dy * pull;
            }
            for (int i = 0; i < n; i++) {
                if (!fixed[i]) {
                    double f = Math.max(1e-9, Math.hypot(fx[i], fy[i]));
                    double move = Math.min(f, 60 * heat + 2);
                    x[i] += fx[i] / f * move;
                    y[i] += fy[i] / f * move;
                }
            }
        }
        separate(boxes, x, y, fixed);
        Map<String, Rectangle2D> result = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            Box b = boxes.get(i);
            result.put(b.id(), new Rectangle2D.Double(Math.round(x[i] - b.width() / 2),
                    Math.round(y[i] - b.height() / 2), b.width(), b.height()));
        }
        return result;
    }

    private static double reach(Box a, Box b) {
        return (Math.hypot(a.width(), a.height()) + Math.hypot(b.width(), b.height())) / 2 + GAP;
    }

    /** Pushes boxes that are too close apart, along whichever axis is the
     *  shorter way out. Two fixed boxes are left as they are. */
    private static void separate(List<Box> boxes, double[] x, double[] y, boolean[] fixed) {
        int n = boxes.size();
        for (int round = 0; round < 500; round++) {
            boolean moved = false;
            for (int i = 0; i < n; i++) {
                for (int j = i + 1; j < n; j++) {
                    if (fixed[i] && fixed[j]) {
                        continue;
                    }
                    Box a = boxes.get(i);
                    Box b = boxes.get(j);
                    double overX = (a.width() + b.width()) / 2 + GAP - Math.abs(x[i] - x[j]);
                    double overY = (a.height() + b.height()) / 2 + GAP * 0.7 - Math.abs(y[i] - y[j]);
                    if (overX <= 0.5 || overY <= 0.5) {
                        continue;
                    }
                    moved = true;
                    double shareI = fixed[i] ? 0 : fixed[j] ? 1 : 0.5;
                    if (overX < overY) {
                        double way = x[i] < x[j] ? -1 : 1;
                        x[i] += way * overX * shareI;
                        x[j] -= way * overX * (1 - shareI);
                    } else {
                        double way = y[i] < y[j] ? -1 : 1;
                        y[i] += way * overY * shareI;
                        y[j] -= way * overY * (1 - shareI);
                    }
                }
            }
            if (!moved) {
                return;
            }
        }
    }
}
