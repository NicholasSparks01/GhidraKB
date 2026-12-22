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
package kb.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import kb.model.KbReference;
import org.junit.Test;

/**
 * Rendering tests for the minimal markdown-to-HTML converter. The security
 * one (HTML escaping) matters most: page bodies are attacker-influenced in a
 * shared KB, and they render in a Swing HTML pane.
 */
public class MarkdownRendererTest {

    private final MarkdownRenderer renderer = new MarkdownRenderer();

    /** Nothing in a page may hold up Ghidra or fail to be drawn: lines that
     *  are nearly something, at length, and with little stack to spare. */
    @Test
    public void oddLinesAreQuick() throws Exception {
        Throwable[] failed = new Throwable[1];
        String[] current = new String[1];
        Thread t = new Thread(null, () -> {
            for (String odd : new String[] { "> ", ">", "> - ", "> > [!note] ", " ", "\t", "- ", "* ", "*", "**a", "~~",
                    "`", "[", "[[", "![[", "[a](", "| ", "|-", "| - ", ":-", "#", "1. ", "&", "<", "- [", "> [!",
                    "https://a." }) {
                current[0] = odd;
                String line = odd.repeat(2000);
                renderer.render(line);
                renderer.render(line + "x");
                renderer.render((line + "x\n").repeat(3));
                renderer.render("| a | b |\n" + line + "x\n| c | d |");
            }
            current[0] = null;
        }, "odd lines", 256 * 1024);
        t.setUncaughtExceptionHandler((thread, e) -> failed[0] = e);
        t.setDaemon(true);
        t.start();
        t.join(20_000);
        if (failed[0] != null) {
            throw new AssertionError("With \"" + current[0] + "\": " + failed[0], failed[0]);
        }
        assertFalse("Too slow with \"" + current[0] + "\"", t.isAlive());
    }

    @Test
    public void deepQuotesStillShowTheirText() {
        String html = renderer.render("> ".repeat(500) + "at the bottom");
        assertTrue(html.contains("at the bottom"));
        assertFalse("no stray marks", html.contains("&gt;"));
        assertEquals(3, renderer.render("> > > three").split("<blockquote>", -1).length - 1);
    }

    @Test
    public void headingsBecomeHeadingTags() {
        String html = renderer.render("# Title\n## Sub");
        assertTrue(html.contains("<h1>Title</h1>"));
        assertTrue(html.contains("<h2>Sub</h2>"));
    }

    @Test
    public void kbLinkBecomesAnchorWithKbScheme() {
        String html = renderer.render("see [[address:00401000|entry]] here");
        assertTrue(html.contains("href='kb://address/00401000'"));
        assertTrue(html.contains(">entry</a>"));
    }

    @Test
    public void kbLinkWithoutLabelShowsItsTarget() {
        String html = renderer.render("[[function:main]]");
        assertTrue(html.contains("href='kb://function/main'"));
        assertTrue(html.contains(">main</a>"));
    }

    @Test
    public void rawHtmlInBodyIsEscaped() {
        String html = renderer.render("a <script>alert(1)</script> b");
        assertFalse("script tag must not pass through unescaped",
                html.contains("<script>alert(1)</script>"));
        assertTrue(html.contains("&lt;script&gt;"));
    }

    @Test
    public void boldAndItalicAndInlineCode() {
        String html = renderer.render("**b** *i* `c`");
        assertTrue(html.contains("<b>b</b>"));
        assertTrue(html.contains("<i>i</i>"));
        assertTrue(html.contains("<code"));
        assertTrue(html.contains(">c</code>"));
    }

    @Test
    public void fencedCodeBlockIsPreformatted() {
        String html = renderer.render("```\nint x = 1;\n```");
        assertTrue(html.contains("<pre>"));
        assertTrue(html.contains("int x = 1;"));
    }

    @Test
    public void emptyBodyShowsPlaceholder() {
        String html = renderer.render("");
        assertTrue(html.contains("class='empty-page'"));
        assertTrue(html.contains("This page is empty"));
    }

    @Test
    public void brokenLinksGetTheirOwnClass() {
        String html = renderer.render("[[function:gone]] and [[function:main]]", null,
                ref -> ref.getType() == KbReference.Type.FUNCTION && ref.getTarget().equals("gone"));
        assertTrue(html.contains("class='kb-link-broken' href='kb://function/gone'"));
        assertTrue(html.contains("class='kb-function' href='kb://function/main'"));
    }

    @Test
    public void unknownLinkTypeIsAlwaysBroken() {
        String html = renderer.render("[[nonsense:x]]");
        assertTrue(html.contains("class='kb-link-broken'"));
    }

    @Test
    public void brokenCheckSeesTheUnescapedTarget() {
        String html = renderer.render("[[symbol:a&b<c>]]", null,
                ref -> !ref.getTarget().equals("a&b<c>"));
        assertTrue(html.contains("class='kb-symbol' href='kb://symbol/a%26b%3Cc%3E'"));
    }

    @Test
    public void targetIsUrlEncodedSoItRoundTripsThroughTheClickHandler() {
        String html = renderer.render("[[page:C++ notes 100%]]");
        assertTrue(html.contains("href='kb://page/C%2B%2B%20notes%20100%25'"));
    }

    private String body(String md) {
        String html = renderer.render(md);
        return html.substring(html.indexOf("<div class='container'>") + 23, html.lastIndexOf("</div>"));
    }

    @Test
    public void allSixHeadingLevels() {
        String html = body("#### Four\n##### Five\n###### Six ##");
        assertTrue(html.contains("<h4>Four</h4><h5>Five</h5><h6>Six</h6>"));
    }

    @Test
    public void nestedListsFollowIndentation() {
        assertEquals("<ul><li>a<ul><li>b<ol><li>c</li></ol></li></ul></li><li>d</li></ul>",
                body("- a\n  - b\n    1. c\n- d"));
    }

    @Test
    public void numberedListKeepsItsStartNumber() {
        assertEquals("<ol start='3'><li>x</li><li>y</li></ol>", body("3. x\n4. y"));
    }

    @Test
    public void switchingListKindAtTheSameLevelStartsANewList() {
        assertEquals("<ul><li>a</li></ul><ol><li>b</li></ol>", body("- a\n1. b"));
    }

    @Test
    public void taskItemsLinkTheirSourceLine() {
        String html = body("Todo\n\n- [ ] audit\n- [x] map");
        assertTrue(html.contains("href='kb-task://2'>\u2610</a> audit"));
        assertTrue(html.contains("href='kb-task://3'>\u2611</a> <span class='task-done'>map</span>"));
    }

    @Test
    public void webLinksOnlyForWebAndMailSchemes() {
        String html = body("[docs](https://ghidra-sre.org/x?a=1&b=2) and [bad](javascript:alert(1))");
        assertTrue(html.contains("<a class='web' href='https://ghidra-sre.org/x?a=1&amp;b=2'>docs</a>"));
        assertFalse(html.contains("javascript:alert(1)'"));
        assertTrue(html.contains("[bad](javascript:alert(1))"));
    }

    @Test
    public void strikethrough() {
        assertTrue(body("~~old~~ new").contains("<strike>old</strike> new"));
    }

    @Test
    public void codeSpansAreLiteral() {
        String html = body("`**not bold** [[function:x]]` but **bold**");
        assertTrue(html.contains("<code>**not bold** [[function:x]]</code> but <b>bold</b>"));
    }

    @Test
    public void tablesWithAlignmentAndLinksInCells() {
        String html = body("| Name | Size |\n|:-|--:|\n| [[datatype:/a/hdr|hdr]] | 0x40 |\n| x \\| y | 8 |");
        assertTrue(html.contains("<table cellspacing='0' cellpadding='5'><tr><th>Name</th><th align='right'>Size</th></tr>"));
        assertTrue(html.contains(">hdr</a></td><td align='right'>0x40</td>"));
        assertTrue(html.contains("<td>x | y</td>"));
    }

    @Test
    public void consecutiveQuoteLinesJoin() {
        assertEquals("<blockquote><p>one<br>two</p></blockquote>", body("> one\n> two"));
    }

    @Test
    public void unclosedCodeFenceIsClosed() {
        assertEquals("<pre>x\n</pre>", body("```\nx"));
    }

    @Test
    public void pipeLineAboveARuleIsNotATable() {
        assertEquals("<p>a | b</p><hr>", body("a | b\n---"));
    }

    @Test
    public void calloutWithTitleAndMarkdownBody() {
        String html = body("> [!warning] Unchecked length\n> Copies **len** bytes:\n> - from `src`");
        assertTrue(html, html.startsWith("<div class='callout-warning'><div class='callout-title-warning'>"));
        assertTrue(html.contains("&nbsp; Unchecked length</div><p>Copies <b>len</b> bytes:</p><ul><li>from <code>src</code></li></ul></div>"));
    }

    @Test
    public void calloutAliasesDefaultTitlesAndUnknownKinds() {
        assertTrue(body("> [!TLDR]").contains("<div class='callout-abstract'>"));
        assertTrue(body("> [!faq]- Folded").contains("&nbsp; Folded</div>"));
        assertTrue(body("> [!tip]").contains("&nbsp; Tip</div>"));
        String unknown = body("> [!hypothesis]\n> text");
        assertTrue(unknown.contains("<div class='callout-note'>"));
        assertTrue(unknown.contains("&nbsp; Hypothesis</div>"));
    }

    @Test
    public void tasksInsideCalloutsNameTheirPageLine() {
        String html = body("intro\n\n> [!todo] Next\n> - [ ] diff the builds");
        assertTrue(html, html.contains("href='kb-task://3'"));
    }

    @Test
    public void nestedQuotes() {
        assertEquals("<blockquote><p>a</p><blockquote><p>b</p></blockquote></blockquote>", body("> a\n>\n> > b"));
    }

    @Test
    public void mermaidBlocksBecomeImagesOrErrors() {
        String html = body("before\n```mermaid\ngraph TD\nA-->B\n```\nafter");
        assertTrue(html, html.contains("<p class='diagram'><img src='file:"));
        assertTrue(html.contains("<p>after</p>"));
        String bad = body("```mermaid\npie\n```");
        assertTrue(bad.contains("callout-failure"));
        assertTrue(bad.contains("<pre>pie\n</pre>"));
        renderer.setMermaidEnabled(false);
        assertTrue(body("```mermaid\ngraph TD\nA-->B\n```").startsWith("<pre>graph TD"));
    }
}
