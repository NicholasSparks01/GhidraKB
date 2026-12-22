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
package kb.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import ghidra.util.task.TaskMonitor;
import kb.PageService;
import kb.TestProgram;

public class KnowledgeBaseTest {

    private TestProgram t;
    private KnowledgeBase kb;

    @Before
    public void open() throws Exception {
        t = new TestProgram();
        kb = KnowledgeBase.of(t.program).signedAs("triage script");
    }

    @After
    public void close() {
        t.close();
    }

    @Test
    public void pagesAreMadeChangedAndFound() {
        Page boot = kb.create("Boot", null, "Starts at " + kb.link(t.function("main")) + ".\r\nThen more.", "boot");
        Page keys = kb.create("Keys", boot, "Of " + kb.link(boot));
        assertEquals("Starts at [[function:main]].\nThen more.", boot.text());
        assertEquals("triage script", boot.modifiedBy());
        assertEquals("[Boot, Keys]", kb.pages().toString());
        assertEquals(List.of(keys), kb.children(boot));
        assertEquals(List.of(boot), kb.children(null));
        assertEquals(keys, kb.page("keys"));
        assertEquals(keys, kb.page(keys.id()));
        assertNull(kb.page("nothing"));

        boot = kb.append(boot, "The end.");
        assertTrue(boot.text(), boot.text().endsWith("Then more.\n\nThe end."));
        boot = kb.addTag(kb.addTag(boot, "crypto"), "Crypto");
        boot = kb.removeTag(boot, "boot");
        boot = kb.setStatus(boot, "In progress");
        assertEquals("in-progress", boot.status());
        assertEquals(List.of("crypto", "status/in-progress"), kb.page("Boot").tags());
        assertEquals(List.of(boot), kb.search("tag:crypto the END"));
        assertEquals(List.of(boot), kb.search("status:in-progress"));
        assertEquals(List.of(), kb.search("tag:crypto absent"));

        boot = kb.rename(boot, "Boot loader");
        assertEquals("Of [[page:Boot loader]]", kb.page("Keys").text());
        assertEquals(List.of(keys), kb.pagesLinkingTo(boot));
        kb.move(keys, null);
        assertNull(kb.page("Keys").parentId());
        kb.move(boot, keys);
        kb.delete(keys);
        assertEquals("with the one under it", List.of(), kb.pages());
    }

    @Test
    public void pagesAboutThings() {
        Page main = kb.create("Entry", null, kb.link(t.function("main")));
        Page frames = kb.create("Frames", null, kb.link(t.type("/UartFrame")));
        Page spot = kb.create("Spot", null, kb.link(t.builder.addr("0x401010")));
        assertEquals(List.of(main), kb.pagesAbout(t.function("main")));
        assertEquals(List.of(), kb.pagesAbout(t.function("update")));
        assertEquals(List.of(frames), kb.pagesAbout(t.type("/UartFrame")));
        assertEquals(List.of(spot, main), kb.pagesAbout(t.builder.addr("0x401010")));
        kb.setText(main, "Nothing now");
        assertEquals("it notices changes", List.of(), kb.pagesAbout(t.function("main")));
    }

    @Test
    public void linksFindTheirPage() {
        Page odd = kb.create("a|b [x]", null, "");
        Page one = kb.create("Same", null, "");
        Page two = kb.create("Same", null, "");
        for (Page p : List.of(odd, one, two)) {
            Page from = kb.create("From " + p.id(), null, "See " + kb.link(p) + ".");
            assertEquals(List.of(from), kb.pagesLinkingTo(p));
        }
    }

    /** What a script does to a page is one version, however many steps. */
    @Test
    public void historyAndRestoring() {
        Page page = kb.create("Boot", null, "By hand.");
        kb.append(page, "One.");
        kb.addTag(page, "x");
        page = kb.append(page, "Two.");
        List<PageVersion> versions = kb.history(page);
        assertEquals(2, versions.size());
        assertEquals("By hand.\n\nOne.\n\nTwo.", versions.get(0).page().text());
        page = kb.restore(page, versions.get(1));
        assertEquals("By hand.", page.text());
        assertEquals(List.of(), page.tags());
        assertEquals(3, kb.history(page).size());

        Page other = kb.create("Other", null, "");
        PageVersion version = kb.history(page).get(0);
        assertThrows(IllegalArgumentException.class, () -> kb.restore(other, version));
    }

    @Test
    public void mistakesAreRefused() {
        Page page = kb.create("Boot", null, "");
        Page under = kb.create("Under", page, "");
        assertThrows(IllegalArgumentException.class, () -> kb.create(" ", null, ""));
        assertThrows(IllegalArgumentException.class, () -> kb.addTag(page, "a,b"));
        assertThrows(IllegalArgumentException.class, () -> kb.move(page, under));
        kb.delete(page);
        assertThrows(IllegalArgumentException.class, () -> kb.setText(page, "x"));
        assertThrows(IllegalArgumentException.class, () -> kb.create("New", page, ""));
    }

    @Test
    public void templatesArentPages() {
        new PageService(t.program).ensureTemplatesFolder();
        assertEquals(List.of(), kb.pages());
    }

    @Test
    public void subsystemsAndReport() throws Exception {
        Subsystem net = kb.createSubsystem("Network", "Frames in and out");
        net = kb.addTo(net, t.function("uart_send"), t.function("log_msg"));
        net = kb.addTo(net, t.type("/UartFrame"));
        assertEquals("[uart_send, log_msg]", net.functions().toString());
        assertEquals(List.of(t.type("/UartFrame")), kb.subsystem("network").dataTypes());
        assertEquals(List.of(net), kb.subsystems());

        kb.create("Boot", null, "Starts at " + kb.link(t.function("main")) + ".");
        String report = kb.report(TaskMonitor.DUMMY);
        assertTrue(report, report.startsWith("# Knowledge Base") && report.contains("## Boot"));
    }
}
