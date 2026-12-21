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

import java.awt.Color;

/**
 * Colors for the graph views. The three main kinds of node have hues that
 * stay apart for color-blind readers, in both themes; the rest are gray.
 * Every kind also has its own shape (see {@link NodeShapes}).
 */
public final class GraphColors {

    // The colors a subsystem can have: name, light theme, dark theme. A
    // subsystem stores its position in this list, so only ever add to the end.
    private static final Object[][] SUBSYSTEM = {
        { "Blue", 0x257DE0, 0x338CED },
        { "Orange", 0xF47230, 0xE76624 },
        { "Aqua", 0x00B894, 0x00A888 },
        { "Yellow", 0xF2A600, 0xD28E05 },
        { "Pink", 0xEE7FAC, 0xE24D8B },
        { "Green", 0x008A17, 0x0AAC23 },
        { "Violet", 0x6A4CE2, 0x9887EF },
        { "Red", 0xEC4647, 0xEB6263 },
    };

    public static final int SUBSYSTEM_COLORS = SUBSYSTEM.length;

    private GraphColors() {
    }

    public static Color node(Kind kind) {
        boolean dark = KbTheme.isDark();
        return switch (kind) {
            case PAGE -> new Color(dark ? 0xD9822B : 0xE0701F);
            case FUNCTION -> new Color(dark ? 0x2478D8 : 0x3B8EEA);
            case DATATYPE -> new Color(dark ? 0xAB84EF : 0x5B21B6);
            default -> KbTheme.muted();
        };
    }

    public static Color subsystem(int color) {
        return new Color((int) SUBSYSTEM[Math.floorMod(color, SUBSYSTEM.length)][KbTheme.isDark() ? 2 : 1]);
    }

    public static String subsystemColorName(int color) {
        return (String) SUBSYSTEM[Math.floorMod(color, SUBSYSTEM.length)][0];
    }

    /** A faint fill in a subsystem's color. */
    public static Color subsystemFill(int color) {
        return KbTheme.blend(KbTheme.background(), subsystem(color), KbTheme.isDark() ? 0.14 : 0.08);
    }

    public static Color edge() {
        return KbTheme.blend(KbTheme.background(), KbTheme.foreground(), KbTheme.isDark() ? 0.36 : 0.32);
    }

    /** What isn't related to the thing being looked at fades to this much. */
    static Color faded(Color c) {
        return KbTheme.blend(c, KbTheme.background(), 0.82);
    }
}
