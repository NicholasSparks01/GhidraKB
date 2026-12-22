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
package kb.subsystem;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.SourceType;
import ghidra.util.task.TaskMonitor;
import kb.PageService;
import kb.TestProgram;
import kb.discovery.KnowledgeMapBuilder;
import kb.links.LinkRewriter.Retarget;
import kb.model.KbReference;
import kb.subsystem.Subsystem.Member;
import kb.subsystem.Subsystem.MemberKind;
import kb.subsystem.Subsystem.Position;
import kb.subsystem.SubsystemAnalysis.Link;
import kb.subsystem.SubsystemAnalysis.Suggestion;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.Map;

/** Subsystems stored in, and compared against, a real (in-memory) program. */
public class SubsystemTest {

    private TestProgram t;
    private SubsystemService service;

    @Before
    public void open() throws Exception {
        t = new TestProgram();
        service = new SubsystemService(t.program);
    }

    @After
    public void close() {
        t.close();
    }

    private Member fn(String name) {
        return MemberTargets.of(t.function(name));
    }

    private Subsystem make(String name, Member... members) {
        Subsystem s = Subsystem.create(name, "", 0).withMembers(List.of(members));
        service.create(s);
        return s;
    }

    private SubsystemAnalysis analyze() {
        List<kb.model.KbPage> pages = new PageService(t.program).loadAll();
        return SubsystemAnalysis.compute(t.program, service.loadAll(), KnowledgeMapBuilder.build(t.program, pages),
                TaskMonitor.DUMMY);
    }

    @Test
    public void encodingKeepsEverything() {
        Subsystem s = new Subsystem("id", "Net \\ TLS", "Two\nlines,\ta tab", 3, "page-1", new Position(-40, 12),
                List.of(new Member(MemberKind.FUNCTION, "base+1a40", "ns::operator new"),
                        new Member(MemberKind.DATATYPE, "/net/Odd name\\n", "Odd name\\n")));
        assertEquals(s, SubsystemCodec.decode("id", SubsystemCodec.encode(s)));
        String later = SubsystemCodec.encode(s) + "later 1\nodd\n";
        assertEquals(s.members(), SubsystemCodec.decode("id", later).members());
        assertEquals("what a later version added is kept through a change", later.replace("Net ", "Not "),
                SubsystemCodec.encode(SubsystemCodec.decode("id", later).withDetails("Not \\ TLS",
                        s.description(), s.color())));
        assertEquals("", SubsystemCodec.decode("id", "").name());
    }

    @Test
    public void changesAreSavedAndUndone() throws Exception {
        Subsystem serial = make("Serial", fn("uart_send"));
        make("Boot");
        assertEquals(List.of("Boot", "Serial"), service.loadAll().stream().map(Subsystem::name).toList());

        service.addMembers(serial.id(), List.of(fn("uart_send"), fn("log_msg"), MemberTargets.of(t.type("/UartFrame"))));
        assertEquals(3, service.load(serial.id()).members().size());
        t.program.undo();
        assertEquals(1, service.load(serial.id()).members().size());
        t.program.redo();
        service.removeMember(serial.id(), fn("log_msg"));
        assertEquals(2, service.load(serial.id()).members().size());
        service.setPositions(Map.of(serial.id(), new Position(10, 20)));
        assertEquals(new Position(10, 20), service.load(serial.id()).position());
        service.delete(serial.id());
        assertNull(service.load(serial.id()));
        assertEquals(1, service.loadAll().size());
        assertEquals("pages are kept apart", 0, new PageService(t.program).loadAll().size());
    }

    @Test
    public void movingIsOneUndoStep() throws Exception {
        Subsystem a = make("A", fn("update"));
        Subsystem b = make("B");
        service.moveMember(a.id(), b.id(), fn("update"));
        assertEquals(0, service.load(a.id()).members().size());
        assertEquals(1, service.load(b.id()).members().size());
        t.program.undo();
        assertEquals(1, service.load(a.id()).members().size());
        assertEquals(0, service.load(b.id()).members().size());
    }

    @Test
    public void functionsSurviveRenamingRebasingAndMoving() throws Exception {
        Member member = fn("update");
        t.change(() -> t.function("update").setName("fw_update", SourceType.USER_DEFINED));
        assertEquals("fw_update", MemberTargets.function(t.program, member).getName());

        t.change(() -> t.program.setImageBase(t.program.getImageBase().add(0x100000), true));
        Function moved = MemberTargets.function(t.program, member);
        assertEquals("fw_update", moved.getName());

        // Gone from there, but recreated somewhere else under its last known name.
        Member renamed = MemberTargets.of(moved);
        t.change(() -> {
            t.program.getFunctionManager().removeFunction(moved.getEntryPoint());
            t.program.getSymbolTable().removeSymbolSpecial(
                    t.program.getSymbolTable().getPrimarySymbol(moved.getEntryPoint()));
        });
        assertNull(MemberTargets.function(t.program, renamed));
        t.builder.createEmptyFunction("fw_update", "0x504000", 0x10, null);
        assertEquals("fw_update", MemberTargets.function(t.program, renamed).getName());
    }

    @Test
    public void typesFollowRenames() {
        Subsystem s = make("Serial", MemberTargets.of(t.type("/UartFrame")), fn("uart_send"));
        assertTrue(service.retarget(List.of(Retarget.rename(KbReference.Type.DATATYPE, "/UartFrame", "/io/Frame"))));
        Subsystem after = service.load(s.id());
        assertEquals(new Member(MemberKind.DATATYPE, "/io/Frame", "Frame"), after.members().get(0));
        assertEquals(fn("uart_send"), after.members().get(1));
    }

    @Test
    public void dependenciesBetweenSubsystemsAreCounted() {
        Subsystem boot = make("Boot", fn("parse_header"), fn("read_block"));
        Subsystem serial = make("Serial", fn("uart_send"), MemberTargets.of(t.type("/UartFrame")));
        Subsystem types = make("Formats", MemberTargets.of(t.type("/FwHeader")));
        SubsystemAnalysis a = analyze();

        assertEquals(2, a.links().size());
        Link call = a.links().stream().filter(l -> l.toId().equals(serial.id())).findFirst().orElseThrow();
        assertEquals(boot.id(), call.fromId());
        assertEquals(1, call.calls());
        assertEquals("read_block", call.uses().get(0).from());
        assertEquals("uart_send", call.uses().get(0).to());
        Link use = a.links().stream().filter(l -> l.toId().equals(types.id())).findFirst().orElseThrow();
        assertEquals(1, use.types());
        assertEquals(6, a.functions());
        assertEquals(3, a.unassigned());
    }

    @Test
    public void aFunctionInBothSubsystemsIsNotACrossing() {
        make("Boot", fn("read_block"), fn("uart_send"));
        make("Serial", fn("uart_send"));
        assertEquals(0, analyze().links().size());
    }

    @Test
    public void neighboursInNoSubsystemAreSuggested() {
        Subsystem s = make("Update", fn("update"), fn("read_block"));
        make("Logging", fn("log_msg"));
        List<Suggestion> next = analyze().group(s.id()).suggestions();
        assertEquals("uart_send", next.get(0).name()); // both members call it
        assertEquals(2, next.get(0).links());
        assertEquals(List.of("main", "parse_header", "uart_send"),
                next.stream().map(Suggestion::name).sorted().toList());
    }

    @Test
    public void whatIsGoneIsMarkedMissing() throws Exception {
        Subsystem s = make("Serial", new Member(MemberKind.FUNCTION, "base+9999", "gone_fn"),
                new Member(MemberKind.DATATYPE, "/Gone", "Gone"), fn("uart_send"));
        SubsystemAnalysis.Group g = analyze().group(s.id());
        assertEquals(List.of("gone_fn", "uart_send", "Gone"),
                g.items().stream().map(SubsystemAnalysis.Item::name).toList());
        assertEquals(2, g.items().stream().filter(SubsystemAnalysis.Item::missing).count());
    }
}
