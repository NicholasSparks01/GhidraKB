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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import ghidra.app.decompiler.DecompileOptions;
import ghidra.program.model.data.EnumDataType;
import ghidra.program.model.data.IntegerDataType;
import ghidra.program.model.data.StructureDataType;
import ghidra.program.model.listing.CommentType;
import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.SourceType;
import ghidra.util.task.TaskMonitor;
import kb.TestProgram;
import kb.embed.EmbedContent.Style;
import kb.model.KbReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;

/** Reading what embeds show from a real program. */
public class EmbedReaderTest {

    private TestProgram t;
    private Function code;
    private EmbedReader reader;

    @Before
    public void open() throws Exception {
        t = new TestProgram();
        code = t.withCode();
        reader = new EmbedReader(t.program, new DecompileOptions());
    }

    @After
    public void close() {
        reader.close();
        t.close();
    }

    private EmbedContent read(String line) {
        Embed e = Embed.parse(line);
        assertNotNull(line, e);
        return reader.read(e, TaskMonitor.DUMMY);
    }

    @Test
    public void decompiles() throws Exception {
        EmbedContent c = read("![[decompile:add_five]]");
        assertNull(c.problem(), c.problem());
        String text = String.join("\n", c.textLines());
        assertTrue(text, text.contains("add_five("));
        assertTrue(text, text.contains("+ 5"));
        assertTrue(text, text.contains("log_msg("));
        assertTrue(!c.textLines().get(0).isBlank());
        // Calls link to what they call.
        assertTrue(c.rows().stream().flatMap(List::stream).anyMatch(s -> s.link() != null
                && s.link().getType() == KbReference.Type.FUNCTION && s.link().getTarget().equals("log_msg")));

        // A second read sees changes, in the same decompiler.
        t.change(() -> code.setName("bump", SourceType.USER_DEFINED));
        assertTrue(String.join("\n", read("![[decompile:bump]]").textLines()).contains("bump("));
        assertNotNull(read("![[decompile:add_five]]").problem());
        assertEquals("bump", read("![[decompile:00403000]]").title());
    }

    @Test
    public void linesAreLimited() {
        EmbedContent all = read("![[decompile:add_five]]");
        EmbedContent some = read("![[decompile:add_five|2]]");
        assertEquals(2, some.rows().size());
        assertEquals(all.rows().size() - 2, some.more());
    }

    @Test
    public void disassembles() throws Exception {
        t.change(() -> t.program.getListing().setComment(t.builder.addr("0x403003"), CommentType.EOL, "bump it"));
        EmbedContent c = read("![[disasm:add_five]]");
        assertNull(c.problem(), c.problem());
        assertEquals("add_five:", c.textLines().get(0));
        assertTrue(c.textLines().get(1), c.textLines().get(1).matches("  00403000  PUSH\\s+EBP"));
        assertTrue(c.textLines().toString(), c.textLines().stream().anyMatch(l -> l.contains("ADD")
                && l.endsWith("; bump it")));
        assertTrue(c.textLines().stream().anyMatch(l -> l.contains("CALL") && l.contains("log_msg")));

        EmbedContent from = read("![[disasm:00403003|2]]");
        assertEquals(2, from.rows().size());
        assertTrue(from.textLines().get(0).contains("ADD"));
        assertTrue(from.detail(), from.detail().contains("in add_five"));
        // Into the middle of an instruction: from that instruction.
        assertEquals(from.textLines(), read("![[disasm:0x403004|2]]").textLines());
        assertNotNull(read("![[disasm:00999999]]").problem());
        assertNotNull(read("![[disasm:nowhere]]").problem());
        assertNull(read("![[disasm:g_config]]").problem());
    }

    @Test
    public void showsFields() throws Exception {
        t.change(() -> {
            StructureDataType s = new StructureDataType("Packet", 0);
            s.add(IntegerDataType.dataType, "length", "in bytes");
            s.add(t.type("/Version"), "version", null);
            t.program.getDataTypeManager().addDataType(s, null);
            EnumDataType e = new EnumDataType("Mode", 1);
            e.add("OFF", 0);
            e.add("ON", 16);
            t.program.getDataTypeManager().addDataType(e, null);
        });
        EmbedContent c = read("![[struct:/Packet]]");
        assertEquals("struct, 8 bytes", c.detail());
        assertEquals(List.of("Offset", "Type", "Name", "Size", "Comment"), c.columns());
        assertEquals(List.of("0x0  int      length   4  in bytes", "0x4  Version  version  4"), c.textLines());
        assertEquals(c.textLines(), read("![[struct:Packet]]").textLines());
        assertEquals(List.of("OFF  0x0", "ON   0x10"), read("![[struct:/Mode]]").textLines());
        assertEquals(1, read("![[struct:/Mode|1]]").more());
        assertNotNull(read("![[struct:/Nope]]").problem());
        assertEquals(Style.TYPE, c.rows().get(0).get(1).style());
    }
}
