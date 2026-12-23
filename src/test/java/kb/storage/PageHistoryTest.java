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
package kb.storage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import ghidra.framework.options.Options;
import kb.PageService;
import kb.TestProgram;
import kb.model.KbPage;
import kb.storage.PageHistory.Version;

public class PageHistoryTest {

    private TestProgram t;
    private PageService pages;
    private KbPage page;

    @Before
    public void open() throws Exception {
        t = new TestProgram();
        pages = new PageService(t.program);
        page = pages.createPage("Boot", null, "ann", "First.");
        t.program.flushEvents();
    }

    @After
    public void close() {
        t.close();
    }

    private String texts() {
        return pages.history(page.getId()).stream().map(v -> v.page().getMarkdownBody())
                .collect(Collectors.joining(" / "));
    }

    private static void tick() {
        long now = System.currentTimeMillis();
        while (System.currentTimeMillis() == now) {
            Thread.onSpinWait();
        }
    }

    private KbPage stored() {
        return pages.loadAll().stream().filter(p -> p.getId().equals(page.getId())).findFirst().orElseThrow();
    }

    private void edit(String session, String... texts) {
        for (String text : texts) {
            tick();
            pages.saveBody(page, text, "ann", session);
        }
    }

    @Test
    public void anEditingSessionIsOneVersion() {
        assertEquals("a new page has none", "", texts());
        edit(PageHistory.newSession(), "S", "Se", "Second.");
        assertEquals("Second. / First.", texts());
        edit(PageHistory.newSession(), "T", "Third.");
        assertEquals("Third. / Second. / First.", texts());
        assertTrue(pages.history(page.getId()).get(0).isCurrent(stored()));
        assertFalse(pages.history(page.getId()).get(1).isCurrent(stored()));
    }

    @Test
    public void quickChangesByOnePersonAreOneVersion() {
        for (String tag : List.of("a", "b", "c")) {
            tick();
            pages.setTags(page, List.of(tag), "ann");
        }
        assertEquals("First. / First.", texts());
        assertEquals(List.of("c"), pages.history(page.getId()).get(0).page().getTags());
        tick();
        pages.setTags(page, List.of("d"), "bob");
        assertEquals("someone else's is another", 3, pages.history(page.getId()).size());
        edit(PageHistory.newSession(), "Second.");
        tick();
        pages.setTags(page, List.of("e"), "bob");
        assertEquals("after an edit, a new one", 5, pages.history(page.getId()).size());
    }

    @Test
    public void movingIsNoVersion() {
        KbPage other = pages.createPage("Other", null, "ann", "x");
        pages.move(page, other, 0, pages.loadAll());
        assertEquals("", texts());
    }

    @Test
    public void undoTakesBothBack() throws Exception {
        edit(PageHistory.newSession(), "Second.");
        t.program.undo();
        assertEquals("First.", stored().getMarkdownBody());
        assertEquals("", texts());
        t.program.redo();
        assertEquals("Second. / First.", texts());
    }

    /** Undo in the middle of a session, then typing on. */
    @Test
    public void aSessionGoesOnAfterUndo() throws Exception {
        String session = PageHistory.newSession();
        edit(session, "Second.");
        t.program.undo();
        page = stored();
        edit(session, "Other.");
        assertEquals("Other. / First.", texts());
    }

    @Test
    public void onlyTheLastAreKept() {
        for (int i = 1; i <= PageHistory.KEPT + 5; i++) {
            edit(PageHistory.newSession(), "v" + i);
        }
        List<Version> versions = pages.history(page.getId());
        assertEquals(PageHistory.KEPT, versions.size());
        assertEquals("v" + (PageHistory.KEPT + 5), versions.get(0).page().getMarkdownBody());
        assertEquals("v6", versions.get(versions.size() - 1).page().getMarkdownBody());
    }

    /** Changes within a millisecond, or after someone whose clock is ahead. */
    @Test
    public void versionsAreInTheOrderTheyWereMade() {
        page.setLastModifiedAt(System.currentTimeMillis() + 3_600_000);
        pages.saveBody(page, "0", "bob", PageHistory.newSession());
        for (int i = 1; i <= 15; i++) {
            pages.saveBody(page, String.valueOf(i), "ann", PageHistory.newSession());
        }
        assertEquals("15 / 14 / 13 / 12 / 11 / 10 / 9 / 8 / 7 / 6 / 5 / 4 / 3 / 2 / 1 / 0 / First.", texts());
    }

    /** A synced file can be older than everything in the history. */
    @Test
    public void anOldDateDoesntLoseAVersion() throws Exception {
        for (int i = 1; i <= PageHistory.KEPT + 5; i++) {
            edit(PageHistory.newSession(), "v" + i);
        }
        page.setMarkdownBody("From an old file.");
        page.setLastModifiedAt(1_600_000_000_000L);
        t.change(() -> new KbPageStore(t.program).save(page));
        assertTrue(texts(), texts().contains("From an old file."));
        edit(PageHistory.newSession(), "New.");
        assertTrue(texts(), texts().contains("From an old file."));
        assertEquals(PageHistory.KEPT, pages.history(page.getId()).size());
    }

    @Test
    public void restoringAndDiscarding() {
        String session = PageHistory.newSession();
        edit(PageHistory.newSession(), "Second.");
        KbPage before = stored();
        edit(session, "Oops", "Oops!");
        tick();
        pages.discardEdits(page, before);
        KbPage now = stored();
        assertEquals("Second.", now.getMarkdownBody());
        assertEquals("as if it had never been edited", before.getLastModifiedAt(), now.getLastModifiedAt());
        assertEquals("what was typed is still there", "Oops! / Second. / First.", texts());

        page = now;
        tick();
        pages.setTags(page, List.of("x"), "ann");
        tick();
        List<Version> versions = pages.history(page.getId());
        pages.restore(page, versions.get(versions.size() - 1), "ann");
        now = stored();
        assertEquals("First.", now.getMarkdownBody());
        assertEquals("tags go back too", List.of(), now.getTags());
        assertEquals("nothing was lost", "First. / Second. / Oops! / Second. / First.", texts());
    }

    @Test
    public void deletingAPageTakesItsHistory() throws Exception {
        KbPage other = pages.createPage("Other", null, "ann", "x");
        edit(PageHistory.newSession(), "Second.");
        pages.saveBody(other, "y", "ann");
        pages.delete(page);
        assertEquals("", texts());
        assertEquals("only its own", 2, pages.history(other.getId()).size());
        assertEquals(0, t.program.getOptions("Knowledge Base").getOptionNames().stream()
                .filter(n -> n.contains(page.getId())).count());
        t.program.undo();
        assertEquals("Second. / First.", texts());
    }

    /** Two people who start from the same page have to add the same entry for
     *  how it was, or it would be there twice after a merge. */
    @Test
    public void whatWasThereBeforeIsTheSameForEveryone() throws Exception {
        List<List<String>> keys = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            edit(PageHistory.newSession(), "Edit " + i);
            keys.add(pages.history(page.getId()).stream().map(Version::key).toList());
            t.program.undo();
            page = stored();
        }
        assertEquals(keys.get(0).get(1), keys.get(1).get(1));
        assertNotEquals("but their own are their own", keys.get(0).get(0), keys.get(1).get(0));
    }

    @Test
    public void anythingComesBackAsItWas() {
        Random random = new Random(1);
        for (int i = 0; i < 200; i++) {
            StringBuilder body = new StringBuilder();
            for (int k = random.nextInt(300); k > 0; k--) {
                body.appendCodePoint(switch (random.nextInt(4)) {
                    case 0 -> random.nextInt(0x20);
                    case 1 -> 0x4e00 + random.nextInt(500);
                    case 2 -> 0x1f600 + random.nextInt(50);
                    default -> 0x20 + random.nextInt(90);
                });
            }
            page.setMarkdownBody(body.toString());
            assertEquals(body.toString(), PageHistory.unpack(PageHistory.pack(page)).getMarkdownBody());
        }
    }

    /** Damaged versions, and those of a later GhidraKB, are left out and left
     *  alone. */
    @Test
    public void unreadableVersionsAreSkipped() throws Exception {
        edit(PageHistory.newSession(), "Second.");
        String key = PageHistory.KEY_PREFIX + page.getId() + ".";
        Options options = t.program.getOptions("Knowledge Base");
        t.change(() -> {
            options.setString(key + "1700000000000-sdamaged", "1!!not base64");
            options.setString(key + "1700000000001-struncate", PageHistory.pack(page).substring(0, 20));
            options.setString(key + "1700000000002-slater000", "2whatever");
        });
        assertEquals("Second. / First.", texts());
        edit(PageHistory.newSession(), "Third.");
        assertEquals("2whatever", options.getString(key + "1700000000002-slater000", null));
    }

    // -- format marker

    @Test
    public void pagesInALaterFormatAreLeftAlone() throws Exception {
        assertEquals(1, StorageFormat.of(KbPageCodec.encode(page)));
        assertEquals(1, StorageFormat.of(""));
        assertEquals(2, StorageFormat.of("\u00012\0title=Boot"));
        assertTrue(StorageFormat.isNewer("\u0001x"));
        page.setTitle("\u00012\0");
        assertEquals("a title can't look like it", 1, StorageFormat.of(KbPageCodec.encode(page)));

        KbPage other = pages.createPage("Other", null, "ann", "x");
        Options options = t.program.getOptions("Knowledge Base");
        String key = "kb.page." + page.getId() + ".body";
        t.change(() -> options.setString(key, "\u00012\0anything"));
        assertEquals(1, pages.countNewer());
        assertEquals(List.of("Other"), pages.loadAll().stream().map(KbPage::getTitle).toList());
        try {
            pages.saveBody(page, "Overwritten", "ann");
            fail("it was overwritten");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("newer GhidraKB"));
        }
        pages.saveBody(other, "y", "ann");
        assertEquals("\u00012\0anything", options.getString(key, null));
    }

    /** A field that a later version keeps in an option of its own. */
    @Test
    public void laterFieldsSurviveAnEditAndGoWithThePage() throws Exception {
        Options options = t.program.getOptions("Knowledge Base");
        String key = "kb.page." + page.getId() + ".codeHash";
        t.change(() -> options.setString(key, "abc"));
        pages.saveBody(page, "Second.", "ann");
        assertEquals("abc", options.getString(key, null));
        pages.delete(page);
        assertFalse(options.contains(key));
    }

    /** 300 pages with a full history: opening the panel and typing stay fast. */
    @Test
    public void aLongHistoryStaysFast() throws Exception {
        Random random = new Random(7);
        String filler = random.ints(3000, 'a', 'z').mapToObj(c -> c % 6 == 0 ? " " : String.valueOf((char) c))
                .collect(Collectors.joining());
        Options options = t.program.getOptions("Knowledge Base");
        t.change(() -> {
            for (int i = 0; i < 300; i++) {
                KbPage p = pages.createPage("Page " + i, null, "ann", i + filler);
                for (int k = 0; k < PageHistory.KEPT; k++) {
                    p.setMarkdownBody(i + "." + k + filler);
                    options.setString(PageHistory.KEY_PREFIX + p.getId() + "." + (1700000000000L + k) + "-sabcdef0" + k,
                            PageHistory.pack(p));
                }
            }
        });
        long start = System.nanoTime();
        assertEquals(301, pages.loadAll().size());
        long load = System.nanoTime() - start;
        String session = PageHistory.newSession();
        start = System.nanoTime();
        edit(session, "one");
        long first = System.nanoTime() - start;
        start = System.nanoTime();
        edit(session, "two", "three", "four");
        long next = (System.nanoTime() - start) / 3;
        String report = "load " + load / 1_000_000 + " ms, first save " + first / 1_000_000 + " ms, next "
                + next / 1_000_000 + " ms";
        System.out.println("PageHistoryTest: " + report);
        assertTrue(report, load < 3_000_000_000L && first < 2_000_000_000L && next < 500_000_000L);
    }
}
