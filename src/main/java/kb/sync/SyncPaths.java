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
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

/**
 * Which files under a sync folder belong to the Knowledge Base. Shared by
 * {@link MarkdownSyncEngine} (what to reconcile) and
 * {@link SyncFolderWatcher} (what to watch) so the two can never disagree.
 *
 * Anything under a dot-folder (relative to the sync root) is ignored:
 * {@code .obsidian/} (app state), {@code .git/}, and in particular
 * {@code .trash/}, where Obsidian moves deleted notes when it's set to "Move
 * to Obsidian trash". A trashed note keeps its {@code id} frontmatter, so if
 * it were scanned, a note deleted in Obsidian would be treated as the same
 * page moved to the vault root and moved back out of the trash, instead of
 * being reported as deleted.
 */
public final class SyncPaths {

    private SyncPaths() {
    }

    /** True if any path segment of {@code path} below {@code root} starts
     *  with a dot. The root itself (and anything above it) never counts, so
     *  a sync folder that itself lives inside a dot-folder still works. */
    public static boolean isHidden(Path root, Path path) {
        Path relative = root.normalize().relativize(path.normalize());
        for (Path part : relative) {
            String name = part.toString();
            if (name.startsWith(".") && !name.equals(".") && !name.equals("..")) {
                return true;
            }
        }
        return false;
    }

    /** Every {@code .md} file under root, skipping hidden folders and
     *  files without descending into them. */
    public static List<Path> findMarkdownFiles(Path root) throws IOException {
        List<Path> files = new ArrayList<>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                return isHidden(root, dir) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (attrs.isRegularFile() && file.getFileName().toString().endsWith(".md")
                        && !isHidden(root, file)) {
                    files.add(file);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                // Best-effort, like the rest of sync: one unreadable entry
                // shouldn't stop the whole folder from syncing.
                return FileVisitResult.CONTINUE;
            }
        });
        return files;
    }
}
