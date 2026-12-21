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
}
