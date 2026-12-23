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

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import ghidra.framework.options.Options;
import kb.PageService;
import kb.TestProgram;
import kb.api.KnowledgeBase;
import kb.api.Page;
import kb.model.UserTemplates;
import kb.proposals.Outcome;
import kb.proposals.Proposal;
import kb.proposals.Proposals;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** What an agent proposes. */
public class ProposeToolsTest {

    private TestProgram t;
    private KnowledgeBase kb;
    private Proposals proposals;
    private List<McpProtocol.Tool> tools;
    private boolean allowed = true;
    private Page boot;

    @Before
    public void setUp() throws Exception {
        t = new TestProgram();
        kb = KnowledgeBase.of(t.program).signedAs("ann");
        boot = kb.create("Boot", null, "Starts in [[function:main]].\n\nThe clock is slow. The clock is old.",
                "firmware");
        kb.createSubsystem("Loader", "Reads the image.");
        proposals = new Proposals(t.program);
        OpenPrograms open = new OpenPrograms(List.of(t.program), t.program);
        tools = KbTools.of(() -> open, () -> allowed);
    }

    @After
    public void tearDown() {
        t.close();
    }

    private String call(boolean works, String tool, String arguments) {
        JsonObject r = tools.stream().filter(x -> x.name().equals(tool)).findFirst().orElseThrow()
                .call(JsonParser.parseString(arguments.replace('\'', '"')).getAsJsonObject(), "claude-code");
        String text = r.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString();
        assertEquals(text, !works, r.get("isError").getAsBoolean());
        return text;
    }

    private String ask(String tool, String arguments) {
        return call(true, tool, arguments);
    }

    private void refused(String tool, String arguments, String because) {
        int before = proposals.all().size();
        String text = call(false, tool, arguments);
        assertTrue(text, text.contains(because));
        assertEquals(before, proposals.all().size());
    }

    private Proposal last() {
        List<Proposal> all = proposals.waiting();
        return all.get(all.size() - 1);
    }

    /** Everything the Knowledge Base has in the program. */
    private Map<String, String> stored() {
        Map<String, String> all = new TreeMap<>();
        for (String category : t.program.getOptionsNames()) {
            Options o = t.program.getOptions(category);
            o.getOptionNames().forEach(n -> all.put(category + "/" + n, o.getValueAsString(n)));
        }
        return all;
    }

    @Test
    public void noToolChangesTheProgram() throws Exception {
        t.change(() -> t.function("main").setComment("one"));
        t.program.undo();
        Map<String, String> before = stored();
        assertTrue(before.size() > 1);
        String undo = t.program.getUndoName();
        String redo = t.program.getRedoName();
        ask("kb_propose_page", "{'title':'CRC','text':'Text','reason':'r'}");
        ask("kb_propose_edit", "{'page':'Boot','reason':'r','edits':[{'find':'slow','replace':'fast'}],'append':'More',"
                + "'add_tags':['a'],'remove_tags':['firmware'],'status':'Done'}");
        ask("kb_propose_subsystem", "{'name':'Serial','reason':'r','add':['uart_send']}");
        ask("kb_propose_subsystem", "{'name':'Loader','reason':'r','add':['main']}");
        ask("kb_withdraw", "{'proposal':'" + last().id() + "'}");
        for (McpProtocol.Tool tool : tools) {
            tool.call(new JsonObject(), "x");
            if (!tool.name().startsWith("kb_propose")) {
                continue;
            }
            assertFalse(tool.definition().getAsJsonObject("annotations").get("destructiveHint").getAsBoolean());
        }
        assertEquals(3, proposals.waiting().size());
        assertEquals(before, stored());
        assertEquals(undo, t.program.getUndoName());
        assertEquals(redo, t.program.getRedoName());
        assertTrue(t.program.canRedo());
    }

    @Test
    public void whatsWaitingIsntKnowledge() {
        ask("kb_propose_page", "{'title':'Checksum','text':'About [[function:update]]','reason':'r'}");
        assertFalse(ask("kb_list_pages", "{}").contains("Checksum"));
        assertTrue(ask("kb_search", "{'query':'checksum'}").contains("No page"));
        assertTrue(ask("kb_about", "{'target':'update'}").contains("No page mentions it"));
    }

    @Test
    public void aPage() {
        String said = ask("kb_propose_page", "{'title':' The  CRC ','text':'  Seeded, see [[page:Boot]], [[page:The CRC]] "
                + "and [[function:nope]].','reason':'Not written down','parent':'boot','tags':['#crypto','crypto'],"
                + "'status':'In progress','evidence':['main','0x402000','/FwHeader','UartFrame','[[symbol:g_config]]']}");
        Proposal p = last();
        assertTrue(said, said.contains(p.id()) && said.contains("Nothing has changed yet")
                && said.contains("lead nowhere: [[function:nope]].\n"));
        assertEquals("claude-code", p.agent());
        assertEquals("The CRC", p.title());
        assertEquals(boot.id(), p.parent());
        assertEquals("Seeded, see [[page:Boot]], [[page:The CRC]] and [[function:nope]].\n", p.text());
        assertEquals("in-progress", p.status());
        assertEquals(List.of("[[function:main]]", "[[address:00402000]]", "[[datatype:/FwHeader]]",
                "[[datatype:/UartFrame]]", "[[symbol:g_config]]"), p.evidence());
        ask("kb_propose_page", "{'title':'Table','text':'x','reason':'r','parent':'the crc'}");
        assertEquals(p.target(), last().parent());
        assertNull(proposals.accept(p, proposals.check(p), null, "ann"));
        assertEquals("ann via claude-code", new PageService(t.program).loadAll().stream()
                .filter(x -> x.getTitle().equals("The CRC")).findFirst().orElseThrow().getLastModifiedBy());
    }

    @Test
    public void aPageThatIsRefused() {
        refused("kb_propose_page", "{'title':'BOOT','text':'x','reason':'r'}", "kb_propose_edit");
        refused("kb_propose_page", "{'title':'A','text':'x'}", "needs reason");
        refused("kb_propose_page", "{'title':'A','text':'x','reason':'r','parent':'Nope'}", "no page \"Nope\"");
        refused("kb_propose_page", "{'title':'A','text':'x','reason':'r','evidence':['nope']}", "can't be evidence");
        refused("kb_propose_page", "{'title':'A','text':'x','reason':'r','tags':['a,b']}", "can't be a tag");
        refused("kb_propose_page", "{'title':'A','text':'x','reason':'r','tags':['status/done']}", "is a status");
        refused("kb_propose_page", "{'title':'A','text':'x','reason':'r','tags':'a'}", "a list of texts");
        refused("kb_propose_page", "{'title':'A','text':'" + "x".repeat(Proposals.MOST_CHARACTERS) + "','reason':'r'}",
                "Split it up");
    }

    @Test
    public void anEdit() {
        ask("kb_propose_edit", "{'page':'" + boot.id() + "','reason':'r','edits':[{'find':'clock is slow. ',"
                + "'replace':'clock is fast. '}]}");
        Outcome o = proposals.check(last());
        assertTrue(o.fits());
        assertEquals("Starts in [[function:main]].\n\nThe clock is fast. The clock is old.", o.after().getMarkdownBody());
        ask("kb_propose_edit", "{'page':'Boot','reason':'r','status':'Done'}");
        assertEquals(List.of("firmware", "status/done"), proposals.check(last()).after().getTags());
    }

    @Test
    public void anEditThatIsRefused() {
        refused("kb_propose_edit", "{'page':'Boot','reason':'r'}", "changes nothing");
        refused("kb_propose_edit", "{'page':'Boot','reason':'r','add_tags':['firmware']}", "like this already");
        refused("kb_propose_edit", "{'page':'Boot','reason':'r','edits':[{'find':'clock','replace':'x'}]}",
                "more than once");
        refused("kb_propose_edit", "{'page':'Boot','reason':'r','edits':[{'find':'quartz','replace':'x'}]}",
                "kb_read_page");
        refused("kb_propose_edit", "{'page':'Boot','reason':'r','edits':[{'find':' ','replace':'x'}]}", "is empty");
        refused("kb_propose_edit", "{'page':'Boot','reason':'r','edits':[{'find':'slow'}]}", "find");
        refused("kb_propose_edit", "{'page':'Nope','reason':'r','append':'x'}", "no page \"Nope\"");
    }

    /** Those aren't pages to an agent, so it can't change them either. */
    @Test
    public void templatesAreLeftAlone() {
        new PageService(t.program).ensureTemplatesFolder();
        refused("kb_propose_edit", "{'page':'" + UserTemplates.FOLDER_ID + "','reason':'r','append':'x'}", "no page");
    }

    @Test
    public void aSubsystem() {
        ask("kb_propose_subsystem", "{'name':'Serial','description':'Logs','reason':'r','add':['uart_send','00401400',"
                + "'log_msg','UartFrame']}");
        assertEquals(3, proposals.check(last()).groupAfter().members().size());
        ask("kb_propose_subsystem", "{'name':'loader','reason':'r','add':['main']}");
        assertEquals("Loader", last().title());
        refused("kb_propose_subsystem", "{'name':'Loader','reason':'r'}", "\"add\"");
        refused("kb_propose_subsystem", "{'name':'Loader','reason':'r','description':'x','add':['main']}",
                "description");
        refused("kb_propose_subsystem", "{'name':'New','reason':'r','add':['nope']}", "no function or data type");
    }

    @Test
    public void whatCameOfThem() {
        assertTrue(ask("kb_proposals", "{}").contains("no proposals"));
        ask("kb_propose_page", "{'title':'A','text':'x','reason':'r'}");
        String first = last().id();
        assertTrue(ask("kb_propose_page", "{'title':'A','text':'x','reason':'again'}").contains(
                "proposed already, as " + first));
        ask("kb_propose_page", "{'title':'B','text':'x','reason':'r'}");
        proposals.reject(List.of(last()), "Too short");
        ask("kb_propose_edit", "{'page':'Boot','reason':'r','edits':[{'find':'slow','replace':'fast'}]}");
        kb.setText(boot, "Rewritten");
        String said = ask("kb_proposals", "{}");
        assertTrue(said, said.contains(first + ", new page \"A\": waiting\n"));
        assertTrue(said, said.contains("new page \"B\": rejected, because: Too short\n"));
        assertTrue(said, said.contains("edit of \"Boot\": waiting. The page doesn't have this text any more"));
        ask("kb_withdraw", "{'proposal':'" + first + "'}");
        assertTrue(ask("kb_proposals", "{}").contains("\"A\": taken back"));
        refused("kb_withdraw", "{'proposal':'" + first + "'}", "already");
        refused("kb_withdraw", "{'proposal':'nope'}", "no proposal");
    }

    @Test
    public void onlyWhenAllowed() {
        assertTrue(tools.stream().filter(x -> x.name().startsWith("kb_propos")).allMatch(McpProtocol.Tool::isOffered));
        assertTrue(KbTools.instructions(true).contains("kb_propose_page"));
        allowed = false;
        assertEquals(7, tools.stream().filter(McpProtocol.Tool::isOffered).count());
        refused("kb_propose_page", "{'title':'A','text':'x','reason':'r'}", "turned proposing off");
        refused("kb_proposals", "{}", "turned proposing off");
        assertFalse(KbTools.instructions(false).contains("propose"));
        ask("kb_overview", "{}");
    }

    @Test
    public void sayWhatTheyTake() {
        JsonObject edit = tools.stream().filter(x -> x.name().equals("kb_propose_edit")).findFirst().orElseThrow()
                .definition();
        assertFalse(edit.getAsJsonObject("annotations").get("readOnlyHint").getAsBoolean());
        JsonObject edits = edit.getAsJsonObject("inputSchema").getAsJsonObject("properties").getAsJsonObject("edits");
        assertEquals("array", edits.get("type").getAsString());
        JsonArray needed = edits.getAsJsonObject("items").getAsJsonArray("required");
        assertEquals("[\"find\",\"replace\"]", needed.toString());
    }
}
