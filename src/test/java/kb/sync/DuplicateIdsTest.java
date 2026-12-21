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

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Which of several files with the same id stays the real page. Getting this
 * wrong means the copy takes over the page and the original is re-imported
 * (or, before this existed, silently ignored).
 */
public class DuplicateIdsTest {

    private static final Path ROOT = Path.of("vault");
    private static final Path ORIGINAL = ROOT.resolve("Networking/TCP.md");
    private static final Path COPY = ROOT.resolve("Networking/TCP 1.md");

    @Test
    public void fileAtExpectedPathWinsEvenIfNewer() {
        Map<Path, Long> mtimes = Map.of(ORIGINAL, 500L, COPY, 100L);
        assertEquals(ORIGINAL, DuplicateIds.choosePrimary(List.of(COPY, ORIGINAL), mtimes, ORIGINAL, 0L));
    }

    @Test
    public void expectedPathMatchIgnoresNonNormalizedForm() {
        Path messy = ROOT.resolve("Networking/./TCP.md");
        Map<Path, Long> mtimes = Map.of(messy, 500L, COPY, 100L);
        assertEquals(messy, DuplicateIds.choosePrimary(List.of(COPY, messy), mtimes, ORIGINAL, 0L));
    }

    @Test
    public void untouchedSinceLastSyncWinsWhenNeitherIsAtExpectedPath() {
        // Page renamed in Ghidra but not yet pushed: neither file is where
        // the page now belongs. The one unchanged since the last sync is
        // the original, even though it's not the oldest.
        Path renamedTarget = ROOT.resolve("Networking/TCP stack.md");
        Map<Path, Long> mtimes = Map.of(ORIGINAL, 300L, COPY, 200L);
        assertEquals(ORIGINAL,
                DuplicateIds.choosePrimary(List.of(COPY, ORIGINAL), mtimes, renamedTarget, 300L));
    }

    @Test
    public void oldestWinsWithoutOtherEvidence() {
        Map<Path, Long> mtimes = Map.of(ORIGINAL, 100L, COPY, 200L);
        assertEquals(ORIGINAL, DuplicateIds.choosePrimary(List.of(COPY, ORIGINAL), mtimes, null, 0L));
        // lastPushMtime that matches neither file falls through to oldest.
        assertEquals(ORIGINAL, DuplicateIds.choosePrimary(List.of(COPY, ORIGINAL), mtimes, null, 999L));
    }

    @Test
    public void tieIsBrokenByPathSoOrderDoesNotMatter() {
        Map<Path, Long> mtimes = Map.of(ORIGINAL, 100L, COPY, 100L);
        Path first = DuplicateIds.choosePrimary(List.of(COPY, ORIGINAL), mtimes, null, 0L);
        Path second = DuplicateIds.choosePrimary(List.of(ORIGINAL, COPY), mtimes, null, 0L);
        assertEquals(first, second);
    }

    @Test
    public void threeCopiesPickExactlyTheExpectedOne() {
        Path copy2 = ROOT.resolve("Elsewhere/TCP.md");
        Map<Path, Long> mtimes = Map.of(ORIGINAL, 300L, COPY, 100L, copy2, 50L);
        assertEquals(ORIGINAL,
                DuplicateIds.choosePrimary(List.of(copy2, COPY, ORIGINAL), mtimes, ORIGINAL, 0L));
    }
}
