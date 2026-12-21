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
package kb.graph;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import ghidra.util.task.TaskMonitor;
import kb.TestProgram;
import kb.graph.GraphEdge.Relation;
import kb.graph.GraphNode.Kind;
import kb.model.KbPage;
import kb.storage.KbPageCodec;
import kb.subsystem.MemberTargets;
import kb.subsystem.Subsystem;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;

/** The Knowledge Graph of a real (in-memory) program. */
public class KnowledgeGraphBuilderTest {

    private TestProgram t;

    @Before
    public void open() throws Exception {
        t = new TestProgram();
    }

    @After
    public void close() {
        t.close();
    }

    private static KbPage page(String title, KbPage parent, String body) {
        KbPage p = new KbPage(title, parent == null ? null : parent.getId(), "test");
        p.setMarkdownBody(body);
        KbPageCodec.extractReferences(p);
        return p;
    }

    private String fn(String name) {
        return KnowledgeGraphBuilder.functionId(t.function(name).getEntryPoint());
    }

    private static boolean has(KnowledgeGraph g, String from, Relation relation, String to) {
        return g.edges().contains(new GraphEdge(from, to, relation));
    }

    @Test
    public void pagesTheirLinksAndTheProgramAreRelated() {
        KbPage boot = page("Boot", null, "[[function:parse_header]] [[symbol:read_block]] [[address:00401300]] "
                + "[[address:00401104]] [[symbol:g_config]] [[bookmark:Boot]] [[page:Header]] [[function:gone]]");
        KbPage header = page("Header", boot, "[[datatype:/FwHeader]] [[datatype:/Version]]");
        KnowledgeGraph g = KnowledgeGraphBuilder.build(t.program, List.of(boot, header), List.of(), List.of(),
                TaskMonitor.DUMMY);

        String bootId = KnowledgeGraphBuilder.pageId(boot.getId());
        String headerId = KnowledgeGraphBuilder.pageId(header.getId());
        assertTrue(has(g, bootId, Relation.SUBPAGE, headerId));
        assertTrue(has(g, bootId, Relation.LINKS, headerId));
        assertTrue(has(g, bootId, Relation.LINKS, fn("parse_header")));
        // A symbol naming a function, and a function's entry address, are that function.
        assertTrue(has(g, bootId, Relation.LINKS, fn("read_block")));
        assertTrue(has(g, bootId, Relation.LINKS, fn("update")));
        assertEquals(1, g.nodes().stream().filter(n -> n.kind() == Kind.SYMBOL).count());
        assertEquals(1, g.nodes().stream().filter(n -> n.kind() == Kind.ADDRESS).count());
        assertEquals("1 bookmark", g.node("bookmark:Boot").detail());

        assertTrue(has(g, fn("parse_header"), Relation.CALLS, fn("read_block")));
        assertTrue(has(g, fn("parse_header"), Relation.USES, KnowledgeGraphBuilder.typeId("/FwHeader")));
        assertTrue(has(g, KnowledgeGraphBuilder.typeId("/FwHeader"), Relation.CONTAINS,
                KnowledgeGraphBuilder.typeId("/Version")));
        assertNull("nothing links to main", g.node(fn("main")));
    }

    @Test
    public void expandingAFunctionAddsWhatIsAroundIt() {
        KbPage p = page("P", null, "[[function:parse_header]]");
        KnowledgeGraph g = KnowledgeGraphBuilder.build(t.program, List.of(p), List.of(),
                List.of(t.function("parse_header").getEntryPoint()), TaskMonitor.DUMMY);
        assertTrue(has(g, fn("main"), Relation.CALLS, fn("parse_header")));
        assertTrue(has(g, fn("parse_header"), Relation.CALLS, fn("read_block")));
        assertNotNull(g.node(KnowledgeGraphBuilder.typeId("/FwHeader")));
        assertNull(g.node(fn("uart_send")));
        assertFalse(g.nodes().stream().anyMatch(n -> n.label().equals("void")));
    }

    @Test
    public void subsystemsJoinTheirMembers() {
        KbPage p = page("Serial notes", null, "");
        Subsystem s = Subsystem.create("Serial protocol", "", 0).withPage(p.getId()).withMembers(
                List.of(MemberTargets.of(t.function("uart_send")), MemberTargets.of(t.type("/UartFrame"))));
        KnowledgeGraph g = KnowledgeGraphBuilder.build(t.program, List.of(p), List.of(s), List.of(),
                TaskMonitor.DUMMY);
        String id = KnowledgeGraphBuilder.subsystemId(s.id());
        assertTrue(has(g, id, Relation.MEMBER, fn("uart_send")));
        assertTrue(has(g, id, Relation.MEMBER, KnowledgeGraphBuilder.typeId("/UartFrame")));
        assertTrue(has(g, KnowledgeGraphBuilder.pageId(p.getId()), Relation.LINKS, id));
    }
}
