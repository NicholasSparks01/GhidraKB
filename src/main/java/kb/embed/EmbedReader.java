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
package kb.embed;

import ghidra.app.decompiler.ClangFuncNameToken;
import ghidra.app.decompiler.ClangLine;
import ghidra.app.decompiler.ClangToken;
import ghidra.app.decompiler.DecompInterface;
import ghidra.app.decompiler.DecompileOptions;
import ghidra.app.decompiler.DecompileResults;
import ghidra.app.decompiler.component.DecompilerUtils;
import ghidra.program.model.address.Address;
import ghidra.program.model.data.Composite;
import ghidra.program.model.data.DataType;
import ghidra.program.model.data.DataTypeComponent;
import ghidra.program.model.data.Enum;
import ghidra.program.model.data.FunctionDefinition;
import ghidra.program.model.data.Structure;
import ghidra.program.model.data.TypeDef;
import ghidra.program.model.listing.CodeUnit;
import ghidra.program.model.listing.CodeUnitFormat;
import ghidra.program.model.listing.CommentType;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Instruction;
import ghidra.program.model.listing.Program;
import ghidra.program.model.symbol.Symbol;
import ghidra.util.task.TaskMonitor;
import kb.embed.EmbedContent.Span;
import kb.embed.EmbedContent.Style;
import kb.links.ReferenceCandidates;
import kb.model.KbReference;
import kb.storage.KbTargets;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Reads what embeds show from a program. One reader keeps one decompiler
 * process going; use it from one thread, and close it when done.
 */
public final class EmbedReader implements AutoCloseable {

    /** Lines shown unless the embed says otherwise. */
    private static final int USUAL_LINES = 200;
    /** Instructions shown from an address, likewise. */
    private static final int USUAL_FROM_ADDRESS = 16;
    private static final int TIMEOUT_SECONDS = 30;

    private final Program program;
    private DecompileOptions options;
    private DecompInterface decompiler;

    public EmbedReader(Program program, DecompileOptions options) {
        this.program = program;
        this.options = options;
    }

    /** Uses these options from the next embed on. */
    public void setOptions(DecompileOptions newOptions) {
        options = newOptions;
        if (decompiler != null) {
            decompiler.setOptions(newOptions);
        }
    }

    public EmbedContent read(Embed embed, TaskMonitor monitor) {
        return switch (embed.kind()) {
            case DECOMPILE -> decompile(embed, monitor);
            case DISASM -> disassemble(embed);
            case STRUCT -> dataType(embed);
        };
    }

    @Override
    public void close() {
        if (decompiler != null) {
            decompiler.dispose();
            decompiler = null;
        }
    }

    private static KbReference linkOf(Embed embed) {
        return new KbReference(KbReference.typeOf(embed.kind().tag(), embed.target()), embed.target(), null);
    }

    // ----------------------------------------------------------------
    // decompile
    // ----------------------------------------------------------------

    private EmbedContent decompile(Embed embed, TaskMonitor monitor) {
        Function function = KbTargets.findFunction(program, embed.target());
        if (function == null) {
            return EmbedContent.problem(linkOf(embed), embed.target(), "There's no function with this name or address.");
        }
        KbReference link = ReferenceCandidates.functionLink(program, function);
        if (function.isExternal()) {
            return EmbedContent.problem(link, function.getName(), "It's an external function: there's no code to show.");
        }
        if (decompiler == null) {
            decompiler = new DecompInterface();
            decompiler.setOptions(options);
            decompiler.toggleSyntaxTree(true); // says which function a call is to
            if (!decompiler.openProgram(program)) {
                String message = decompiler.getLastMessage();
                close();
                return EmbedContent.problem(link, function.getName(), "The decompiler couldn't start. " + tidy(message));
            }
        }
        DecompileResults results = decompiler.decompileFunction(function, TIMEOUT_SECONDS, monitor);
        if (results == null || results.getCCodeMarkup() == null) {
            return EmbedContent.problem(link, function.getName(), "It couldn't be decompiled. "
                    + tidy(results == null ? null : results.getErrorMessage()));
        }
        List<List<Span>> lines = new ArrayList<>();
        for (ClangLine line : DecompilerUtils.toLines(results.getCCodeMarkup())) {
            List<Span> spans = spans(line);
            if (!spans.isEmpty() || !lines.isEmpty()) { // no blank lines at the top
                lines.add(spans);
            }
        }
        while (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        return cut(link, function.getName(), "decompiled, at " + function.getEntryPoint(), null, lines,
                embed.limit() > 0 ? embed.limit() : USUAL_LINES);
    }

    private List<Span> spans(ClangLine line) {
        List<Span> spans = new ArrayList<>();
        StringBuilder text = new StringBuilder(line.getIndentString());
        Style style = Style.PLAIN;
        for (ClangToken token : line.getAllTokens()) {
            String t = token.getText();
            if (t == null || t.isEmpty()) {
                continue;
            }
            Style next = t.isBlank() ? style : styleOf(token);
            Function called = token instanceof ClangFuncNameToken name ? DecompilerUtils.getFunction(program, name)
                    : null;
            if (next != style || called != null) {
                if (text.length() > 0) {
                    spans.add(new Span(text.toString(), style));
                    text.setLength(0);
                }
                style = next;
            }
            if (called != null && !called.isExternal()) {
                spans.add(new Span(t, Style.FUNCTION, ReferenceCandidates.functionLink(program, called)));
            } else {
                text.append(t);
            }
        }
        if (!text.toString().isBlank()) {
            spans.add(new Span(text.toString(), style));
        }
        return spans;
    }

    private static Style styleOf(ClangToken token) {
        return switch (token.getSyntaxType()) {
            case ClangToken.KEYWORD_COLOR -> Style.KEYWORD;
            case ClangToken.COMMENT_COLOR -> Style.COMMENT;
            case ClangToken.TYPE_COLOR -> Style.TYPE;
            case ClangToken.FUNCTION_COLOR -> Style.FUNCTION;
            case ClangToken.CONST_COLOR -> Style.CONSTANT;
            case ClangToken.GLOBAL_COLOR -> Style.GLOBAL;
            default -> Style.PLAIN;
        };
    }

    private static String tidy(String message) {
        return message == null ? "" : message.strip().replaceAll("\\s+", " ");
    }

    // ----------------------------------------------------------------
    // disasm
    // ----------------------------------------------------------------

    private EmbedContent disassemble(Embed embed) {
        KbReference link = linkOf(embed);
        if (link.getType() != KbReference.Type.ADDRESS) {
            Function function = KbTargets.findFunction(program, embed.target());
            if (function != null && !function.isExternal()) {
                return listing(ReferenceCandidates.functionLink(program, function), function.getName(),
                        "disassembly, at " + function.getEntryPoint(),
                        program.getListing().getInstructions(function.getBody(), true), function,
                        embed.limit() > 0 ? embed.limit() : USUAL_LINES, true);
            }
        }
        Address at = KbTargets.parseAddress(program, embed.target());
        if (at == null || !program.getMemory().contains(at)) {
            List<Symbol> symbols = KbTargets.findSymbols(program, embed.target());
            at = symbols.isEmpty() ? null : symbols.get(0).getAddress();
        }
        if (at == null || !program.getMemory().contains(at)) {
            return EmbedContent.problem(link, embed.target(),
                    "There's no function with this name, and it isn't an address in this program.");
        }
        CodeUnit first = program.getListing().getCodeUnitContaining(at);
        Function in = program.getFunctionManager().getFunctionContaining(at);
        return listing(new KbReference(KbReference.Type.ADDRESS, at.toString(), null), at.toString(),
                in == null ? "disassembly" : "disassembly, in " + in.getName(),
                program.getListing().getCodeUnits(first == null ? at : first.getMinAddress(), true), in,
                embed.limit() > 0 ? embed.limit() : USUAL_FROM_ADDRESS, false);
    }

    /** @param whole all the units belong to it, so say how many were left
     *         out (from an address on, there's always more) */
    private EmbedContent listing(KbReference link, String title, String detail,
            Iterator<? extends CodeUnit> units, Function in, int limit, boolean whole) {
        List<List<Span>> lines = new ArrayList<>();
        int shown = 0;
        int more = 0;
        while (units.hasNext()) {
            CodeUnit cu = units.next();
            if (shown >= limit) {
                if (!whole) {
                    break;
                }
                more++;
                continue;
            }
            shown++;
            Symbol label = program.getSymbolTable().getPrimarySymbol(cu.getMinAddress());
            if (label != null) {
                lines.add(List.of(new Span(label.getName() + ":", Style.GLOBAL)));
            }
            List<Span> line = new ArrayList<>();
            line.add(new Span("  " + cu.getMinAddress() + "  ", Style.ADDRESS));
            String text = CodeUnitFormat.DEFAULT.getRepresentationString(cu);
            int space = text.indexOf(' ');
            if (cu instanceof Instruction && space > 0) {
                line.add(new Span(String.format("%-7s", text.substring(0, space)), Style.KEYWORD));
                line.add(new Span(text.substring(space), Style.PLAIN));
            } else {
                line.add(new Span(text, cu instanceof Instruction ? Style.KEYWORD : Style.PLAIN));
            }
            String comment = cu.getComment(CommentType.EOL);
            if (comment != null && !comment.isBlank()) {
                line.add(new Span("  ; " + comment.strip().replaceAll("\\s*\\n\\s*", " "), Style.COMMENT));
            }
            lines.add(line);
        }
        if (lines.isEmpty()) {
            return EmbedContent.problem(link, title, "Nothing is disassembled here.");
        }
        return new EmbedContent(link, title, detail, null, lines, more, null, false);
    }

    // ----------------------------------------------------------------
    // struct
    // ----------------------------------------------------------------

    private EmbedContent dataType(Embed embed) {
        String path = embed.target().startsWith("/") ? embed.target() : "/" + embed.target();
        DataType dt = KbTargets.findDataType(program, path);
        KbReference link = new KbReference(KbReference.Type.DATATYPE, path, null);
        if (dt == null) {
            return EmbedContent.problem(link, embed.target(), "There's no data type at this path.");
        }
        int limit = embed.limit() > 0 ? embed.limit() : USUAL_LINES;
        String name = dt.getName();
        DataType base = dt instanceof TypeDef t ? t.getBaseDataType() : dt;
        String alias = base == dt ? "" : "another name for " + base.getName() + ", ";
        if (base instanceof Composite composite) {
            List<List<Span>> rows = new ArrayList<>();
            boolean offsets = base instanceof Structure;
            for (DataTypeComponent c : composite.getDefinedComponents()) {
                List<Span> row = new ArrayList<>();
                if (offsets) {
                    row.add(new Span("0x" + Integer.toHexString(c.getOffset()), Style.ADDRESS));
                }
                row.add(new Span(c.getDataType().getDisplayName(), Style.TYPE));
                String field = c.getFieldName() != null ? c.getFieldName() : c.getDefaultFieldName();
                row.add(new Span(field == null ? "" : field, Style.PLAIN));
                row.add(new Span(String.valueOf(c.getLength()), Style.CONSTANT));
                String comment = c.getComment();
                row.add(new Span(comment == null ? "" : comment.strip().replaceAll("\\s*\\n\\s*", " "), Style.COMMENT));
                rows.add(row);
            }
            String detail = alias + (offsets ? "struct" : "union") + ", " + bytes(composite.isZeroLength() ? 0
                    : base.getLength());
            return cut(link, name, detail, offsets ? List.of("Offset", "Type", "Name", "Size", "Comment")
                    : List.of("Type", "Name", "Size", "Comment"), rows, limit);
        }
        if (base instanceof Enum values) {
            List<List<Span>> rows = new ArrayList<>();
            for (String value : values.getNames()) {
                String comment = values.getComment(value);
                rows.add(List.of(new Span(value, Style.PLAIN),
                        new Span("0x" + Long.toHexString(values.getValue(value)), Style.CONSTANT),
                        new Span(comment == null ? "" : comment.strip(), Style.COMMENT)));
            }
            return cut(link, name, alias + "enum, " + bytes(base.getLength()),
                    List.of("Name", "Value", "Comment"), rows, limit);
        }
        String text = base instanceof FunctionDefinition f ? f.getPrototypeString(true) : base.getDisplayName();
        return cut(link, name, alias + (base instanceof FunctionDefinition ? "function signature"
                : bytes(base.getLength())), null, List.of(List.of(new Span(text, Style.TYPE))), limit);
    }

    private static String bytes(int n) {
        return n == 1 ? "1 byte" : n + " bytes";
    }

    private static EmbedContent cut(KbReference link, String title, String detail, List<String> columns,
            List<List<Span>> rows, int limit) {
        int shown = Math.min(limit, rows.size());
        return new EmbedContent(link, title, detail, columns, List.copyOf(rows.subList(0, shown)),
                rows.size() - shown, null, false);
    }
}
