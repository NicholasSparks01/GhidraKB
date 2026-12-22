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

import ghidra.app.decompiler.ClangFuncNameToken;
import ghidra.app.decompiler.ClangLine;
import ghidra.app.decompiler.ClangToken;
import ghidra.program.model.address.Address;
import ghidra.program.model.address.AddressIterator;
import ghidra.program.model.listing.Function;
import kb.mentions.MentionIndex.Mark;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Which lines of a function's C code get a margin icon, and for which pages:
 * the line with its name for links to the function (or to its first address),
 * and for a link to an address inside it, the line made from that address.
 */
public final class CodeLineMarks {

    private CodeLineMarks() {
    }

    /** By line, counted from 0. */
    public static Map<Integer, List<Mark>> of(Function function, List<ClangLine> lines, MentionIndex index) {
        Map<Integer, List<Mark>> result = new TreeMap<>();
        AddressIterator marked = index.markedAddresses().intersect(function.getBody()).getAddresses(true);
        if (!marked.hasNext() || lines.isEmpty()) {
            return result;
        }
        TreeMap<Address, Integer> lineAt = new TreeMap<>();
        int nameLine = -1;
        for (int i = 0; i < lines.size(); i++) {
            for (ClangToken token : lines.get(i).getAllTokens()) {
                if (nameLine < 0 && token instanceof ClangFuncNameToken) {
                    nameLine = i;
                }
                if (nameLine >= 0 && token.getMinAddress() != null) {
                    lineAt.putIfAbsent(token.getMinAddress(), i);
                }
            }
        }
        for (Address at : marked) {
            int line = at.equals(function.getEntryPoint()) ? Math.max(0, nameLine) : lineFor(at, lineAt);
            if (line >= 0) {
                List<Mark> here = result.computeIfAbsent(line, k -> new ArrayList<>());
                for (Mark m : index.marksAt(at)) {
                    if (here.stream().noneMatch(h -> h.page().getId().equals(m.page().getId()))) {
                        here.add(m);
                    }
                }
            }
        }
        return result;
    }

    /** An instruction without code of its own (say, one that pushes an
     *  argument) belongs to what comes after it: the call. */
    private static int lineFor(Address at, TreeMap<Address, Integer> lineAt) {
        Map.Entry<Address, Integer> e = lineAt.ceilingEntry(at);
        if (e == null) {
            e = lineAt.floorEntry(at);
        }
        return e == null ? -1 : e.getValue();
    }
}
