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
package kb.export;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import ghidra.app.decompiler.DecompileOptions;
import ghidra.program.model.symbol.SourceType;
import ghidra.util.exception.CancelledException;
import ghidra.util.task.TaskMonitor;
import ghidra.util.task.TaskMonitorAdapter;
import kb.TestProgram;
import kb.embed.EmbedReader;
import kb.export.ReportPages.Entry;
import kb.export.ReportPages.Selection;
import kb.model.KbPage;
import kb.model.PageStatus;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Which pages a report holds, and how they read outside Ghidra. */
public class MarkdownReportTest {

    private static final Selection ALL = new Selection(null, null, null);

    private TestProgram t;
    private EmbedReader reader;
    private final List<KbPage> pages = new ArrayList<>();

    @Before
    public void open() throws Exception {
        t = new TestProgram();
        t.withCode();
        reader = new EmbedReader(t.program, new DecompileOptions());
    }

    @After
    public void close() {
        reader.close();
        t.close();
    }

    private KbPage page(String title, KbPage parent, String body, String... tags) {
        KbPage p = new KbPage(title, parent == null ? null : parent.getId(), "me");
        p.setMarkdownBody(body);
        p.setTags(List.of(tags));
        p.setSortOrder(pages.size());
        p.setLastModifiedAt(0);
        pages.add(p);
        return p;
    }

    private String report(Selection selection) throws CancelledException {
        return report(selection, TaskMonitor.DUMMY);
    }

    private String report(Selection selection, TaskMonitor monitor) throws CancelledException {
        return new MarkdownReport(t.program, ReportPages.select(pages, selection), pages,
                PageStatus.Workflow.parse(null), reader, monitor)
                        .write(new MarkdownReport.Header("Notes", "", LocalDate.of(2026, 1, 2)));
    }

    /** What a report makes of one page's text. */
    private String body(String markdown) throws CancelledException {
        pages.clear();
        page("P", null, markdown);
        String all = report(ALL);
        String start = "## P\n\n";
        int end = all.indexOf("\n\n<a id=\"bookmarks\"");
        end = end < 0 ? all.indexOf("\n\n<a id=\"referenced-addresses\"") : end;
        return all.substring(all.indexOf(start) + start.length(), end < 0 ? all.length() - 1 : end);
    }

    private static List<String> outline(List<Entry> entries) {
        return entries.stream().map(e -> " ".repeat(e.depth()) + e.page().getTitle() + (e.included() ? "" : "*"))
                .toList();
    }

    @Test
    public void picksPagesByTreeTagAndStatus() {
        KbPage boot = page("Boot", null, "");
        KbPage stage = page("Stage 1", boot, "", "status/done");
        page("Keys", stage, "", "Crypto", "status/in-progress");
        page("Net", null, "", "crypto", "status/done");
        page("Misc", null, "");

        assertEquals(List.of("Boot", " Stage 1", "  Keys", "Net", "Misc"), outline(ReportPages.select(pages, ALL)));
        assertEquals(List.of("Stage 1", " Keys"),
                outline(ReportPages.select(pages, new Selection(stage.getId(), null, null))));
        List<Entry> crypto = ReportPages.select(pages, new Selection(null, "crypto", null));
        assertEquals(List.of("Boot*", " Stage 1*", "  Keys", "Net"), outline(crypto));
        assertEquals(2, ReportPages.count(crypto));
        assertEquals(List.of("Net"), outline(ReportPages.select(pages, new Selection(null, "crypto", "done"))));
        assertEquals(List.of("Boot", "Misc"),
                outline(ReportPages.select(pages, new Selection(null, null, ReportPages.NO_STATUS))));
        assertTrue(ReportPages.select(pages, new Selection(null, "nope", null)).isEmpty());
        assertTrue(ReportPages.select(pages, new Selection("gone", null, null)).isEmpty());
    }

    @Test
    public void linksAreSpelledOut() throws Exception {
        assertEquals("`main` (00401000)", body("[[function:main]]"));
        assertEquals("the start (`main`, 00401000)", body("[[function:main|the start]]"));
        assertEquals("see `main` (00401000)", body("see ![[decompile:main|40]]"));
        assertEquals("`g_config` (00402000)", body("[[address:00402000]]"));
        assertEquals("`00401004`", body("[[address:00401004]]"));
        assertEquals("here (00401004)", body("[[address:00401004|here]]"));
        assertEquals("`g_config` (00402000)", body("[[symbol:g_config]]"));
        assertEquals("`FwHeader` (`/FwHeader`)", body("[[datatype:/FwHeader]]"));
        assertEquals("`nope` *(not found)*", body("[[function:nope]]"));
        assertEquals("`[[function:main]]` and `main` (00401000)", body("`[[function:main]]` and [[function:main]]"));
        assertEquals("```\n[[function:main]]\n```", body("```\n[[function:main]]\n```"));
        assertEquals("[[what:ever]]", body("[[what:ever]]"));
        // A default name already says where.
        t.change(() -> t.function("main").setName(null, SourceType.DEFAULT));
        assertEquals("`FUN_00401000`", body("[[function:FUN_00401000]]"));
    }

    @Test
    public void pageLinksJumpWithinTheFile() throws Exception {
        KbPage a = page("A", null, "[[page:B]] [[page:b|see]] [[page:C]] [[page:Zed]]", "x");
        page("B", null, "back to [[page:" + a.getId() + "]]", "x");
        page("C", null, "");
        String r = report(new Selection(null, "x", null));
        assertTrue(r, r.contains("[B](#page-2) [see](#page-2) C Zed *(not found)*"));
        assertTrue(r, r.contains("back to [A](#page-1)"));
        assertTrue(r, r.contains("- [A](#page-1)\n- [B](#page-2)\n"));
        // Every jump lands somewhere.
        Matcher m = Pattern.compile("\\]\\(#([^)]+)\\)").matcher(r);
        while (m.find()) {
            assertTrue(m.group(1), r.contains("<a id=\"" + m.group(1) + "\"></a>"));
        }
    }

    @Test
    public void headingsFollowTheTree() throws Exception {
        KbPage top = page("Boot", null, "# Boot\n\nText\n# One\n### Two\n---\n");
        page("Sub_page *1*", top, "## Only\n\n```\n# not a heading\n```");
        String r = report(ALL);
        assertTrue(r, r.contains("\n## Boot\n\nText\n### One\n##### Two\n\n---\n"));
        assertTrue(r, r.contains("\n### Sub_page \\*1\\*\n\n#### Only\n\n```\n# not a heading\n```\n"));
        assertTrue(r, r.contains("- [Boot](#page-1)\n  - [Sub_page \\*1\\*](#page-2)\n"));
        assertEquals("```\nopen\n```", body("```\nopen"));
    }

    @Test
    public void embedsAreWrittenOut() throws Exception {
        String code = body("Before\n![[decompile:add_five]]\nafter");
        assertTrue(code, code.startsWith("Before\n\n**`add_five`** (decompiled, at 00403000)\n\n```c\n"));
        assertTrue(code, code.contains("log_msg();"));
        assertTrue(code, code.endsWith("}\n```\n\nafter"));

        assertTrue(body("![[struct:/FwHeader]]\n\nafter").endsWith("`4` |\n\nafter"));

        String cut = body("![[disasm:add_five|2]]");
        assertTrue(cut, cut.contains("```asm\nadd_five:\n  00403000  PUSH"));
        assertTrue(cut, cut.contains("*5 more lines not shown*"));

        assertEquals("**`FwHeader`** (struct, 4 bytes)\n\n| Offset | Type | Name | Size |\n|---|---|---|---|\n"
                + "| `0x0` | `Version` | `version` | `4` |", body("![[struct:/FwHeader]]"));
        assertTrue(body("![[decompile:nope]]").startsWith("**`nope`**: *There's no function"));

        String inside = body("```c\n// mine\n![[decompile:add_five]]\n```");
        assertTrue(inside, inside.startsWith("```c\n// mine\n") && inside.contains("\nvoid add_five(void)\n"));
        assertTrue(inside, inside.endsWith("}\n```"));

        String quoted = body("> [!note] Look\n> ![[struct:/FwHeader]]\n> more");
        assertTrue(quoted, quoted.startsWith("> [!note] Look\n>\n> **`FwHeader`**"));
        assertTrue(quoted, quoted.lines().allMatch(l -> l.startsWith(">")));

        assertEquals("```mermaid\ngraph TD\nA-->B\n```", body("```mermaid\ngraph TD\nA-->B\n```"));
    }

    @Test
    public void endsWithTablesOfBookmarksAndAddresses() throws Exception {
        page("One", null, "[[bookmark:Boot]] [[function:main]] [[address:00401004]] ![[page:Two]]");
        page("Two", null, "![[decompile:main]]\n[[bookmark:None]]");
        String r = report(ALL);
        assertTrue(r, r.contains("[Boot](#bookmarks-1) (1 bookmark)"));
        assertTrue(r, r.contains("None *(not found)*"));
        assertTrue(r, r.contains("### Boot\n\n| Address | Where | Type | Comment |\n|---|---|---|---|\n"
                + "| `00401100` | `parse_header` | Note | header parsing |\n"));
        assertTrue(r, r.endsWith("| Address | Label | Function | Pages |\n|---|---|---|---|\n"
                + "| `00401000` | `main` | `main` | [One](#page-1), [Two](#page-2) |\n"
                + "| `00401004` |  | `main+0x4` | [One](#page-1) |\n"));
        assertFalse(r, r.contains("[["));
    }

    @Test
    public void textIsEscaped() {
        assertEquals("a\\*b\\* \\<x\\> snake_case \\_x\\_", MarkdownReport.escape("a*b* <x> snake_case _x_"));
        assertEquals("``a`b``", MarkdownReport.code("a`b"));
        assertEquals("`` `a ``", MarkdownReport.code("`a"));
    }

    @Test
    public void canBeCancelled() {
        page("A", null, "![[decompile:add_five]]");
        TaskMonitor monitor = new TaskMonitorAdapter(true);
        monitor.cancel();
        assertThrows(CancelledException.class, () -> report(ALL, monitor));
    }
}
