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
package kb;

import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Program;
import ghidra.program.util.ProgramLocation;
import ghidra.util.Msg;
import kb.mentions.MentionIndex;
import kb.mentions.MentionIndexBuilder;
import kb.model.KbPage;
import kb.ui.MentionsPanel;

import javax.swing.JComponent;
import javax.swing.Timer;
import java.awt.event.HierarchyEvent;
import java.util.List;

/**
 * Keeps the "Mentioned here" panel in step with the Listing/Decompiler
 * cursor: which pages link to the spot, the function or the data type under
 * it.
 *
 * Work is lazy and coalesced. The index of resolved links is rebuilt only
 * when it's needed and stale -- after the pages change, or after anything in
 * the Program changes (a rename can change what a link resolves to). Cursor
 * moves update the panel at most every {@value #CURSOR_DELAY_MS} ms, Program
 * changes (which arrive in floods during auto-analysis) at most every
 * {@value #PROGRAM_CHANGE_DELAY_MS} ms, and nothing runs while the panel
 * isn't on screen.
 */
public class MentionsController {

    private static final int CURSOR_DELAY_MS = 150;
    private static final int PROGRAM_CHANGE_DELAY_MS = 1000;

    private final MentionsPanel panel;
    private final Timer cursorTimer;
    private final Timer programChangeTimer;

    private Program program;
    private List<KbPage> pages = List.of();
    private MentionIndex index;
    private Address cursor;
    private boolean updatePending;

    public MentionsController(MentionsPanel.Listener listener) {
        panel = new MentionsPanel(listener);
        cursorTimer = coalescingTimer(CURSOR_DELAY_MS);
        programChangeTimer = coalescingTimer(PROGRAM_CHANGE_DELAY_MS);
        panel.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && panel.isShowing()
                    && updatePending) {
                update();
            }
        });
    }

    public JComponent getComponent() {
        return panel;
    }

    public void setProgram(Program newProgram) {
        if (newProgram == program) {
            return;
        }
        program = newProgram;
        pages = List.of();
        index = null;
        cursor = null;
        scheduleNow();
    }

    /** The page list was reloaded (or a page's links may have changed). */
    public void pagesChanged(List<KbPage> newPages) {
        pages = newPages;
        index = null;
        scheduleNow();
    }

    /** Something in the Program changed; what links resolve to may have too. */
    public void programContentChanged() {
        index = null;
        if (!programChangeTimer.isRunning()) {
            programChangeTimer.start();
        }
    }

    public void locationChanged(ProgramLocation loc) {
        if (loc == null || loc.getProgram() != program) {
            return;
        }
        Address addr = loc.getByteAddress() != null ? loc.getByteAddress() : loc.getAddress();
        if (addr == null || addr.equals(cursor)) {
            return;
        }
        cursor = addr;
        if (!cursorTimer.isRunning()) {
            cursorTimer.start();
        }
    }

    private void scheduleNow() {
        cursorTimer.stop();
        update();
    }

    private Timer coalescingTimer(int delayMs) {
        Timer t = new Timer(delayMs, e -> update());
        t.setRepeats(false);
        return t;
    }

    private void update() {
        if (!panel.isShowing()) {
            updatePending = true;
            return;
        }
        updatePending = false;
        if (program == null || program.isClosed()) {
            panel.showMessage(null, "No program is open.");
            return;
        }
        if (cursor == null) {
            panel.showMessage(null,
                    "Move the cursor in the Listing or Decompiler to see the pages that mention it.");
            return;
        }
        try {
            if (index == null) {
                index = MentionIndexBuilder.build(program, pages);
            }
            MentionIndexBuilder.Cursor c = MentionIndexBuilder.describe(program, cursor);
            String context = c.function() == null ? cursor.toString()
                    : c.function().getName() + " @ " + cursor;
            panel.showMatches(context, index.find(c.address(), c.functionBody(), c.dataTypePaths()));
        } catch (RuntimeException e) {
            // A background convenience: never let a lookup failure (e.g. the
            // Program changing mid-update) surface as an error dialog.
            Msg.debug(this, "Could not update Knowledge Base mentions", e);
            index = null;
        }
    }
}
