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

import ghidra.program.model.address.Address;
import ghidra.program.model.data.DataType;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.FunctionManager;
import ghidra.program.model.listing.Program;
import ghidra.program.model.symbol.Symbol;
import ghidra.program.model.symbol.SymbolType;
import kb.model.KbPage;
import kb.model.KbReference;
import kb.storage.KbTargets;

import java.util.List;

/** Resolves every page's links against the program into a
 *  {@link KnowledgeMap}. */
public final class KnowledgeMapBuilder {

    private KnowledgeMapBuilder() {
    }

    public static KnowledgeMap build(Program program, List<KbPage> pages) {
        KnowledgeMap map = new KnowledgeMap();
        FunctionManager functions = program.getFunctionManager();
        for (KbPage page : pages) {
            for (KbReference ref : page.getReferences()) {
                switch (ref.getType()) {
                    case FUNCTION -> {
                        Function fn = KbTargets.findFunction(program, ref.getTarget());
                        if (fn != null) {
                            map.documentFunction(fn.getEntryPoint(), page);
                        }
                    }
                    case SYMBOL -> {
                        for (Symbol sym : KbTargets.findSymbols(program, ref.getTarget())) {
                            if (sym.getSymbolType() == SymbolType.FUNCTION) {
                                map.documentFunction(sym.getAddress(), page);
                            } else {
                                mention(functions, sym.getAddress(), page, map);
                            }
                        }
                    }
                    case ADDRESS -> {
                        Address addr = KbTargets.parseAddress(program, ref.getTarget());
                        if (addr != null) {
                            mention(functions, addr, page, map);
                        }
                    }
                    case DATATYPE -> {
                        DataType dt = KbTargets.findDataType(program, ref.getTarget());
                        if (dt != null) {
                            map.documentType(dt.getPathName(), page);
                        }
                    }
                    default -> {
                        // Pages and bookmark categories aren't functions or types.
                    }
                }
            }
        }
        return map;
    }

    private static void mention(FunctionManager functions, Address addr, KbPage page, KnowledgeMap map) {
        Function fn = functions.getFunctionContaining(addr);
        if (fn != null) {
            if (fn.getEntryPoint().equals(addr)) {
                map.documentFunction(addr, page); // a link to its entry is a link to the function
            } else {
                map.mentionInFunction(fn.getEntryPoint(), page);
            }
        }
    }
}
