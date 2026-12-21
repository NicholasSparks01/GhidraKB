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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import kb.subsystem.MapLayout.Box;
import kb.subsystem.MapLayout.Tie;
import kb.subsystem.Subsystem.Position;
import org.junit.Test;

import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class MapLayoutTest {

    private static double apart(Rectangle2D a, Rectangle2D b) {
        return Math.hypot(a.getCenterX() - b.getCenterX(), a.getCenterY() - b.getCenterY());
    }

    private static void assertNoOverlap(Map<String, Rectangle2D> at) {
        List<Rectangle2D> all = List.copyOf(at.values());
        for (int i = 0; i < all.size(); i++) {
            for (int j = 0; j < i; j++) {
                assertFalse(i + " overlaps " + j, all.get(i).intersects(all.get(j)));
            }
        }
    }

    @Test
    public void boxesNeverOverlap() {
        List<Box> boxes = new ArrayList<>();
        List<Tie> ties = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            boxes.add(new Box("b" + i, 220, 80 + 37 * (i % 6), null));
            if (i > 0) {
                ties.add(new Tie("b0", "b" + i));
            }
        }
        Map<String, Rectangle2D> at = MapLayout.place(boxes, ties);
        assertEquals(25, at.size());
        assertNoOverlap(at);
        assertEquals(at, MapLayout.place(boxes, ties));
    }

    @Test
    public void placedBoxesStayAndNewOnesFitAround() {
        List<Box> boxes = List.of(new Box("a", 200, 100, new Position(0, 0)),
                new Box("b", 200, 100, new Position(400, 0)), new Box("new", 200, 100, null),
                new Box("newer", 200, 300, null));
        Map<String, Rectangle2D> at = MapLayout.place(boxes, List.of(new Tie("a", "new")));
        assertEquals(new Rectangle2D.Double(-100, -50, 200, 100), at.get("a"));
        assertEquals(new Rectangle2D.Double(300, -50, 200, 100), at.get("b"));
        assertNoOverlap(at);
    }

    @Test
    public void linkedBoxesSettleCloser() {
        List<Box> boxes = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            boxes.add(new Box("b" + i, 200, 100, null));
        }
        Map<String, Rectangle2D> at = MapLayout.place(boxes, List.of(new Tie("b0", "b3")));
        assertTrue(apart(at.get("b0"), at.get("b3")) < apart(at.get("b1"), at.get("b4")));
        assertTrue(MapLayout.place(List.of(), List.of()).isEmpty());
    }
}
