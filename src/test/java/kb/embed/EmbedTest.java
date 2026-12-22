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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import kb.embed.Embed.Kind;
import kb.embed.EmbedContent.Span;
import kb.embed.EmbedContent.Style;
import kb.links.LinkCompletion;
import kb.links.LinkRewriter;
import kb.links.LinkRewriter.Retarget;
import kb.model.KbPage;
import kb.model.KbReference;
import kb.model.KbReference.Type;
import kb.storage.KbPageCodec;
import kb.ui.MarkdownRenderer;
import org.junit.Test;

import java.util.List;

/** Embeds as text: which lines are one, and how pages show them. */
public class EmbedTest {

    @Test
    public void onlyALineOfItsOwnIsAnEmbed() {
        assertEquals(new Embed(Kind.DECOMPILE, "main", 0), Embed.parse("![[decompile:main]]"));
        assertEquals(new Embed(Kind.DISASM, "00401000", 40), Embed.parse("  ![[disasm: 00401000 |40]] \r"));
        assertEquals(new Embed(Kind.STRUCT, "/A/B", 0), Embed.parse("![[struct:/A/B|label]]"));
        assertEquals(new Embed(Kind.DECOMPILE, "main", 0), Embed.parse("![[function:main]]"));
        assertEquals(Embed.MAX_LINES, Embed.parse("![[decompile:main|999999]]").limit());
        assertNull(Embed.parse("see ![[decompile:main]]"));
        assertNull(Embed.parse("[[decompile:main]]"));
        assertNull(Embed.parse("![[decompile:]]"));
        assertNull(Embed.parse("![[page:Boot]]"));
        assertNull(Embed.parse("![[disasm:0031100]"));
    }

    @Test
    public void embedsAreLinksToo() {
        assertEquals(Type.FUNCTION, KbReference.typeOf("decompile", "main"));
        assertEquals(Type.DATATYPE, KbReference.typeOf("Struct", "/A"));
        assertEquals(Type.ADDRESS, KbReference.typeOf("disasm", "00401000"));
        assertEquals(Type.ADDRESS, KbReference.typeOf("disasm", "ram:0x40100c"));
        assertEquals(Type.FUNCTION, KbReference.typeOf("disasm", "FUN_00401000"));
        assertEquals(Type.FUNCTION, KbReference.typeOf("disasm", "add"));
        assertNull(KbReference.typeOf("nope", "x"));

        KbPage p = new KbPage("P", null, "me");
        p.setMarkdownBody("![[decompile:main]]\n```\n![[struct:/A]]\n```");
        KbPageCodec.extractReferences(p);
        assertEquals(List.of(Type.FUNCTION, Type.DATATYPE),
                p.getReferences().stream().map(KbReference::getType).toList());
    }

    @Test
    public void embedsFollowRenames() {
        assertEquals("![[decompile:start|40]] ![[disasm:start]] ![[struct:/B]]",
                LinkRewriter.rewrite("![[decompile:main|40]] ![[disasm:main]] ![[struct:/A]]",
                        List.of(Retarget.rename(Type.FUNCTION, "main", "start"),
                                Retarget.rename(Type.DATATYPE, "/A", "/B"))));
    }

    private static EmbedContent show(Embed e) {
        KbReference link = new KbReference(Type.FUNCTION, e.target(), null);
        return switch (e.target()) {
            case "wait" -> EmbedContent.pending(e);
            case "gone" -> EmbedContent.problem(link, "gone", "Not <here>.");
            case "/T" -> new EmbedContent(link, "T", "struct", List.of("Type", "Name", "Comment"),
                    List.of(List.of(new Span("int", Style.TYPE), new Span("a<b", Style.PLAIN),
                            new Span("", Style.COMMENT))), 0, null, false);
            default -> new EmbedContent(link, e.target(), "decompiled", null,
                    List.of(List.of(new Span("if", Style.KEYWORD), new Span(" (a < b)", Style.PLAIN))), 3, null, false);
        };
    }

    private static String render(String md) {
        MarkdownRenderer r = new MarkdownRenderer();
        r.setEmbeds(EmbedTest::show);
        String html = r.render(md);
        return html.substring(html.indexOf("<body>"));
    }

    @Test
    public void shownInPlace() {
        String html = render("Text\n![[decompile:main]]\nmore");
        assertTrue(html, html.contains("<p>Text</p><div class='embed'>"));
        assertTrue(html, html.contains("<a class='kb-function' href='kb://function/main'>main</a>&nbsp; decompiled"));
        assertTrue(html, html.contains("<pre><span class='code-keyword'>if</span> (a &lt; b)\n</pre>"));
        assertTrue(html, html.contains("3 more lines. Add |4 to the embed"));
        assertTrue(render("![[decompile:gone]]").contains("Not &lt;here&gt;."));
        assertTrue(render("![[decompile:wait]]").contains("Reading it"));
        String table = render("![[struct:/T]]");
        assertTrue(table, table.contains("<th>Name</th>"));
        assertFalse("an empty column is left out", table.contains("Comment"));
    }

    @Test
    public void shownInsideACodeBlock() {
        String html = render("```c\nbefore\n![[decompile:main]]\n// ![[decompile:main]]\n```");
        assertTrue(html, html.contains("<pre>before\n<span class='code-keyword'>if</span> (a &lt; b)\n"));
        assertTrue(html, html.contains("\n// ![[decompile:main]]\n</pre>"));
        assertFalse(html, html.contains("class='embed'"));
    }

    @Test
    public void aLinkWhenNotShown() {
        String html = new MarkdownRenderer().render("![[decompile:main|40]] and hey![[page:X]]");
        assertTrue(html, html.contains("<p><a class='kb-function' href='kb://function/main'>main</a> and hey!<a "));
    }

    @Test
    public void completionWritesTheExclamationMark() {
        String text = "[[dec";
        LinkCompletion.Edit e = LinkCompletion.accept(text, LinkCompletion.at(text, 5), "decompile");
        assertEquals("![[decompile:", text.substring(0, e.start()) + e.replacement() + text.substring(e.end()));
        assertEquals(13, e.caretAfter());
        text = "a ![[dec";
        e = LinkCompletion.accept(text, LinkCompletion.at(text, 8), "decompile");
        assertEquals("a ![[decompile:", text.substring(0, e.start()) + e.replacement() + text.substring(e.end()));
        assertEquals(Type.FUNCTION, LinkCompletion.at("![[decompile:ma", 15).type());
    }
}
