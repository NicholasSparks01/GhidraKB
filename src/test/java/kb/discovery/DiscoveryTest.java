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
package kb.discovery;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import ghidra.program.model.address.AddressSpace;
import ghidra.program.model.address.GenericAddressSpace;
import kb.discovery.Discovery.Call;
import kb.discovery.Discovery.Fn;
import kb.discovery.Discovery.Suggestion;
import kb.model.KbPage;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Ranking what to document next, and the knowledge map. */
public class DiscoveryTest {

    private final AddressSpace ram = new GenericAddressSpace("ram", 32, AddressSpace.TYPE_RAM, 0);

    private Fn fn(String name, long at) {
        return new Fn(ram.getAddress(at), name);
    }

    private final Fn main = fn("main", 0x100);
    private final Fn parse = fn("parse_header", 0x200);
    private final Fn read = fn("read_block", 0x300);
    private final Fn memcpy = fn("memcpy", 0x400);
    private final Fn log = fn("log_msg", 0x500);

    @Test
    public void neighboursOfDocumentedFunctionsComeFirst() {
        Set<ghidra.program.model.address.Address> documented = Set.of(parse.entry(), main.entry());
        List<Call> calls = List.of(new Call(main, parse), new Call(parse, read), new Call(main, read),
                new Call(parse, memcpy), new Call(log, parse));
        List<Suggestion> next = Discovery.next(documented, calls,
                Map.of(memcpy.entry(), 500, read.entry(), 3), List.of(), 10);
        assertEquals(List.of("read_block", "memcpy", "log_msg"), next.stream().map(s -> s.fn().name()).toList());
        assertEquals(List.of("parse_header", "main"), next.get(0).calledBy());
        assertEquals("Called by parse_header and main", next.get(0).reason());
        assertEquals("Calls parse_header", next.get(2).reason());
    }

    @Test
    public void mostReferencedFillTheListWhenNothingIsDocumented() {
        List<Suggestion> next = Discovery.next(Set.of(), List.of(new Call(main, parse)),
                Map.of(memcpy.entry(), 42), List.of(memcpy, log), 10);
        assertEquals(List.of("memcpy", "log_msg"), next.stream().map(s -> s.fn().name()).toList());
        assertEquals("Referenced 42 times", next.get(0).reason());
    }

    @Test
    public void limitAndLongReasons() {
        Set<ghidra.program.model.address.Address> documented = Set.of(main.entry(), parse.entry(), log.entry());
        List<Call> calls = List.of(new Call(main, read), new Call(parse, read), new Call(log, read),
                new Call(main, memcpy));
        List<Suggestion> next = Discovery.next(documented, calls, Map.of(), List.of(), 1);
        assertEquals(1, next.size());
        assertEquals("Called by main, parse_header and 1 more", next.get(0).reason());
    }

    @Test
    public void knowledgeMapSeparatesDocumentedFromMentioned() {
        KnowledgeMap map = new KnowledgeMap();
        KbPage a = new KbPage("A", null, "me");
        KbPage b = new KbPage("B", null, "me");
        map.mentionInFunction(parse.entry(), b);
        map.documentFunction(parse.entry(), a);
        map.documentType("/fw/hdr", a);
        assertTrue(map.isDocumented(parse.entry()));
        assertTrue(map.hasPages(parse.entry()));
        assertEquals(List.of(a, b), map.pagesFor(parse.entry()));
        map.mentionInFunction(read.entry(), b);
        assertEquals(false, map.isDocumented(read.entry()));
        assertEquals(Set.of(parse.entry(), read.entry()), map.functionsWithPages());
        assertEquals(List.of(a), map.pagesForType("/fw/hdr"));
    }
}
