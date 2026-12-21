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

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Decides which of several synced files carrying the same {@code id} is the
 * real page, when a note was copied outside Ghidra (Obsidian's "Make a copy",
 * a file manager copy, a restored backup). The copy keeps the original's
 * frontmatter, id included. The other files are then imported as new pages
 * with fresh ids, the same as any new note.
 *
 * Pure (no file system access), so the choice can be unit tested.
 */
final class DuplicateIds {

    private DuplicateIds() {
    }

    /**
     * Picks the file that keeps the id, trying in order:
     * <ol>
     * <li>the file at the path the page would be written to now (its current
     *     title and parent) -- a copy gets a new name such as "Page 1.md";</li>
     * <li>a file whose modification time still equals the one recorded at
     *     the last sync -- untouched since, so not a fresh copy;</li>
     * <li>the oldest file -- a copy is newer than what it was copied from;</li>
     * <li>the first path alphabetically, so the result never depends on
     *     directory listing order.</li>
     * </ol>
     *
     * @param files two or more files with the same id
     * @param mtimes modification time of each file, in epoch millis
     * @param expectedPath where the page belongs now, or null if no page in
     *        the Program has this id
     * @param lastPushMtime the file mtime recorded at the last sync, or 0
     */
    static Path choosePrimary(List<Path> files, Map<Path, Long> mtimes, Path expectedPath,
            long lastPushMtime) {
        if (expectedPath != null) {
            Path expected = expectedPath.normalize();
            for (Path f : sorted(files)) {
                if (f.normalize().equals(expected)) {
                    return f;
                }
            }
        }
        List<Path> candidates = new ArrayList<>();
        if (lastPushMtime > 0) {
            for (Path f : files) {
                if (mtimeOf(mtimes, f) == lastPushMtime) {
                    candidates.add(f);
                }
            }
        }
        if (candidates.isEmpty()) {
            candidates.addAll(files);
        }
        return candidates.stream()
                .min(Comparator.<Path>comparingLong(f -> mtimeOf(mtimes, f))
                        .thenComparing(Path::toString))
                .orElseThrow();
    }

    private static long mtimeOf(Map<Path, Long> mtimes, Path f) {
        Long m = mtimes.get(f);
        return m == null ? Long.MAX_VALUE : m;
    }

    private static List<Path> sorted(List<Path> files) {
        List<Path> copy = new ArrayList<>(files);
        copy.sort(Comparator.comparing(Path::toString));
        return copy;
    }
}
