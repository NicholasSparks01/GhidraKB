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
package kb.mentions;

import ghidra.program.model.listing.Program;
import ghidra.util.Msg;
import kb.model.KbPage;

import javax.swing.SwingWorker;
import javax.swing.Timer;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Keeps a {@link MentionIndex} of the open program up to date: rebuilt in the
 * background after the pages change or anything in the program does (a rename
 * can change what a link leads to), and swapped in whole once it's ready.
 * Until then the previous one stays in use. Used from the Swing thread only.
 *
 * One build runs at a time. Changes to the program arrive in floods during
 * auto-analysis; they're answered at most every {@value #PROGRAM_DELAY_MS} ms,
 * or less often if building takes long.
 */
public final class MentionWatcher {

    private static final int PROGRAM_DELAY_MS = 1000;
    /** Spend at most about a tenth of the time building. */
    private static final int REST_FACTOR = 10;

    private final BooleanSupplier wanted;
    private final Consumer<MentionIndex> onReady;
    private final Timer delay;

    private Program program;
    private List<KbPage> pages = List.of();
    private MentionIndex latest;
    private boolean stale;
    private SwingWorker<MentionIndex, Void> building;
    private long lastBuildMs;

    /**
     * @param wanted whether anything on screen uses the index; if not, it's
     *        left out of date until {@link #wake}
     * @param onReady called with each new index
     */
    public MentionWatcher(BooleanSupplier wanted, Consumer<MentionIndex> onReady) {
        this.wanted = wanted;
        this.onReady = onReady;
        delay = new Timer(PROGRAM_DELAY_MS, e -> wake());
        delay.setRepeats(false);
    }

    /** The last index built for this program, maybe a moment out of date;
     *  null if there's none yet. */
    public MentionIndex latest() {
        return latest;
    }

    public void setProgram(Program newProgram) {
        program = newProgram;
        pages = List.of();
        latest = null;
        stale = false; // until its pages are here
        delay.stop();
        if (building != null) {
            building.cancel(false);
            building = null;
        }
    }

    public void setPages(List<KbPage> newPages) {
        pages = newPages;
        stale = true;
        delay.stop();
        wake();
    }

    public void programChanged() {
        stale = true;
        if (!delay.isRunning()) {
            delay.setInitialDelay((int) Math.max(PROGRAM_DELAY_MS, Math.min(60_000, lastBuildMs * REST_FACTOR)));
            delay.start();
        }
    }

    /** Brings the index up to date if it's out of date and wanted, and no
     *  build or delay is under way. */
    public void wake() {
        if (!stale || building != null || delay.isRunning() || program == null || program.isClosed()
                || !wanted.getAsBoolean()) {
            return;
        }
        stale = false;
        Program p = program;
        List<MentionIndexBuilder.PageLinks> links = MentionIndexBuilder.linksOf(pages);
        building = new SwingWorker<>() {
            private long took;

            @Override
            protected MentionIndex doInBackground() {
                long start = System.nanoTime();
                MentionIndex index = MentionIndexBuilder.buildFrom(p, links);
                took = (System.nanoTime() - start) / 1_000_000;
                return index;
            }

            @Override
            protected void done() {
                if (building != this) {
                    return; // for a program that's no longer shown
                }
                building = null;
                try {
                    latest = get();
                    lastBuildMs = took;
                } catch (InterruptedException | ExecutionException | CancellationException e) {
                    // The program changed (or closed) part way. A change
                    // brings another go.
                    Msg.debug(MentionWatcher.this, "Could not index Knowledge Base links", e);
                    wake();
                    return;
                }
                onReady.accept(latest);
                wake(); // something may have changed meanwhile
            }
        };
        building.execute();
    }
}
