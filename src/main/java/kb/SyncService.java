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

import ghidra.program.model.listing.Program;
import ghidra.util.Msg;
import kb.model.KbPage;
import kb.sync.MarkdownSyncEngine;
import kb.sync.SyncFolderWatcher;
import kb.sync.SyncSettings;

import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Objects;

/**
 * Sync orchestration for the Program. Wraps the kb.sync classes with
 * the EDT-hopping and debouncing a live UI needs.An instance of this needs
 * to outlive a single call. A background watcher and its timer persists
 * between the "start watching" call and whenever a file change happens later.
 * So the callers should keep one instance per active Program.
 */
public class SyncService {

    private final Program program;
    private final SyncSettings settings;

    private SyncFolderWatcher watcher;
    private String activeWatcherFolderPath;
    private Timer debounceTimer;

    public SyncService(Program program) {
        this.program = program;
        this.settings = new SyncSettings(program);
    }

    public boolean isConfigured() {
        return settings.isConfigured();
    }

    public String getFolderPath() {
        return settings.getFolderPath();
    }

    public void setFolderPath(String path) {
        int txId = settings.startTransaction();
        try {
            settings.setFolderPath(path);
        } finally {
            settings.endTransaction(txId);
        }
    }

    public void disable() {
        int txId = settings.startTransaction();
        try {
            settings.clear();
        } finally {
            settings.endTransaction(txId);
        }
    }

    public int countUnrecognizedFiles(List<KbPage> currentPages, String folderPath) throws IOException {
        return new MarkdownSyncEngine(program).countUnrecognizedFiles(currentPages, folderPath);
    }

    /** One reconcile pass; true if it changed any page or file. Safe off
     *  the Swing thread (the resolver is asked from the calling thread). */
    public boolean reconcile(MarkdownSyncEngine.ConflictResolver resolver) {
        if (new PageService(program).countNewer() > 0) {
            // The files of pages this version can't read would look like new
            // notes, and be added a second time.
            return false;
        }
        return new MarkdownSyncEngine(program).reconcile(resolver);
    }

    public void notifyPageDeleted(KbPage page) {
        new MarkdownSyncEngine(program).notifyPageDeleted(page);
    }

    /** Starts (or restarts, if the configured folder changed) a background
     *  watch on the sync folder, with rapid bursts of filesystem events
     *  already debounced into one call to onSettled, already on the EDT.
     *  Cheap to call on every refresh: a no-op whenever the desired folder
     *  already matches what's being watched. */
    public void ensureWatching(Runnable onSettled) {
        String desiredPath = settings.getFolderPath();
        // Retry on every call if we don't already have a working watcher
        // for the desired path -- e.g. so a previous failure (folder
        // briefly unreadable) doesn't permanently wedge sync off.
        boolean alreadyCorrect = Objects.equals(desiredPath, activeWatcherFolderPath)
                && (desiredPath == null || watcher != null);
        if (alreadyCorrect) {
            return;
        }
        stopWatching();
        activeWatcherFolderPath = desiredPath;
        if (desiredPath == null) {
            return;
        }
        try {
            Path root = Paths.get(desiredPath);
            Files.createDirectories(root);
            watcher = new SyncFolderWatcher(root,
                    () -> SwingUtilities.invokeLater(() -> debounce(onSettled)));
        } catch (IOException e) {
            Msg.error(this, "Could not watch the sync folder for external changes", e);
        }
    }

    public void stopWatching() {
        if (watcher != null) {
            watcher.close();
            watcher = null;
        }
        activeWatcherFolderPath = null;
    }

    /** Editors and sync tools fire several rapid filesystem events per
     *  logical save, so this collapses a burst into one call via a short
     *  idle timer rather than running a full reconcile per event. */
    private void debounce(Runnable onSettled) {
        if (debounceTimer != null && debounceTimer.isRunning()) {
            debounceTimer.restart();
            return;
        }
        debounceTimer = new Timer(400, e -> onSettled.run());
        debounceTimer.setRepeats(false);
        debounceTimer.start();
    }
}
