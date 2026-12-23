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
package kb.proposals;

import kb.PageService;
import kb.TestProgram;
import kb.model.KbPage;
import kb.proposals.Proposal.Edit;
import kb.proposals.Proposal.State;
import kb.storage.PageHistory;
import kb.subsystem.MemberTargets;
import kb.subsystem.Subsystem;
import kb.subsystem.SubsystemService;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ProposalsTest {

    private TestProgram t;
    private PageService pages;
    private Proposals proposals;
    private KbPage boot;

    @Before
    public void setUp() throws Exception {
        t = new TestProgram();
        pages = new PageService(t.program);
        proposals = new Proposals(t.program);
        boot = pages.createPage("Boot", null, "bob", "Starts in main.\n\nThe clock is slow.\n",
                List.of("firmware", "todo"));
    }

    @After
    public void tearDown() {
        t.close();
    }

    private static Proposal page(String title, String parent) {
        return Proposal.page("claude-code", "It's missing", List.of("[[function:main]]"), title, parent, "Text\0 here",
                List.of("crypto"), "in-progress");
    }

    private Proposal edit(String find, String replace) {
        return Proposal.edit("claude-code", "It's wrong", List.of(), boot.getId(), "Boot",
                List.of(new Edit(find, replace)), "Added.", List.of("clock"), List.of("TODO"), "done");
    }

    private KbPage stored(String title) {
        return pages.loadAll().stream().filter(p -> p.getTitle().equals(title)).findFirst().orElse(null);
    }

    private Outcome accept(Proposal p) {
        return proposals.accept(p, proposals.check(p), null, "ann");
    }

    @Test
    public void aProposalLeavesTheProgramAndItsUndoListAlone() throws Exception {
        t.change(() -> t.function("main").setComment("one"));
        t.program.undo();
        String undo = t.program.getUndoName();
        String redo = t.program.getRedoName();
        assertTrue(t.program.canRedo());
        int before = pages.loadAll().size();
        proposals.add(page("CRC", null));
        proposals.add(edit("slow", "fast"));
        proposals.reject(proposals.waiting().subList(0, 1), "No");
        assertEquals(before, pages.loadAll().size());
        assertEquals("Starts in main.\n\nThe clock is slow.\n", stored("Boot").getMarkdownBody());
        assertEquals(undo, t.program.getUndoName());
        assertEquals(redo, t.program.getRedoName());
        assertTrue(t.program.canRedo());
    }

    @Test
    public void survivesAChangeThatIsRolledBack() throws Exception {
        int tx = t.program.startTransaction("half done");
        proposals.add(page("CRC", null));
        t.program.endTransaction(tx, false);
        assertEquals(1, new Proposals(t.program).waiting().size());
    }

    @Test
    public void everythingInItIsKept() throws Exception {
        Proposal p = proposals.add(page("CRC", boot.getId()));
        assertEquals(p, proposals.find(p.id()));
        Proposal e = proposals.add(edit("slow", "fast \u2713 \"quoted\""));
        assertEquals(e, proposals.find(e.id()));
        Proposal s = proposals.add(Proposal.subsystem("codex", "", List.of(), null, "Loader", "Reads it",
                List.of(MemberTargets.of(t.function("main")), MemberTargets.of(t.type("/FwHeader")))));
        assertEquals(s, proposals.find(s.id()));
    }

    @Test
    public void whatCannotBeReadIsSkipped() {
        assertNull(Proposal.fromJson("1", "not json"));
        assertNull(Proposal.fromJson("1", "{}"));
        assertNull(Proposal.fromJson("1", page("CRC", null).toJson().replace("\"format\":1", "\"format\":2")));
        assertNull(Proposal.fromJson("1", page("CRC", null).toJson().replace("PAGE", "SOMETHING")));
    }

    @Test
    public void acceptingAPageAddsItInOneStep() throws Exception {
        Proposal p = proposals.add(page("CRC", boot.getId()));
        assertNull(accept(p));
        KbPage added = stored("CRC");
        assertEquals(boot.getId(), added.getParentId());
        assertEquals("Text\0 here", added.getMarkdownBody());
        assertEquals(List.of("crypto", "status/in-progress"), added.getTags());
        assertEquals("ann via claude-code", added.getLastModifiedBy());
        assertEquals(State.ACCEPTED, proposals.find(p.id()).state());
        t.program.undo();
        assertNull(stored("CRC"));
        t.program.redo();
        assertNotNull(stored("CRC"));
    }

    @Test
    public void acceptingAnEditChangesTextAndTagsInOneStep() throws Exception {
        Proposal p = proposals.add(edit("slow", "fast"));
        assertNull(accept(p));
        KbPage now = stored("Boot");
        assertEquals("Starts in main.\n\nThe clock is fast.\n\nAdded.", now.getMarkdownBody());
        assertEquals(List.of("firmware", "clock", "status/done"), now.getTags());
        assertEquals("ann via claude-code", now.getLastModifiedBy());
        t.program.undo();
        assertEquals("Starts in main.\n\nThe clock is slow.\n", stored("Boot").getMarkdownBody());
        assertEquals(List.of("firmware", "todo"), stored("Boot").getTags());
    }

    @Test
    public void eachAcceptedEditIsAVersionOfItsOwn() throws Exception {
        Proposal one = proposals.add(edit("slow", "fast"));
        Proposal two = proposals.add(edit("Starts", "Begins"));
        accept(one);
        accept(two);
        List<PageHistory.Version> versions = new PageHistory(t.program).versions(boot.getId());
        assertEquals(3, versions.size());
        assertTrue(versions.get(1).page().getMarkdownBody().startsWith("Starts in main.\n\nThe clock is fast."));
    }

    @Test
    public void whatChangedAfterItWasShownIsShownAgain() throws Exception {
        Proposal p = proposals.add(edit("slow", "fast"));
        Outcome shown = proposals.check(p);
        KbPage mine = stored("Boot");
        pages.saveBody(mine, "Starts in main.\n\nThe clock is slow.\n\nMine.\n", "ann", null);
        Outcome now = proposals.accept(p, shown, null, "ann");
        assertNotNull(now);
        assertTrue(now.fits());
        assertEquals("Starts in main.\n\nThe clock is slow.\n\nMine.\n", stored("Boot").getMarkdownBody());
        assertTrue(proposals.find(p.id()).isWaiting());
        assertNull(proposals.accept(p, now, null, "ann"));
        assertEquals("Starts in main.\n\nThe clock is fast.\n\nMine.\n\nAdded.", stored("Boot").getMarkdownBody());
    }

    @Test
    public void anEditThatNoLongerFitsHasToBeEdited() throws Exception {
        Proposal p = proposals.add(edit("slow", "fast"));
        pages.saveBody(stored("Boot"), "Rewritten.", "ann", null);
        Outcome now = proposals.check(p);
        assertFalse(now.fits());
        assertTrue(now.editable());
        assertNotNull(accept(p));
        assertEquals("Rewritten.", stored("Boot").getMarkdownBody());
        assertNull(proposals.accept(p, now, "Rewritten, fast.", "ann"));
        assertEquals("Rewritten, fast.", stored("Boot").getMarkdownBody());
        assertEquals(State.EDITED, proposals.find(p.id()).state());
    }

    @Test
    public void anEditOfAPageThatIsGoneCannotBeAccepted() throws Exception {
        Proposal p = proposals.add(edit("slow", "fast"));
        t.program.undo(); // the page itself
        assertFalse(proposals.check(p).fits());
        assertFalse(proposals.check(p).editable());
        assertNotNull(accept(p));
        assertNotNull(proposals.accept(p, proposals.check(p), "text", "ann"));
        assertEquals(0, pages.loadAll().size());
    }

    @Test
    public void aPageUnderOneThatIsWaiting() throws Exception {
        Proposal above = proposals.add(page("Crypto", null));
        Proposal below = proposals.add(page("CRC", above.target()));
        assertTrue(proposals.check(below).later());
        assertNotNull(accept(below));
        accept(above);
        assertNull(accept(below));
        assertEquals(above.target(), stored("CRC").getParentId());
    }

    @Test
    public void aPageUnderOneThatWasRejectedGoesToTheTop() throws Exception {
        Proposal above = proposals.add(page("Crypto", null));
        Proposal below = proposals.add(page("CRC", above.target()));
        proposals.reject(List.of(above), "");
        assertNotNull(proposals.check(below).note());
        assertNull(accept(below));
        assertTrue(stored("CRC").isRoot());
    }

    @Test
    public void whatCannotWorkIsRefused() throws Exception {
        assertThrows(Proposals.Refused.class, () -> proposals.add(page("boot", null)));
        assertThrows(Proposals.Refused.class, () -> proposals.add(edit("quick", "fast")));
        assertThrows(Proposals.Refused.class, () -> proposals.add(edit("a", "b")));
        assertThrows(Proposals.Refused.class, () -> proposals.add(Proposal.page("x", "", List.of(), "Long", null,
                "x".repeat(Proposals.MOST_CHARACTERS), List.of(), null)));
        Proposal above = proposals.add(page("Crypto", null));
        assertThrows(Proposals.Refused.class, () -> proposals.add(page("Boot", above.target())));
        assertThrows(Proposals.Refused.class, () -> proposals.add(Proposal.page("x", "", List.of(), "Crypto", null,
                "Other text", List.of(), null)));
        assertEquals(1, proposals.all().size());
    }

    @Test
    public void theSameTwiceIsOne() throws Exception {
        Proposal first = proposals.add(page("CRC", null));
        assertEquals(first.id(), proposals.add(page("CRC", null)).id());
        assertEquals(1, proposals.all().size());
    }

    @Test
    public void onlySoManyWaitAndAreRemembered() throws Exception {
        for (int round = 0; round < 3; round++) {
            for (int i = 0; i < Proposals.MOST_WAITING; i++) {
                proposals.add(page("Page " + i, null));
            }
            assertThrows(Proposals.Refused.class, () -> proposals.add(page("One more", null)));
            proposals.reject(proposals.waiting(), "Too many");
        }
        assertEquals(Proposals.DECIDED_KEPT, proposals.all().size());
    }

    @Test
    public void aRejectedOneCanBePutBack() throws Exception {
        Proposal p = proposals.add(page("CRC", null));
        proposals.reject(List.of(p), "Not now");
        assertEquals("Not now", proposals.find(p.id()).note());
        assertNotNull(accept(p));
        proposals.reopen(p);
        assertNull(accept(proposals.find(p.id())));
    }

    @Test
    public void oneTheAgentTookBackCannotBeAccepted() throws Exception {
        Proposal p = proposals.add(page("CRC", null));
        Outcome shown = proposals.check(p);
        proposals.withdraw(p);
        assertNotNull(proposals.accept(p, shown, null, "ann"));
        proposals.reopen(p);
        assertEquals(State.WITHDRAWN, proposals.find(p.id()).state());
        assertNull(stored("CRC"));
    }

    @Test
    public void subsystems() throws Exception {
        SubsystemService subsystems = new SubsystemService(t.program);
        Proposal made = proposals.add(Proposal.subsystem("codex", "", List.of(), null, "Loader", "Reads it",
                List.of(MemberTargets.of(t.function("main")))));
        assertNull(accept(made));
        Subsystem loader = subsystems.loadAll().get(0);
        assertEquals("Reads it", loader.description());
        assertEquals(1, loader.members().size());
        t.program.undo();
        assertEquals(0, subsystems.loadAll().size());
        t.program.redo();

        Proposal more = proposals.add(Proposal.subsystem("codex", "", List.of(), loader.id(), "Loader", "",
                List.of(MemberTargets.of(t.function("main")), MemberTargets.of(t.type("/FwHeader")))));
        assertNull(accept(more));
        assertEquals(2, subsystems.load(loader.id()).members().size());
        assertEquals("Reads it", subsystems.load(loader.id()).description());
        assertThrows(Proposals.Refused.class, () -> proposals.add(Proposal.subsystem("codex", "", List.of(),
                loader.id(), "Loader", "", List.of(MemberTargets.of(t.function("main"))))));
    }

    @Test
    public void saysWhenSomethingChanged() throws Exception {
        int[] told = { 0 };
        Runnable listener = () -> told[0]++;
        Proposals.addListener(listener);
        try {
            Proposal p = proposals.add(page("CRC", null));
            proposals.reject(List.of(p), "");
            proposals.reject(List.of(p), "");
            assertEquals(2, told[0]);
        } finally {
            Proposals.removeListener(listener);
        }
    }
}
