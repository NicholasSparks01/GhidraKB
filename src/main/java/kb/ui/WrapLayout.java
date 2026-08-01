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

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.LayoutManager;

/**
 * A FlowLayout-like manager that wraps components onto additional rows
 * based on the container's actual width, and reports a preferred size tall
 * enough for however many rows that takes.
 *
 * Plain FlowLayout doesn't do this -- its preferred size always assumes a
 * single row, which makes a wrapping strip of components (like the tag chip
 * row) either get clipped or push everything else wider instead of wrapping,
 * when nested inside a parent (e.g. BoxLayout.Y_AXIS) that sizes this
 * container based on its reported preferred size.
 */
public class WrapLayout implements LayoutManager {

    private final int hgap;
    private final int vgap;

    public WrapLayout(int hgap, int vgap) {
        this.hgap = hgap;
        this.vgap = vgap;
    }

    @Override
    public void addLayoutComponent(String name, Component comp) {
    }

    @Override
    public void removeLayoutComponent(Component comp) {
    }

    @Override
    public Dimension preferredLayoutSize(Container target) {
        return layout(target, false);
    }

    @Override
    public Dimension minimumLayoutSize(Container target) {
        return preferredLayoutSize(target);
    }

    @Override
    public void layoutContainer(Container target) {
        layout(target, true);
    }

    /** Shared row-wrapping logic for both measuring (apply=false) and
     *  actually positioning components (apply=true), so the two can never
     *  disagree about where a row break falls. */
    private Dimension layout(Container target, boolean apply) {
        Insets insets = target.getInsets();
        int maxWidth = target.getWidth() - (insets.left + insets.right);
        if (maxWidth <= 0) {
            // Not yet given a real width (e.g. first layout pass) -- fall
            // back to a single row; a later resize will wrap properly.
            maxWidth = Integer.MAX_VALUE;
        }

        int x = insets.left;
        int y = insets.top;
        int rowHeight = 0;
        int totalWidth = 0;

        for (Component comp : target.getComponents()) {
            if (!comp.isVisible()) {
                continue;
            }
            Dimension d = comp.getPreferredSize();
            if (x > insets.left && x + d.width > insets.left + maxWidth) {
                totalWidth = Math.max(totalWidth, x - hgap);
                x = insets.left;
                y += rowHeight + vgap;
                rowHeight = 0;
            }
            if (apply) {
                comp.setBounds(x, y, d.width, d.height);
            }
            x += d.width + hgap;
            rowHeight = Math.max(rowHeight, d.height);
        }
        totalWidth = Math.max(totalWidth, x - hgap);

        return new Dimension(totalWidth + insets.left + insets.right,
                y + rowHeight + insets.top + insets.bottom);
    }
}
