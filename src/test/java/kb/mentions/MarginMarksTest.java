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

import ghidra.app.decompiler.ClangLine;
import ghidra.app.decompiler.DecompInterface;
import ghidra.app.decompiler.component.DecompilerUtils;
import ghidra.program.model.listing.Function;
import ghidra.util.task.TaskMonitor;
import kb.TestProgram;
import kb.mentions.MentionIndex.Mark;
import kb.model.KbPage;
import kb.storage.KbPageCodec;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Where margin icons go, for links resolved in a real program. */
public class MarginMarksTest {

    private TestProgram t;
    private Function code;

    @Before
    public void open() throws Exception {
        t = new TestProgram();
        code = t.withCode();
    }

    @After
    public void close() {
        t.close();
    }

    private static KbPage page(String title, String body) {
        KbPage p = new KbPage(title, null, "me");
        p.setMarkdownBody(body);
        KbPageCodec.extractReferences(p);
        return p;
    }

    private static List<String> titles(List<Mark> marks) {
        return marks.stream().map(m -> m.page().getTitle()).toList();
    }

    @Test
    public void functionsAreMarkedAtTheirStartOnly() {
        MentionIndex index = MentionIndexBuilder.build(t.program, List.of(
                page("Fn", "[[function:add_five]]"),
                page("Embed", "![[decompile:add_five]]"),
                page("Mid", "[[address:00403004]]"), // inside the ADD at 00403003
                page("Gone", "[[function:nope]] [[address:zzz]] [[page:Fn]]"),
                page("Marks", "[[bookmark:Analysis]]"),
                page("Data", "[[symbol:g_config]] [[datatype:/FwHeader]]")));
        assertEquals(3, index.markedAddresses().getNumAddresses());
        assertEquals(List.of("Embed", "Fn"), titles(index.marksAt(code.getEntryPoint())));
        assertTrue(index.marksAt(code.getEntryPoint()).get(0).function());
        assertEquals(List.of("Mid"), titles(index.marksAt(t.builder.addr("0x403003"))));
    }

    @Test
    public void linesOfCode() {
        DecompInterface decompiler = new DecompInterface();
        try {
            decompiler.openProgram(t.program);
            List<ClangLine> lines = DecompilerUtils.toLines(
                    decompiler.decompileFunction(code, 30, TaskMonitor.DUMMY).getCCodeMarkup());
            MentionIndex index = MentionIndexBuilder.build(t.program, List.of(
                    page("Fn", "[[function:add_five]] [[address:00403000]]"),
                    page("Add", "[[address:00403003]]"),
                    page("Call", "[[address:0040300a]]"),
                    page("Elsewhere", "[[function:log_msg]]")));
            Map<Integer, List<Mark>> marks = CodeLineMarks.of(code, lines, index);
            List<String> shown = new ArrayList<>();
            marks.forEach((line, m) -> shown.add(lines.get(line).toString().replaceAll("^\\d+: ?|\\s", "") + " " + titles(m)));
            assertEquals(shown.toString(), 3, marks.size());
            assertTrue(shown.toString(), shown.get(0).contains("add_five(") && shown.get(0).endsWith("[Fn]"));
            assertTrue(shown.toString(), shown.get(1).contains("+5") && shown.get(1).endsWith("[Add]"));
            assertTrue(shown.toString(), shown.get(2).contains("log_msg(") && shown.get(2).endsWith("[Call]"));
            assertTrue(CodeLineMarks.of(code, List.of(), index).isEmpty());
        } finally {
            decompiler.dispose();
        }
    }
}
