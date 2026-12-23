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
package kb.mcp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import ghidra.program.model.listing.Program;
import kb.PageService;
import kb.TestProgram;
import kb.api.KnowledgeBase;
import kb.api.Page;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;

/** What an agent reads. */
public class KbToolsTest {

    private TestProgram t;
    private KnowledgeBase kb;
    private OpenPrograms open;
    private List<McpProtocol.Tool> tools;

    @Before
    public void setUp() throws Exception {
        t = new TestProgram();
        kb = KnowledgeBase.of(t.program).signedAs("ann");
        open = new OpenPrograms(List.of(t.program), t.program);
        tools = KbTools.of(() -> open, () -> false);
    }

    @After
    public void tearDown() {
        t.close();
    }

    private JsonObject call(String tool, String... arguments) {
        JsonObject given = new JsonObject();
        for (int i = 0; i < arguments.length; i += 2) {
            if (arguments[i].equals("limit") || arguments[i].equals("offset")) {
                given.addProperty(arguments[i], Integer.parseInt(arguments[i + 1]));
            } else {
                given.addProperty(arguments[i], arguments[i + 1]);
            }
        }
        return tools.stream().filter(x -> x.name().equals(tool)).findFirst().orElseThrow().call(given, "tester");
    }

    private static String text(JsonObject result) {
        return result.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString();
    }

    private String ask(String tool, String... arguments) {
        JsonObject r = call(tool, arguments);
        assertFalse(text(r), r.get("isError").getAsBoolean());
        return text(r);
    }

    private String problem(String tool, String... arguments) {
        JsonObject r = call(tool, arguments);
        assertTrue(text(r), r.get("isError").getAsBoolean());
        return text(r);
    }

    private static void assertHas(String text, String... parts) {
        for (String part : parts) {
            assertTrue("\"" + part + "\" isn't in:\n" + text, text.contains(part));
        }
    }

    private void write() {
        Page boot = kb.create("Boot", null, "Starts in [[function:main]].\n\n- [x] Entry\n- [ ] Clock setup\n\n"
                + "[[page:Header]] says how it's checked.", "status/in-progress", "firmware");
        kb.create("Header", boot, "[[function:parse_header|The parser]] reads a [[datatype:/FwHeader]] from flash.\n\n"
                + "The checksum is a CRC-32, at [[address:00401104]].", "crypto");
        kb.create("Uart", null, "Frames have a checksum. See [[function:nowhere]] and [[symbol:g_config]].");
    }

    @Test
    public void anEmptyKnowledgeBase() {
        assertHas(ask("kb_overview"), "# Knowledge Base of firmware.bin", "It has no pages yet.",
                "0 of 6 functions have a page");
        assertHas(ask("kb_list_pages"), "no pages yet");
        assertHas(ask("kb_subsystems"), "No subsystems");
        assertHas(ask("kb_search", "query", "crc"), "No page");
        assertHas(ask("kb_about", "target", "main"), "# Function main at 00401000", "No page mentions it.",
                "Calls, without a page: parse_header, update");
        assertHas(ask("kb_suggest_next"), "uart_send");
    }

    @Test
    public void overview() {
        write();
        assertHas(ask("kb_overview"), "x86:LE:32:default", "3 pages with 7 links, 1 of them broken",
                "Statuses: In progress 1, none 2", "Tags: crypto 1, firmware 1", "Tasks: 1 open of 2, in \"Boot\"",
                "2 of 6 functions have a page", "- \"Uart\", 20", "by ann");
    }

    @Test
    public void pagesAreListedAsATree() {
        write();
        assertEquals("- \"Boot\" [in-progress] #firmware\n  - \"Header\" #crypto\n- \"Uart\"\n", ask("kb_list_pages"));
        assertEquals("- \"Header\" #crypto\n", ask("kb_list_pages", "under", "header"));
        Page other = kb.create("header", null, "");
        assertHas(ask("kb_list_pages"), "\"Header\" (id ", "\"header\" (id " + other.id() + ")");
        assertHas(ask("kb_read_page", "page", other.id()), "# header\n", "(The page is empty.)");
    }

    @Test
    public void search() {
        write();
        String found = ask("kb_search", "query", "CRC checksum");
        assertHas(found, "2 pages:", "> The checksum is a CRC-32", "Under Boot");
        assertTrue("both words come first", found.indexOf("Header") < found.indexOf("Uart"));
        assertHas(ask("kb_search", "query", "checksum tag:crypto"), "1 page:", "Header");
        assertHas(ask("kb_search", "query", "status:in-progress"), "1 page:", "Boot");
        assertHas(ask("kb_search", "query", "checksum", "limit", "1"), "2 pages, the best 1:");
        assertHas(ask("kb_search", "query", "zebra"), "No page has any of these words.");
        assertHas(problem("kb_search"), "kb_search needs query");
    }

    @Test
    public void aPage() {
        write();
        assertHas(ask("kb_read_page", "page", "Header"), "# Header\n\nUnder: Boot\nTags: crypto\nLast changed: 20",
                "by ann\nLinked from: \"Boot\"\nId: ", "---\n\n[[function:parse_header|The parser]] reads");
        assertHas(ask("kb_read_page", "page", "boot"), "Status: in-progress", "Pages under it: \"Header\"");
        assertEquals("There's no page \"Head\" in firmware.bin. There is \"Header\".",
                problem("kb_read_page", "page", "Head"));
        assertHas(problem("kb_read_page", "page", "Zebra"), "kb_list_pages");
    }

    @Test
    public void aLongPageComesInParts() {
        String text = "0123456789".repeat(2500) + "END";
        kb.create("Long", null, text);
        String first = ask("kb_read_page", "page", "Long");
        assertHas(first, "5003 more characters: go on with offset 20000.");
        assertTrue(ask("kb_read_page", "page", "Long", "offset", "20000").endsWith("789END"));
        assertHas(problem("kb_read_page", "page", "Long", "offset", "25003"), "only 25003 characters");
        kb.create("Emoji", null, "x".repeat(KbTools.PAGE_CHARS - 1) + "\ud83d\ude00!");
        assertHas(ask("kb_read_page", "page", "Emoji"), "offset " + (KbTools.PAGE_CHARS - 1));
        assertTrue(ask("kb_read_page", "page", "Emoji", "offset", "" + (KbTools.PAGE_CHARS - 1))
                .endsWith("\ud83d\ude00!"));
    }

    @Test
    public void aboutAFunction() {
        write();
        kb.addTo(kb.createSubsystem("Loader", ""), t.function("parse_header"));
        for (String target : List.of("parse_header", "00401100", "0x401100", "[[function:parse_header|x]]")) {
            assertHas(ask("kb_about", "target", target), "# Function parse_header at 00401100", "FwHeader *",
                    "- \"Header\" #crypto", "  > [[function:parse_header|The parser]] reads",
                    "  > The checksum is a CRC-32, at [[address:00401104]]", "In the subsystem Loader.",
                    "Types it uses that have pages:\n- /FwHeader: \"Header\"",
                    "Called by, with pages:\n- main: \"Boot\"", "Calls, without a page: read_block");
        }
        assertHas(problem("kb_about", "target", "nowhere"), "kb_search");
    }

    @Test
    public void aboutOtherThings() {
        write();
        assertHas(ask("kb_about", "target", "00401104"), "# 00401104", "In the function parse_header",
                "- \"Header\"", "> The checksum is a CRC-32");
        assertHas(ask("kb_about", "target", "g_config"), "# 00402000 (g_config)", "- \"Uart\"", "[[symbol:g_config]]");
        assertHas(ask("kb_about", "target", "FwHeader"), "# Data type /FwHeader", "- \"Header\"");
        assertHas(ask("kb_about", "target", "/UartFrame"), "No page mentions it.");
    }

    @Test
    public void subsystems() {
        write();
        kb.addTo(kb.createSubsystem("Loader", "Reads the image."), t.function("parse_header"), t.function("read_block"));
        kb.addTo(kb.addTo(kb.createSubsystem("Serial", ""), t.function("uart_send")), t.type("/UartFrame"));
        assertHas(ask("kb_subsystems"), "## Loader\nReads the image.\n2 functions and 0 data types; 1 has a page.\n"
                + "Depends on Serial: 1 call\n", "## Serial\n1 function and 1 data type; 0 have a page.\n",
                "3 of 6 functions are in none.");
        String loader = ask("kb_subsystems", "name", "loader");
        assertHas(loader, "- function parse_header at 00401100 (has a page)\n- function read_block at 00401200\n",
                "May belong to it too, by their calls: main");
        assertFalse(loader.contains("## Serial"));
        assertHas(ask("kb_overview"), "Subsystems: Loader, Serial");
        assertHas(problem("kb_subsystems", "name", "x"), "There is: Loader, Serial");
    }

    @Test
    public void whatsNext() {
        write();
        assertHas(ask("kb_suggest_next", "limit", "2"), "- read_block at 00401200: Called by parse_header");
        assertHas(problem("kb_suggest_next", "limit", "0"), "from 1 to 50");
    }

    /** It's worked out anew once something changes, and not before. */
    @Test
    public void changesShow() throws Exception {
        write();
        assertHas(ask("kb_about", "target", "update"), "No page mentions it.");
        kb.setText(kb.page("Uart"), "Now [[function:update]].");
        assertHas(ask("kb_about", "target", "update"), "- \"Uart\"");
        long before = t.program.getModificationNumber();
        ask("kb_overview");
        ask("kb_subsystems");
        assertEquals("reading changes nothing", before, t.program.getModificationNumber());
        t.change(() -> t.function("update").setName("refresh", ghidra.program.model.symbol.SourceType.USER_DEFINED));
        assertHas(ask("kb_about", "target", "refresh"), "# Function refresh");
    }

    @Test
    public void templatesArentPages() {
        PageService pages = new PageService(t.program);
        pages.saveAsTemplate(pages.createPage("Real", null, "me", "x"), "Mine", null, "me");
        assertEquals("- \"Real\"\n", ask("kb_list_pages"));
    }

    @Test
    public void severalPrograms() throws Exception {
        write();
        try (TestProgram other = new TestProgram()) {
            Program second = other.program;
            other.change(() -> second.setName("boot.bin"));
            open = new OpenPrograms(List.of(second, t.program), second);
            assertHas(ask("kb_overview"), "# Knowledge Base of boot.bin", "Also open: ");
            assertHas(ask("kb_overview", "program", "Firmware.bin"), "3 pages");
            assertHas(problem("kb_overview", "program", "x"), "\"x\" isn't open in Ghidra. Open: ");
            other.change(() -> second.setName("firmware.bin"));
            open = new OpenPrograms(List.of(t.program), null);
            assertHas(ask("kb_overview"), "3 pages");
        }
        open = OpenPrograms.NONE;
        assertHas(problem("kb_overview"), "No program is open in Ghidra.");
    }

    @Test
    public void aProgramThatWasJustClosed() throws Exception {
        TestProgram gone = new TestProgram();
        open = new OpenPrograms(List.of(gone.program), gone.program);
        gone.close();
        assertHas(problem("kb_overview"), "was just closed");
    }

    @Test
    public void programsAreLetGoOf() {
        write();
        ask("kb_overview");
        ask("kb_subsystems");
        problem("kb_read_page", "page", "x");
        assertEquals(1, t.program.getConsumerList().size());
    }
}
