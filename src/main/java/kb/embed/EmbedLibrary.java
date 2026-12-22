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
package kb.embed;

import ghidra.app.decompiler.DecompileOptions;
import ghidra.program.model.listing.Program;
import ghidra.util.Msg;
import ghidra.util.task.TaskMonitor;
import ghidra.util.task.TaskMonitorAdapter;

import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;

/**
 * What the open program's embeds show, for the page view: read in the
 * background (decompiling can take seconds), remembered, and read again
 * after the program changes. Used from the Swing thread only.
 *
 * {@link #get} always answers at once: with what was last read, or with a
 * "still reading" placeholder the first time. When something new has been
 * read, {@code onChange} runs so the page can be drawn again.
 */
public final class EmbedLibrary {

    private static final int REMEMBERED = 200;
    /** How long the program must be quiet before embeds are read again... */
    private static final int QUIET_MS = 1200;
    /** ...unless it's been changing without a pause for this long. */
    private static final int LONGEST_WAIT_MS = 10_000;

    private record Entry(EmbedContent content, long generation) {
    }

    private final Function<Program, DecompileOptions> options;
    private final Runnable onChange;
    private final Timer refreshTimer;
    private final Timer changeTimer;
    private final Map<Embed, Entry> entries = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Embed, Entry> eldest) {
            return size() > REMEMBERED;
        }
    };
    /** Waiting to be read, or being read, for the current generation. */
    private final Set<Embed> underway = new HashSet<>();

    private Program program;
    private Session session;
    /** Goes up when the program changes: older entries are out of date. */
    private long generation;
    private long changingSince;

    /** @param options the decompiler settings to use; asked on the Swing
     *         thread */
    public EmbedLibrary(Function<Program, DecompileOptions> options, Runnable onChange) {
        this.options = options;
        this.onChange = onChange;
        refreshTimer = oneShot(QUIET_MS, this::startGeneration);
        changeTimer = oneShot(80, onChange);
    }

    private static Timer oneShot(int delay, Runnable action) {
        Timer t = new Timer(delay, e -> action.run());
        t.setRepeats(false);
        return t;
    }

    /** One program's worth of reading: a thread and a decompiler. */
    private static final class Session {
        final ExecutorService thread = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "Knowledge Base embeds");
            t.setDaemon(true);
            return t;
        });
        final TaskMonitor monitor = new TaskMonitorAdapter(true);
        EmbedReader reader; // on the thread only
        DecompileOptions readerOptions; // likewise

        void end() {
            monitor.cancel();
            thread.execute(() -> {
                if (reader != null) {
                    reader.close();
                }
            });
            thread.shutdown();
        }
    }

    /** Switches to this program (null: none). */
    public void setProgram(Program newProgram) {
        if (newProgram == program) {
            return;
        }
        refreshTimer.stop();
        changeTimer.stop();
        if (session != null) {
            session.end();
            session = null;
        }
        entries.clear();
        underway.clear();
        currentOptions = null;
        program = newProgram;
        generation++;
    }

    /** The program changed (not just its pages): read what's on show again
     *  once it settles. */
    public void programChanged() {
        long now = System.currentTimeMillis();
        if (!refreshTimer.isRunning()) {
            changingSince = now;
        } else if (now - changingSince > LONGEST_WAIT_MS) {
            return; // due shortly: let it come
        }
        refreshTimer.restart();
    }

    private void startGeneration() {
        generation++;
        underway.clear();
        currentOptions = null;
        onStale.run();
    }

    private Runnable onStale = () -> {
    };

    /** Runs when what's been read is out of date: call {@link #refresh} with
     *  the embeds on show. */
    public void onStale(Runnable action) {
        onStale = action;
    }

    /** Reads these again if they're out of date. */
    public void refresh(Collection<Embed> embeds) {
        for (Embed e : embeds) {
            get(e);
        }
    }

    public EmbedContent get(Embed embed) {
        if (program == null || program.isClosed()) {
            return EmbedContent.problem(null, embed.target(), "No program is open.");
        }
        Entry entry = entries.get(embed);
        if ((entry == null || entry.generation() != generation) && underway.add(embed)) {
            read(embed);
        }
        return entry == null ? EmbedContent.pending(embed) : entry.content();
    }

    private DecompileOptions currentOptions;

    private void read(Embed embed) {
        if (session == null) {
            session = new Session();
        }
        if (currentOptions == null) {
            currentOptions = options.apply(program);
        }
        Session s = session;
        Program p = program;
        DecompileOptions wanted = currentOptions;
        long at = generation;
        s.thread.execute(() -> {
            if (s.monitor.isCancelled()) {
                return;
            }
            EmbedContent content;
            try {
                if (s.reader == null) {
                    s.reader = new EmbedReader(p, wanted);
                } else if (s.readerOptions != wanted) {
                    s.reader.setOptions(wanted);
                }
                s.readerOptions = wanted;
                content = s.reader.read(embed, s.monitor);
            } catch (Exception e) {
                // The program changed or closed while it was being read. A
                // change brings another go.
                Msg.debug(EmbedLibrary.class, "Could not read an embed", e);
                content = EmbedContent.problem(null, embed.target(), "It couldn't be read just now.");
            }
            EmbedContent result = content;
            SwingUtilities.invokeLater(() -> finished(s, embed, result, at));
        });
    }

    private void finished(Session from, Embed embed, EmbedContent content, long at) {
        if (from != session) {
            return; // for a program that's no longer open here
        }
        Entry before = entries.get(embed);
        if (before != null && before.generation() > at) {
            return;
        }
        entries.put(embed, new Entry(content, at));
        if (at == generation) {
            underway.remove(embed);
        }
        if (before == null || !sameText(before.content(), content)) {
            changeTimer.restart();
        }
    }

    private static boolean sameText(EmbedContent a, EmbedContent b) {
        return java.util.Objects.equals(a.title(), b.title()) && java.util.Objects.equals(a.detail(), b.detail())
                && java.util.Objects.equals(a.problem(), b.problem()) && a.more() == b.more()
                && a.textLines().equals(b.textLines());
    }

    public void dispose() {
        setProgram(null);
    }
}
