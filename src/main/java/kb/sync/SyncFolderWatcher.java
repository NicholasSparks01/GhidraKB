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
package kb.sync;

import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

/**
 * Watches a sync folder, recursively, for changes made outside Ghidra (e.g.
 * by Obsidian) and invokes a callback so {@link MarkdownSyncEngine#reconcile}
 * can run without the user having to manually trigger a refresh.
 *
 * {@link WatchService} doesn't support recursive watching natively -- every
 * directory has to be registered individually, including ones created
 * later, which are picked up as they're discovered via their own
 * ENTRY_CREATE event on an already-watched parent.
 *
 * The callback runs on this watcher's own background thread, not the EDT --
 * this class has no Swing/Ghidra dependency (matching the rest of
 * kb.sync), so callers that need to touch Swing or Program state must hop
 * over via {@code SwingUtilities.invokeLater} themselves, and are
 * responsible for debouncing (editors/syncing tools fire several rapid
 * filesystem events per logical save).
 */
public class SyncFolderWatcher {

    private final Path root;
    private final WatchService watchService;
    private final Map<WatchKey, Path> watchedDirs = new HashMap<>();
    private final Thread thread;
    private final AtomicBoolean running = new AtomicBoolean(true);

    public SyncFolderWatcher(Path root, Runnable onChange) throws IOException {
        this.root = root;
        this.watchService = FileSystems.getDefault().newWatchService();
        registerAll(root);
        this.thread = new Thread(() -> run(onChange), "KB Sync Folder Watcher: " + root);
        this.thread.setDaemon(true);
        this.thread.start();
    }

    public void close() {
        running.set(false);
        try {
            watchService.close();
        } catch (IOException e) {
            // Shutting down anyway.
        }
    }

    private void run(Runnable onChange) {
        while (running.get()) {
            WatchKey key;
            try {
                key = watchService.take();
            } catch (ClosedWatchServiceException | InterruptedException e) {
                return;
            }

            Path dir = watchedDirs.get(key);
            if (dir != null) {
                for (WatchEvent<?> event : key.pollEvents()) {
                    if (event.kind() == StandardWatchEventKinds.ENTRY_CREATE
                            && event.context() instanceof Path) {
                        Path child = dir.resolve((Path) event.context());
                        if (Files.isDirectory(child)) {
                            registerAll(child);
                        }
                    }
                }
            }

            if (!key.reset()) {
                watchedDirs.remove(key);
            }
            onChange.run();
        }
    }

    private void registerAll(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.filter(Files::isDirectory).filter(this::notHidden).forEach(this::register);
        } catch (IOException e) {
            // Best-effort -- a directory that can't be walked just won't be watched.
        }
    }

    /** Skips dot-directories (.obsidian, .git, .trash, ...) relative to the
     *  sync root -- watching them would mean every Obsidian workspace-state
     *  write triggers a reconcile pass for no benefit, since reconcile()
     *  only ever looks at .md files anyway. */
    private boolean notHidden(Path dir) {
        for (Path part : root.relativize(dir)) {
            if (part.toString().startsWith(".")) {
                return false;
            }
        }
        return true;
    }

    private void register(Path dir) {
        try {
            WatchKey key = dir.register(watchService,
                    StandardWatchEventKinds.ENTRY_CREATE,
                    StandardWatchEventKinds.ENTRY_MODIFY,
                    StandardWatchEventKinds.ENTRY_DELETE);
            watchedDirs.put(key, dir);
        } catch (IOException e) {
            // Best-effort.
        }
    }
}
