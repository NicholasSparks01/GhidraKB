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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import kb.model.KbPage;
import kb.model.UserTemplates;
import kb.storage.KbPageCodec;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Syncing pages with a real folder of markdown files. */
public class MarkdownSyncEngineTest {

    /** Pages in memory, copied in and out like the Program store does. */
    static final class MemoryPages implements PageRepository {
        final Map<String, String> encoded = new LinkedHashMap<>();
        int saves;
        int deletes;
        int openTx;

        @Override
        public List<KbPage> loadAll() {
            List<KbPage> pages = new ArrayList<>();
            encoded.forEach((id, body) -> {
                KbPage p = new KbPage();
                p.setId(id);
                KbPageCodec.decode(p, body);
                pages.add(p);
            });
            return pages;
        }

        @Override
        public void save(KbPage page) {
            assertTrue("saved outside a transaction", openTx > 0);
            saves++;
            encoded.put(page.getId(), KbPageCodec.encode(page));
        }

        @Override
        public void delete(String pageId) {
            assertTrue("deleted outside a transaction", openTx > 0);
            deletes++;
            encoded.remove(pageId);
        }

        @Override
        public int begin(String description) {
            return ++openTx;
        }

        @Override
        public void end(int tx, boolean commit) {
            openTx--;
        }

        KbPage get(String id) {
            return loadAll().stream().filter(p -> p.getId().equals(id)).findFirst().orElse(null);
        }

        KbPage byTitle(String title) {
            return loadAll().stream().filter(p -> p.getTitle().equals(title)).findFirst().orElse(null);
        }

        void put(KbPage page) {
            encoded.put(page.getId(), KbPageCodec.encode(page));
        }
    }

    /** Sync markers in memory. */
    static final class MemoryState implements SyncState {
        String folder;
        final Map<String, String[]> hashes = new HashMap<>();
        final Map<String, Long> syncedAt = new HashMap<>();
        final Map<String, Long> mtimes = new HashMap<>();

        @Override
        public String getFolderPath() {
            return folder;
        }

        @Override
        public String getPageHash(String id) {
            return hashes.containsKey(id) ? hashes.get(id)[0] : null;
        }

        @Override
        public String getFileHash(String id) {
            return hashes.containsKey(id) ? hashes.get(id)[1] : null;
        }

        @Override
        public long getLastSyncedAt(String id) {
            return syncedAt.getOrDefault(id, 0L);
        }

        @Override
        public long getLastPushMtime(String id) {
            return mtimes.getOrDefault(id, 0L);
        }

        @Override
        public void markSynced(String id, String pageHash, String fileHash, long fileMtime) {
            hashes.put(id, new String[] { pageHash, fileHash });
            mtimes.put(id, fileMtime);
            syncedAt.remove(id);
        }

        @Override
        public void clearPageMarkers(String id) {
            hashes.remove(id);
            mtimes.remove(id);
            syncedAt.remove(id);
        }

        @Override
        public int startTransaction() {
            return 1;
        }

        @Override
        public void endTransaction(int tx) {
        }
    }

    /** Records what it was asked and answers as told. */
    static final class Answers implements MarkdownSyncEngine.ConflictResolver {
        MarkdownSyncEngine.Resolution resolution = MarkdownSyncEngine.Resolution.KEEP_GHIDRA;
        boolean deletePage = true;
        final List<String> conflicts = new ArrayList<>();
        final List<String> deletions = new ArrayList<>();
        java.util.function.IntSupplier openTx = () -> 0; // set by the test that owns it

        @Override
        public MarkdownSyncEngine.Resolution resolveConflict(KbPage internalPage, ExternalPage externalPage) {
            assertEquals("asked inside a transaction", 0, openTx.getAsInt());
            conflicts.add(internalPage.getTitle());
            return resolution;
        }

        @Override
        public boolean confirmDeleted(KbPage internalPage) {
            assertEquals("asked inside a transaction", 0, openTx.getAsInt());
            deletions.add(internalPage.getTitle());
            return deletePage;
        }
    }

    private Path root;
    private MemoryPages pages;
    private MemoryState state;
    private Answers answers;
    private MarkdownSyncEngine engine;

    @Before
    public void setUp() throws IOException {
        root = Files.createTempDirectory("kb-sync-test");
        pages = new MemoryPages();
        state = new MemoryState();
        state.folder = root.toString();
        answers = new Answers();
        answers.openTx = () -> pages.openTx;
        engine = new MarkdownSyncEngine(pages, state, Files::deleteIfExists);
    }

    @After
    public void tearDown() throws IOException {
        try (Stream<Path> all = Files.walk(root)) {
            for (Path p : all.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private KbPage page(String title, KbPage parent, String body, String... tags) {
        KbPage p = new KbPage(title, parent == null ? null : parent.getId(), "me");
        p.setMarkdownBody(body);
        p.setTags(List.of(tags));
        pages.put(p);
        return p;
    }

    private void sync() {
        engine.reconcile(answers);
        assertEquals("a transaction was left open", 0, pages.openTx);
    }

    /** Syncs, then checks a second pass right after changes nothing. */
    private void syncAndSettle() {
        sync();
        int saves = pages.saves;
        Map<Path, String> before = files();
        sync();
        assertEquals("a second pass saved pages", saves, pages.saves);
        assertEquals("a second pass changed files", before, files());
        assertTrue(answers.conflicts.isEmpty());
    }

    private Map<Path, String> files() {
        Map<Path, String> out = new java.util.TreeMap<>();
        try (Stream<Path> all = Files.walk(root)) {
            for (Path p : all.filter(Files::isRegularFile).toList()) {
                out.put(root.relativize(p), Files.readString(p));
            }
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        return out;
    }

    private Path file(String relative) {
        return root.resolve(relative);
    }

    private static String bodyOf(Path file) throws IOException {
        return MarkdownFrontmatter.parse(Files.readString(file)).body;
    }

    /** Rewrites a note's body as an editor would, keeping its frontmatter. */
    private static void editBody(Path file, String body) throws IOException {
        MarkdownFrontmatter fm = MarkdownFrontmatter.parse(Files.readString(file));
        fm.body = body;
        Files.writeString(file, fm.render());
    }

    private static void edit(KbPage page, MemoryPages pages, String body) {
        page.setMarkdownBody(body);
        page.setLastModifiedAt(page.getLastModifiedAt() + 1000);
        pages.put(page);
    }

    // ----------------------------------------------------------------

    @Test
    public void pagesBecomeNestedFilesWithTheirIds() throws IOException {
        KbPage boot = page("Boot", null, "Reset vector at 0x0.", "triage");
        KbPage hdr = page("Header", boot, "Magic is `FWM1`.");
        syncAndSettle();
        assertEquals(boot.getId(), MarkdownFrontmatter.parse(Files.readString(file("Boot.md"))).id);
        assertEquals(List.of("triage"), MarkdownFrontmatter.parse(Files.readString(file("Boot.md"))).tags);
        assertEquals(hdr.getId(), MarkdownFrontmatter.parse(Files.readString(file("Boot/Header.md"))).id);
        assertEquals("Magic is `FWM1`.", bodyOf(file("Boot/Header.md")).trim());
    }

    @Test
    public void newNotesBecomePagesUnderTheirFolderNotes() throws IOException {
        Files.createDirectories(file("Crypto"));
        Files.writeString(file("Crypto.md"), "AES notes\n");
        Files.writeString(file("Crypto/Key schedule.md"), "---\ntags: [aes]\n---\nRound keys\n");
        syncAndSettle();
        KbPage crypto = pages.byTitle("Crypto");
        KbPage keys = pages.byTitle("Key schedule");
        assertEquals(keys.getParentId(), crypto.getId());
        assertEquals(List.of("aes"), keys.getTags());
        assertEquals(keys.getId(), MarkdownFrontmatter.parse(Files.readString(file("Crypto/Key schedule.md"))).id);
    }

    @Test
    public void editsFlowBothWays() throws IOException {
        KbPage p = page("Strings", null, "one");
        syncAndSettle();

        edit(p, pages, "two");
        syncAndSettle();
        assertEquals("two", bodyOf(file("Strings.md")).trim());

        editBody(file("Strings.md"), "three\n");
        syncAndSettle();
        assertEquals("three", pages.get(p.getId()).getMarkdownBody().trim());
    }

    @Test
    public void touchingAFileOrResavingAPageIsNotAChange() throws IOException {
        KbPage p = page("Strings", null, "one");
        syncAndSettle();
        int saves = pages.saves;
        Files.setLastModifiedTime(file("Strings.md"), FileTime.fromMillis(System.currentTimeMillis() + 60_000));
        p.setLastModifiedAt(p.getLastModifiedAt() + 60_000);
        pages.put(p);
        sync();
        assertEquals(saves, pages.saves);
        assertTrue(answers.conflicts.isEmpty());
    }

    @Test
    public void changesOnBothSidesAskWhichToKeep() throws IOException {
        KbPage p = page("Strings", null, "one");
        syncAndSettle();

        edit(p, pages, "ghidra side");
        editBody(file("Strings.md"), "file side\n");
        answers.resolution = MarkdownSyncEngine.Resolution.KEEP_GHIDRA;
        sync();
        assertEquals(List.of("Strings"), answers.conflicts);
        assertEquals("ghidra side", bodyOf(file("Strings.md")).trim());

        answers.conflicts.clear();
        edit(pages.get(p.getId()), pages, "ghidra again");
        editBody(file("Strings.md"), "file again\n");
        answers.resolution = MarkdownSyncEngine.Resolution.KEEP_FILE;
        sync();
        assertEquals(List.of("Strings"), answers.conflicts);
        assertEquals("file again", pages.get(p.getId()).getMarkdownBody().trim());
        answers.conflicts.clear();
        syncAndSettle();
    }

    @Test
    public void keepBothMakesTheFileVersionANewPage() throws IOException {
        KbPage parent = page("Notes", null, "n");
        KbPage p = page("Strings", parent, "one", "triage");
        syncAndSettle();
        edit(p, pages, "ghidra side");
        editBody(file("Notes/Strings.md"), "file side\n");
        answers.resolution = MarkdownSyncEngine.Resolution.KEEP_BOTH;
        sync();
        answers.conflicts.clear();
        syncAndSettle();
        assertEquals("ghidra side", bodyOf(file("Notes/Strings.md")).trim());
        assertEquals("ghidra side", pages.get(p.getId()).getMarkdownBody().trim());
        KbPage copy = pages.byTitle("Strings (file version)");
        assertEquals("file side", copy.getMarkdownBody().trim());
        assertEquals(parent.getId(), copy.getParentId());
        assertEquals(List.of("triage"), copy.getTags());
        assertEquals(copy.getId(),
                MarkdownFrontmatter.parse(Files.readString(file("Notes/Strings (file version).md"))).id);
    }

    @Test
    public void aPageEditedWhileTheQuestionIsUpIsLeftForTheNextPass() throws IOException {
        KbPage p = page("Strings", null, "one");
        KbPage other = page("Other", null, "x");
        syncAndSettle();
        edit(p, pages, "ghidra side");
        editBody(file("Strings.md"), "file side\n");
        edit(other, pages, "other edit");
        MarkdownSyncEngine.ConflictResolver meddling = new MarkdownSyncEngine.ConflictResolver() {
            @Override
            public MarkdownSyncEngine.Resolution resolveConflict(KbPage internalPage, ExternalPage externalPage) {
                edit(pages.get(p.getId()), pages, "edited meanwhile");
                return MarkdownSyncEngine.Resolution.KEEP_FILE;
            }

            @Override
            public boolean confirmDeleted(KbPage internalPage) {
                return false;
            }
        };
        assertTrue(engine.reconcile(meddling));
        assertEquals("edited meanwhile", pages.get(p.getId()).getMarkdownBody().trim());
        assertEquals("other edit", bodyOf(file("Other.md")).trim()); // the rest still synced
    }

    @Test
    public void aQuietPassSaysSoAndWritesNothing() throws IOException {
        page("Strings", null, "one");
        assertTrue(engine.reconcile(answers));
        int saves = pages.saves;
        assertFalse(engine.reconcile(answers));
        assertEquals(saves, pages.saves);
    }

    @Test
    public void theSameEditOnBothSidesIsNotAConflict() throws IOException {
        KbPage p = page("Strings", null, "one");
        syncAndSettle();
        edit(p, pages, "same");
        editBody(file("Strings.md"), "same");
        syncAndSettle();
        assertTrue(answers.conflicts.isEmpty());
    }

    @Test
    public void renamingAPageMovesItsFileAndFolderAndNothingElseChanges() throws IOException {
        KbPage boot = page("Boot", null, "b");
        KbPage hdr = page("Header", boot, "h");
        syncAndSettle();
        boot.setTitle("Bootloader");
        boot.setLastModifiedAt(boot.getLastModifiedAt() + 1000);
        pages.put(boot);
        int saves = pages.saves;
        syncAndSettle();
        assertEquals(saves, pages.saves); // the child wasn't touched
        assertFalse(Files.exists(file("Boot.md")));
        assertFalse(Files.exists(file("Boot")));
        assertEquals(hdr.getId(), MarkdownFrontmatter.parse(Files.readString(file("Bootloader/Header.md"))).id);
        assertEquals(boot.getId(), pages.get(hdr.getId()).getParentId());
    }

    @Test
    public void movingOrRenamingANoteMovesOrRenamesItsPage() throws IOException {
        KbPage crypto = page("Crypto", null, "c");
        KbPage strings = page("Strings", null, "s");
        page("Keys", crypto, "k"); // gives Crypto a folder
        syncAndSettle();

        Files.move(file("Strings.md"), file("Crypto/Interesting strings.md"));
        syncAndSettle();
        KbPage moved = pages.get(strings.getId());
        assertEquals("Interesting strings", moved.getTitle());
        assertEquals(crypto.getId(), moved.getParentId());
    }

    @Test
    public void titlesThatAreNotValidFileNamesSurviveARoundTrip() throws IOException {
        KbPage a = page("Read/Write", null, "one");
        KbPage b = page("Notes", null, "first");
        KbPage c = page("Notes", null, "second");
        syncAndSettle();
        assertTrue(Files.exists(file("Read-Write.md")));
        assertTrue(Files.exists(file("Notes (2).md")));
        editBody(file("Read-Write.md"), "edited");
        for (String name : List.of("Notes.md", "Notes (2).md")) {
            editBody(file(name), bodyOf(file(name)).trim() + " edited");
        }
        syncAndSettle();
        assertEquals("Read/Write", pages.get(a.getId()).getTitle());
        assertEquals("Notes", pages.get(b.getId()).getTitle());
        assertEquals("Notes", pages.get(c.getId()).getTitle());
        assertEquals("edited", pages.get(a.getId()).getMarkdownBody().trim());
    }

    @Test
    public void aDeletedFileAsksWhetherToDeleteThePage() throws IOException {
        KbPage keep = page("Keep", null, "k");
        KbPage gone = page("Gone", null, "g");
        syncAndSettle();
        Files.delete(file("Keep.md"));
        Files.delete(file("Gone.md"));

        answers.deletePage = false;
        sync();
        assertEquals(List.of("Gone", "Keep"), answers.deletions.stream().sorted().toList());
        assertTrue(Files.exists(file("Keep.md")));

        answers.deletions.clear();
        Files.delete(file("Gone.md"));
        answers.deletePage = true;
        syncAndSettle();
        assertEquals(List.of("Gone"), answers.deletions);
        assertNull(pages.get(gone.getId()));
        assertTrue(pages.get(keep.getId()) != null);
    }

    @Test
    public void deletingAPageRemovesItsFileForGood() throws IOException {
        KbPage p = page("Old", null, "o");
        syncAndSettle();
        engine.notifyPageDeleted(p);
        pages.encoded.remove(p.getId());
        syncAndSettle();
        assertFalse(Files.exists(file("Old.md")));
        assertTrue(pages.loadAll().isEmpty());
    }

    @Test
    public void aCopiedNoteBecomesANewPage() throws IOException {
        KbPage p = page("Strings", null, "s");
        syncAndSettle();
        Files.copy(file("Strings.md"), file("Strings copy.md"));
        Files.setLastModifiedTime(file("Strings copy.md"), FileTime.fromMillis(System.currentTimeMillis() + 5000));
        syncAndSettle();
        assertEquals(2, pages.loadAll().size());
        String copyId = MarkdownFrontmatter.parse(Files.readString(file("Strings copy.md"))).id;
        assertNotEquals(p.getId(), copyId);
        assertEquals(p.getId(), MarkdownFrontmatter.parse(Files.readString(file("Strings.md"))).id);
    }

    @Test
    public void otherFrontmatterIsKept() throws IOException {
        KbPage p = page("Strings", null, "s");
        syncAndSettle();
        String text = Files.readString(file("Strings.md")).replaceFirst("---\\r?\\n", "---\naliases: [strs]\n");
        Files.writeString(file("Strings.md"), text);
        sync();
        edit(pages.get(p.getId()), pages, "new body");
        syncAndSettle();
        String after = Files.readString(file("Strings.md"));
        assertTrue(after, after.contains("aliases: [strs]"));
        assertTrue(after.contains("new body"));
    }

    @Test
    public void markersFromBeforeHashesStillWork() throws IOException {
        KbPage p = page("Strings", null, "one");
        syncAndSettle();
        // What 0.4.x and earlier recorded: timestamps only.
        state.hashes.clear();
        state.syncedAt.put(p.getId(), p.getLastModifiedAt());
        state.mtimes.put(p.getId(), Files.getLastModifiedTime(file("Strings.md")).toMillis());
        syncAndSettle();
        assertTrue(state.getPageHash(p.getId()) != null);

        edit(pages.get(p.getId()), pages, "two");
        syncAndSettle();
        assertEquals("two", bodyOf(file("Strings.md")).trim());
    }

    @Test
    public void theTemplatesFolderKeepsItsIdInAnotherProgram() throws IOException {
        KbPage folder = UserTemplates.newFolder();
        pages.put(folder);
        page("Crypto", folder, "{{title}}");
        syncAndSettle();
        assertTrue(Files.exists(file("Templates/Crypto.md")));

        // Another program, pointed at the same folder.
        pages.encoded.clear();
        state.hashes.clear();
        state.mtimes.clear();
        syncAndSettle();
        assertEquals(2, pages.loadAll().size());
        assertEquals(UserTemplates.FOLDER_ID, pages.byTitle("Crypto").getParentId());
        assertTrue(UserTemplates.split(pages.loadAll()).pages().isEmpty());
    }

    @Test
    public void choosingAFolderThatAlreadyHasThePagesIsQuiet() throws IOException {
        page("Strings", null, "s");
        syncAndSettle();
        state.hashes.clear();
        state.mtimes.clear(); // what choosing the folder again does
        syncAndSettle();
        assertTrue(answers.conflicts.isEmpty());
    }
}
