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
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Program;
import ghidra.program.util.ProgramLocation;
import ghidra.util.Msg;
import ghidra.util.task.TaskMonitor;
import kb.discovery.DiscoveryService;
import kb.discovery.KnowledgeMap;
import kb.mentions.MentionIndex;
import kb.mentions.MentionIndexBuilder;
import kb.mentions.MentionWatcher;
import kb.model.KbPage;
import kb.ui.DiscoveryPanel;
import kb.ui.DiscoveryRenderer;
import kb.ui.MentionsPanel;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.event.HierarchyEvent;
import java.util.List;
import java.util.function.BiFunction;

/**
 * Keeps the "Mentioned here" panel in step with the Listing/Decompiler
 * cursor: which pages link to the spot, the function or the data type under
 * it -- and, with Knowledge Discovery on, the "Around this function" section
 * under it: what's documented around the function at the cursor (worked
 * out in the background, and only again once the function, the pages or
 * the Program change).
 *
 * The index of resolved links comes from a {@link MentionWatcher}, which
 * rebuilds it in the background after the pages or the Program change; the
 * margin icons ({@link MarginIcons}) show the same index. Cursor moves update
 * the panel at most every {@value #CURSOR_DELAY_MS} ms, and nothing runs
 * while neither is on screen.
 */
public class MentionsController {

    private static final int CURSOR_DELAY_MS = 150;

    private final MentionsPanel panel;
    private final DiscoveryPanel discoveryPanel;
    private final BiFunction<Program, List<KbPage>, KnowledgeMap> knowledge;
    private final JPanel root = new JPanel(new BorderLayout());
    private final JSplitPane split;
    private boolean discoveryEnabled = true;
    private SwingWorker<?, ?> discoveryWorker;
    private String discoveryKey;
    private final Timer cursorTimer;
    private final MentionWatcher watcher;
    private final MarginIcons margins;

    private Program program;
    private List<KbPage> pages = List.of();
    private Address cursor;
    private boolean updatePending;

    public MentionsController(MentionsPanel.Listener listener, DiscoveryPanel.Listener discoveryListener,
            BiFunction<Program, List<KbPage>, KnowledgeMap> knowledge, MarginIcons margins) {
        this.margins = margins;
        panel = new MentionsPanel(listener);
        discoveryPanel = new DiscoveryPanel(discoveryListener);
        this.knowledge = knowledge;
        split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, panel, discoveryPanel);
        split.setResizeWeight(0.35);
        split.setBorder(BorderFactory.createEmptyBorder());
        root.add(split, BorderLayout.CENTER);
        cursorTimer = coalescingTimer(CURSOR_DELAY_MS);
        watcher = new MentionWatcher(() -> panel.isShowing() || margins.isEnabled(), this::indexReady);
        panel.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && panel.isShowing()
                    && updatePending) {
                update();
            }
        });
    }

    /** Shows or hides the icons in the Listing's and Decompiler's margins
     *  (Tool Options). */
    public void setMarginIconsEnabled(boolean enabled) {
        margins.setEnabled(enabled);
        watcher.wake();
    }

    public void dispose() {
        watcher.setProgram(null);
        margins.dispose();
    }

    private void indexReady(MentionIndex index) {
        margins.show(program, index);
        update();
    }

    public JComponent getComponent() {
        return root;
    }

    /** Shows or hides "Around this function" (Tool Options). */
    public void setDiscoveryEnabled(boolean enabled) {
        if (enabled == discoveryEnabled) {
            return;
        }
        discoveryEnabled = enabled;
        root.removeAll();
        if (enabled) {
            split.setTopComponent(panel);
            root.add(split, BorderLayout.CENTER);
        } else {
            cancelDiscovery();
            root.add(panel, BorderLayout.CENTER);
        }
        discoveryKey = null;
        root.revalidate();
        root.repaint();
        scheduleNow();
    }

    public void setProgram(Program newProgram) {
        if (newProgram == program) {
            return;
        }
        program = newProgram;
        pages = List.of();
        cursor = null;
        margins.show(null, null);
        watcher.setProgram(newProgram);
        scheduleNow();
    }

    /** The page list was reloaded (or a page's links may have changed). */
    public void pagesChanged(List<KbPage> newPages) {
        pages = newPages;
        watcher.setPages(newPages);
        scheduleNow();
    }

    /** Something in the Program changed; what links resolve to may have too. */
    public void programContentChanged() {
        watcher.programChanged();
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
            showDiscoveryMessage("No program is open.");
            return;
        }
        if (cursor == null) {
            panel.showMessage(null,
                    "Move the cursor in the Listing or Decompiler to see the pages that mention it.");
            showDiscoveryMessage("Put the cursor in a function to see what's documented around it.");
            return;
        }
        try {
            watcher.wake(); // in case it held off while nothing was on screen
            MentionIndex index = watcher.latest();
            MentionIndexBuilder.Cursor c = MentionIndexBuilder.describe(program, cursor);
            String context = c.function() == null ? cursor.toString()
                    : c.function().getName() + " @ " + cursor;
            if (index == null) {
                panel.showMessage(context, "Looking for pages that mention this\u2026");
            } else {
                panel.showMatches(context, index.find(c.address(), c.functionBody(), c.dataTypePaths()));
            }
            if (discoveryEnabled) {
                updateDiscovery(c.function());
            }
        } catch (RuntimeException e) {
            // A background convenience: never let a lookup failure (e.g. the
            // Program changing mid-update) surface as an error dialog.
            Msg.debug(this, "Could not update Knowledge Base mentions", e);
        }
    }

    private void showDiscoveryMessage(String text) {
        cancelDiscovery();
        discoveryKey = null;
        discoveryPanel.showMessage(null, text);
    }

    private void cancelDiscovery() {
        if (discoveryWorker != null) {
            discoveryWorker.cancel(false);
            discoveryWorker = null;
        }
    }

    /** Works out what's documented around the function in the background,
     *  unless nothing that affects it has changed since last time. */
    private void updateDiscovery(Function function) {
        if (function == null) {
            showDiscoveryMessage("Put the cursor in a function to see what's documented around it.");
            return;
        }
        Program p = program;
        List<KbPage> pagesNow = pages;
        String key = function.getEntryPoint() + "|" + p.getModificationNumber() + "|"
                + System.identityHashCode(pagesNow) + "|" + kb.ui.KbTheme.isDark();
        if (key.equals(discoveryKey)) {
            return;
        }
        discoveryKey = key;
        cancelDiscovery();
        String context = function.getName();
        SwingWorker<DiscoveryService.FunctionInsight, Void> worker = new SwingWorker<>() {
            @Override
            protected DiscoveryService.FunctionInsight doInBackground() {
                KnowledgeMap map = knowledge.apply(p, pagesNow);
                return DiscoveryService.insight(p, map, function, TaskMonitor.DUMMY);
            }

            @Override
            protected void done() {
                if (discoveryWorker != this || isCancelled()) {
                    return;
                }
                discoveryWorker = null;
                try {
                    discoveryPanel.showInsight(context, DiscoveryRenderer.render(get()));
                } catch (Exception e) {
                    // The Program changed (or closed) mid-way; the next
                    // update will try again.
                    Msg.debug(MentionsController.this, "Knowledge Discovery failed", e);
                    discoveryKey = null;
                }
            }
        };
        discoveryWorker = worker;
        worker.execute();
    }
}
