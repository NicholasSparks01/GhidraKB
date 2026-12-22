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
package kb.mentions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import ghidra.program.model.address.Address;
import ghidra.program.model.address.AddressSet;
import ghidra.program.model.address.AddressSpace;
import ghidra.program.model.address.GenericAddressSpace;
import kb.model.KbPage;
import kb.model.KbReference;
import org.junit.Test;

import java.util.List;
import java.util.Set;

/**
 * Which pages the "Mentioned here" panel lists for a cursor location, and in
 * what order. Uses a stand-alone address space, so no Program is needed.
 */
public class MentionIndexTest {

    private final AddressSpace ram = new GenericAddressSpace("ram", 32, AddressSpace.TYPE_RAM, 0);

    private Address a(long offset) {
        return ram.getAddress(offset);
    }

    private AddressSet range(long from, long to) {
        return new AddressSet(a(from), a(to));
    }

    private static KbPage page(String title) {
        return new KbPage(title, "", "tester");
    }

    private static KbReference ref(KbReference.Type type, String target) {
        return new KbReference(type, target, null);
    }

    // A function at 0x1000-0x10ff; cursor on an instruction at 0x1010-0x1013.
    private final AddressSet fnBody = range(0x1000, 0x10ff);

    @Test
    public void ranksAtCursorThenFunctionThenDataTypeThenInFunction() {
        KbPage atCursor = page("Z at cursor");
        KbPage function = page("Y function");
        KbPage type = page("X type");
        KbPage inFunction = page("W in function");
        KbPage elsewhere = page("V elsewhere");

        MentionIndex index = new MentionIndex();
        index.addAddresses(inFunction, ref(KbReference.Type.ADDRESS, "1080"), range(0x1080, 0x1083), false);
        index.addAddresses(elsewhere, ref(KbReference.Type.ADDRESS, "2000"), range(0x2000, 0x2003), false);
        index.addAddresses(function, ref(KbReference.Type.FUNCTION, "parse"), fnBody, true);
        index.addAddresses(atCursor, ref(KbReference.Type.ADDRESS, "1010"), range(0x1010, 0x1013), false);
        index.addDataType(type, ref(KbReference.Type.DATATYPE, "/hdr"), "/hdr");

        List<MentionIndex.Match> found = index.find(a(0x1012), fnBody, Set.of("/hdr"));

        assertEquals(List.of(atCursor, function, type, inFunction), found.stream().map(MentionIndex.Match::page).toList());
        assertEquals(List.of(MentionIndex.Kind.AT_CURSOR, MentionIndex.Kind.FUNCTION,
                MentionIndex.Kind.DATA_TYPE, MentionIndex.Kind.IN_FUNCTION),
                found.stream().map(MentionIndex.Match::kind).toList());
    }

    @Test
    public void pageAppearsOnceWithItsBestKindAndAllMatchingLinks() {
        KbPage p = page("Parser notes");
        KbReference fnRef = ref(KbReference.Type.FUNCTION, "parse");
        KbReference addrRef = ref(KbReference.Type.ADDRESS, "1010");
        KbReference otherRef = ref(KbReference.Type.ADDRESS, "1080");
        MentionIndex index = new MentionIndex();
        index.addAddresses(p, fnRef, fnBody, true);
        index.addAddresses(p, otherRef, range(0x1080, 0x1083), false);
        index.addAddresses(p, addrRef, range(0x1010, 0x1013), false);

        List<MentionIndex.Match> found = index.find(a(0x1010), fnBody, Set.of());

        assertEquals(1, found.size());
        assertEquals(MentionIndex.Kind.AT_CURSOR, found.get(0).kind());
        assertEquals(List.of(fnRef, otherRef, addrRef), found.get(0).refs());
    }

    @Test
    public void outsideAnyFunctionOnlyExactSpotsMatch() {
        KbPage exact = page("Exact");
        KbPage nearby = page("Nearby");
        MentionIndex index = new MentionIndex();
        index.addAddresses(exact, ref(KbReference.Type.SYMBOL, "g_table"), range(0x5000, 0x50ff), false);
        index.addAddresses(nearby, ref(KbReference.Type.ADDRESS, "5100"), range(0x5100, 0x5103), false);

        List<MentionIndex.Match> found = index.find(a(0x5004), null, Set.of());

        assertEquals(List.of(exact), found.stream().map(MentionIndex.Match::page).toList());
    }

    @Test
    public void functionLinkDoesNotMatchFromAnotherFunction() {
        KbPage p = page("Other function");
        MentionIndex index = new MentionIndex();
        index.addAddresses(p, ref(KbReference.Type.FUNCTION, "other"), range(0x3000, 0x30ff), true);

        assertTrue(index.find(a(0x1010), fnBody, Set.of()).isEmpty());
    }

    @Test
    public void tiesAreOrderedByTitleIgnoringCase() {
        KbPage b = page("beta");
        KbPage a = page("Alpha");
        MentionIndex index = new MentionIndex();
        index.addAddresses(b, ref(KbReference.Type.ADDRESS, "1010"), range(0x1010, 0x1013), false);
        index.addAddresses(a, ref(KbReference.Type.ADDRESS, "1010"), range(0x1010, 0x1013), false);

        assertEquals(List.of(a, b), index.find(a(0x1010), fnBody, Set.of()).stream()
                .map(MentionIndex.Match::page).toList());
    }

    @Test
    public void marksListFunctionPagesFirstAndEachPageOnce() {
        KbPage note = page("A note");
        KbPage about = page("B about");
        MentionIndex index = new MentionIndex();
        index.addMark(a(0x1000), note, false);
        index.addMark(a(0x1000), about, false);
        index.addMark(a(0x1000), about, true);
        index.addMark(a(0x1000), about, false);
        index.addMark(a(0x2000), note, false);

        assertEquals(new AddressSet(range(0x1000, 0x1000)).union(range(0x2000, 0x2000)), index.markedAddresses());
        assertEquals(List.of(new MentionIndex.Mark(about, true), new MentionIndex.Mark(note, false)),
                index.marksAt(a(0x1000)));
        assertTrue(index.marksAt(a(0x1001)).isEmpty());
    }

    /** The binary search must find just what looking at every range would. */
    @Test
    public void rangesAreFoundLikeAFullScanWould() {
        java.util.Random rnd = new java.util.Random(7);
        for (int round = 0; round < 50; round++) {
            RangeIndex<Integer> index = new RangeIndex<>();
            int[][] ranges = new int[rnd.nextInt(60)][];
            for (int i = 0; i < ranges.length; i++) {
                int start = rnd.nextInt(500);
                ranges[i] = new int[] { start, start + (rnd.nextInt(5) == 0 ? rnd.nextInt(300) : rnd.nextInt(4)) };
                index.add(a(ranges[i][0]), a(ranges[i][1]), i);
            }
            for (int q = 0; q < 60; q++) {
                int from = rnd.nextInt(800);
                int to = from + (q % 2 == 0 ? 0 : rnd.nextInt(100));
                Set<Integer> expected = new java.util.TreeSet<>();
                for (int i = 0; i < ranges.length; i++) {
                    if (ranges[i][0] <= to && ranges[i][1] >= from) {
                        expected.add(i);
                    }
                }
                Set<Integer> found = new java.util.TreeSet<>();
                index.touching(a(from), a(to), found::add);
                assertEquals(expected, found);
            }
        }
    }

    @Test
    public void emptyOrMissingInputsFindNothing() {
        MentionIndex index = new MentionIndex();
        index.addAddresses(page("Ignored"), ref(KbReference.Type.ADDRESS, "x"), new AddressSet(), false);
        index.addAddresses(page("Ignored too"), ref(KbReference.Type.ADDRESS, "x"), null, false);
        index.addDataType(page("No path"), ref(KbReference.Type.DATATYPE, ""), "");
        assertTrue(index.isEmpty());
        assertTrue(index.find(null, fnBody, Set.of()).isEmpty());
    }
}
