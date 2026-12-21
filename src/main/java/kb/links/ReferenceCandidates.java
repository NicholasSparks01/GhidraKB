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
package kb.links;

import ghidra.app.decompiler.ClangFuncNameToken;
import ghidra.app.decompiler.ClangToken;
import ghidra.app.decompiler.ClangVariableToken;
import ghidra.app.decompiler.component.DecompilerUtils;
import ghidra.program.model.address.Address;
import ghidra.program.model.data.Array;
import ghidra.program.model.data.BuiltInDataType;
import ghidra.program.model.data.DataType;
import ghidra.program.model.data.Pointer;
import ghidra.program.model.listing.Data;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Program;
import ghidra.program.model.pcode.HighCodeSymbol;
import ghidra.program.model.pcode.HighSymbol;
import ghidra.program.model.pcode.HighVariable;
import ghidra.program.model.symbol.Symbol;
import ghidra.program.model.symbol.SymbolType;
import ghidra.program.util.FunctionLocation;
import ghidra.program.util.LabelFieldLocation;
import ghidra.program.util.OperandFieldLocation;
import ghidra.program.util.ProgramLocation;
import kb.model.KbReference;
import kb.storage.KbTargets;

import java.util.ArrayList;
import java.util.List;

/**
 * What a right-click in the Listing or Decompiler could link to: the
 * function, symbol and data type the cursor is on (or that the operand
 * under it refers to), and the address itself. Feeds the "Knowledge Base"
 * popup menu, one item per kind.
 *
 * Every candidate is a link that resolves back to the same thing through
 * {@link KbTargets} -- e.g. a function whose name is shared by another
 * function is linked by entry address (with its name as the label), and a
 * default "DAT_..." label isn't offered as a symbol, since adding a real
 * label replaces it and would break the link.
 */
public final class ReferenceCandidates {

    private ReferenceCandidates() {
    }

    /**
     * @param token the Decompiler token under the cursor, or null for the
     *        Listing (or when the Decompiler has none)
     * @return at most one link per type, in the order FUNCTION, SYMBOL,
     *         DATATYPE, ADDRESS; empty if the location has no address
     */
    public static List<KbReference> forLocation(Program program, ProgramLocation loc, ClangToken token) {
        List<KbReference> result = new ArrayList<>();
        if (program == null || loc == null || loc.getAddress() == null) {
            return result;
        }
        Address addr = loc.getAddress();
        Function function = null;
        Symbol symbol = null;
        DataType dataType = null;

        if (token != null) {
            if (token instanceof ClangFuncNameToken nameToken) {
                function = DecompilerUtils.getFunction(program, nameToken);
            }
            if (token instanceof ClangVariableToken varToken) {
                symbol = globalSymbolOf(varToken.getHighVariable());
            }
            dataType = safeDataType(token);
        } else {
            if (loc instanceof FunctionLocation fnLoc) {
                function = program.getFunctionManager().getFunctionAt(fnLoc.getFunctionAddress());
            } else if (loc instanceof LabelFieldLocation labelLoc) {
                symbol = labelLoc.getSymbol();
            } else if (loc instanceof OperandFieldLocation opLoc && opLoc.getRefAddress() != null) {
                // An operand that refers somewhere: link to what it refers to.
                Address ref = opLoc.getRefAddress();
                function = program.getFunctionManager().getFunctionAt(ref);
                if (function == null) {
                    symbol = program.getSymbolTable().getPrimarySymbol(ref);
                    Data data = program.getListing().getDataAt(ref);
                    dataType = data == null ? null : data.getDataType();
                }
            }
            if (symbol == null && function == null) {
                symbol = program.getSymbolTable().getPrimarySymbol(addr);
            }
            if (dataType == null) {
                dataType = innermostDataTypeAt(program, loc.getByteAddress() != null ? loc.getByteAddress() : addr);
            }
        }

        // A symbol that names a function is a function link.
        if (symbol != null && symbol.getSymbolType() == SymbolType.FUNCTION) {
            if (function == null) {
                function = program.getFunctionManager().getFunctionAt(symbol.getAddress());
            }
            symbol = null;
        }
        if (function == null) {
            function = program.getFunctionManager().getFunctionContaining(addr);
        }

        if (function != null) {
            result.add(functionLink(program, function));
        }
        KbReference symbolLink = symbolLink(program, symbol);
        if (symbolLink != null) {
            result.add(symbolLink);
        }
        KbReference typeLink = dataTypeLink(program, dataType);
        if (typeLink != null) {
            result.add(typeLink);
        }
        result.add(new KbReference(KbReference.Type.ADDRESS, addr.toString(), null));
        return result;
    }

    /** Text for a popup menu item offering this link. */
    public static String menuLabel(KbReference ref) {
        String what = ref.getLabel() != null ? ref.getLabel() : shortTarget(ref);
        return switch (ref.getType()) {
            case FUNCTION -> "Link to Function " + what;
            case SYMBOL -> "Link to Symbol " + what;
            case DATATYPE -> "Link to Data Type " + what;
            case ADDRESS -> "Link to Address " + what;
            case BOOKMARK -> "Link to Bookmark Category " + what;
            case PAGE -> "Link to Page " + what;
        };
    }

    private static String shortTarget(KbReference ref) {
        String t = ref.getTarget();
        if (ref.getType() == KbReference.Type.DATATYPE) {
            int slash = t.lastIndexOf('/');
            return slash >= 0 ? t.substring(slash + 1) : t;
        }
        return t;
    }

    /** A link that finds this very function: by name, or by address if
     *  another shares its name. */
    public static KbReference functionLink(Program program, Function fn) {
        String name = fn.getName();
        if (KbTargets.findFunction(program, name) == fn) {
            return new KbReference(KbReference.Type.FUNCTION, name, null);
        }
        // Name is shared (overloads, namespaces) -- link by entry address.
        return new KbReference(KbReference.Type.FUNCTION, fn.getEntryPoint().toString(), name);
    }

    private static KbReference symbolLink(Program program, Symbol sym) {
        if (sym == null || sym.isDynamic() || sym.isExternal()) {
            return null;
        }
        if (!KbTargets.findSymbols(program, sym.getName()).contains(sym)) {
            return null; // not reachable by name (e.g. a label local to a function)
        }
        return new KbReference(KbReference.Type.SYMBOL, sym.getName(), null);
    }

    /** Pointers and arrays link to what they point at / hold; built-in
     *  types (int, undefined4...) aren't worth a link. */
    private static KbReference dataTypeLink(Program program, DataType dt) {
        int guard = 0;
        while (dt != null && guard++ < 16) {
            if (dt instanceof Pointer p) {
                dt = p.getDataType();
            } else if (dt instanceof Array a) {
                dt = a.getDataType();
            } else {
                break;
            }
        }
        if (dt == null || dt instanceof BuiltInDataType || dt == DataType.DEFAULT) {
            return null;
        }
        String path = dt.getPathName();
        if (KbTargets.findDataType(program, path) == null) {
            return null;
        }
        return new KbReference(KbReference.Type.DATATYPE, path, null);
    }

    private static DataType innermostDataTypeAt(Program program, Address addr) {
        Data outer = program.getListing().getDataContaining(addr);
        if (outer == null) {
            return null;
        }
        Data d = outer.getPrimitiveAt((int) addr.subtract(outer.getAddress()));
        // The primitive is usually a built-in field type; walk out to the
        // first user-defined type (e.g. the struct the field belongs to).
        for (; d != null; d = d.getParent()) {
            DataType dt = d.getDataType();
            if (dataTypeLink(program, dt) != null) {
                return dt;
            }
        }
        return outer.getDataType();
    }

    private static Symbol globalSymbolOf(HighVariable hv) {
        if (hv == null) {
            return null;
        }
        HighSymbol hs = hv.getSymbol();
        return hs instanceof HighCodeSymbol code ? code.getCodeSymbol() : null;
    }

    private static DataType safeDataType(ClangToken token) {
        try {
            return DecompilerUtils.getDataType(token);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
