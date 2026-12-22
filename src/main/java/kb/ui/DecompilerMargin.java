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

import docking.widgets.fieldpanel.LayoutModel;
import docking.widgets.fieldpanel.listener.IndexMapper;
import docking.widgets.fieldpanel.listener.LayoutModelListener;
import ghidra.app.decompiler.ClangLine;
import ghidra.app.decompiler.component.DecompilerPanel;
import ghidra.app.decompiler.component.margin.DecompilerMarginProvider;
import ghidra.app.decompiler.component.margin.LayoutPixelIndexMap;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Program;
import kb.mentions.CodeLineMarks;
import kb.mentions.MentionIndex;
import kb.mentions.MentionIndex.Mark;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * A narrow margin beside the C code in the Decompiler: a page icon on each
 * line that pages link to (see {@link CodeLineMarks}).
 */
public class DecompilerMargin extends JComponent implements DecompilerMarginProvider, LayoutModelListener {

    private static final int WIDTH = 14;

    private final DecompilerPanel panel;
    private LayoutModel model;
    private LayoutPixelIndexMap pixmap;
    private Program program;
    private Program indexed;
    private MentionIndex index;

    // What the marks below were worked out for.
    private List<ClangLine> markedLines;
    private MentionIndex markedIndex;
    private Map<Integer, List<Mark>> marks = Map.of();

    public DecompilerMargin(DecompilerPanel panel, Consumer<List<Mark>> onOpen) {
        this.panel = panel;
        setPreferredSize(new Dimension(WIDTH, 0));
        ToolTipManager.sharedInstance().registerComponent(this);
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                List<Mark> here = marksAt(e.getY());
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e) && !here.isEmpty()) {
                    onOpen.accept(here);
                }
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                setCursor(marksAt(e.getY()).isEmpty() ? null : Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
    }

    /** Shows this index's marks, if the Decompiler is showing this program. */
    public void show(Program newProgram, MentionIndex newIndex) {
        indexed = newProgram;
        index = newIndex;
        repaint();
    }

    public void dispose() {
        ToolTipManager.sharedInstance().unregisterComponent(this);
        setModel(null);
        show(null, null);
        marks = Map.of();
        markedLines = null;
        markedIndex = null;
        program = null;
    }

    /** The marks on the lines on show, worked out again when the code or
     *  the index has changed. */
    private Map<Integer, List<Mark>> marks() {
        if (index == null || program == null || program != indexed || program.isClosed()) {
            return Map.of();
        }
        List<ClangLine> lines = panel.getLines();
        if (lines != markedLines || index != markedIndex) {
            Function function = panel.getController().getFunction();
            marks = function == null || lines == null ? Map.of() : CodeLineMarks.of(function, lines, index);
            markedLines = lines;
            markedIndex = index;
        }
        return marks;
    }

    private List<Mark> marksAt(int y) {
        if (pixmap == null) {
            return List.of();
        }
        BigInteger line = pixmap.getIndex(y);
        return line.signum() < 0 ? List.of() : marks().getOrDefault(line.intValue(), List.of());
    }

    @Override
    public String getToolTipText(MouseEvent e) {
        return MarginTip.of(marksAt(e.getY()));
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Map<Integer, List<Mark>> shown = pixmap == null ? Map.of() : marks();
        if (shown.isEmpty()) {
            return;
        }
        Rectangle visible = getVisibleRect();
        int first = Math.max(0, pixmap.getIndex(visible.y).intValue());
        int last = pixmap.getIndex(visible.y + visible.height).intValue();
        int height = getFontMetrics(getFont()).getHeight();
        for (int line : shown.keySet()) {
            if (line >= first && line <= last) {
                int y = pixmap.getPixel(BigInteger.valueOf(line));
                KbIcons.MARGIN_PAGE.paintIcon(this, g, 1, y + Math.max(0, (height - 12) / 2));
            }
        }
    }

    // ----------------------------------------------------------------
    // DecompilerMarginProvider
    // ----------------------------------------------------------------

    @Override
    public void setProgram(Program newProgram, LayoutModel newModel, LayoutPixelIndexMap newPixmap) {
        program = newProgram;
        pixmap = newPixmap;
        setModel(newModel);
        repaint();
    }

    private void setModel(LayoutModel newModel) {
        if (model != newModel) {
            if (model != null) {
                model.removeLayoutModelListener(this);
            }
            model = newModel;
            if (model != null) {
                model.addLayoutModelListener(this);
            }
        }
    }

    @Override
    public void setOptions(ghidra.app.decompiler.DecompileOptions options) {
        setFont(options.getDefaultFont());
        repaint();
    }

    @Override
    public Component getComponent() {
        return this;
    }

    @Override
    public void modelSizeChanged(IndexMapper mapper) {
        repaint();
    }

    @Override
    public void dataChanged(BigInteger start, BigInteger end) {
        repaint();
    }
}
