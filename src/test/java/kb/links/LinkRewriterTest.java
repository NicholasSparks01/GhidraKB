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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import kb.links.LinkRewriter.Retarget;
import kb.model.KbReference.Type;
import org.junit.Test;

import java.util.List;

/** Rewriting link targets when what they point at is renamed. */
public class LinkRewriterTest {

    @Test
    public void renamesMatchingLinksAndKeepsLabelsAndText() {
        String md = "Calls [[function:FUN_00401000]] then [[function:FUN_00401000|the parser]].";
        assertEquals("Calls [[function:parse_header]] then [[function:parse_header|the parser]].",
                LinkRewriter.rewrite(md, List.of(Retarget.rename(Type.FUNCTION, "FUN_00401000", "parse_header"))));
    }

    @Test
    public void onlyTouchesLinksOfTheRetargetedType() {
        String md = "[[symbol:main]] [[function:main]] [[page:main]]";
        assertEquals("[[symbol:main]] [[function:entry]] [[page:main]]",
                LinkRewriter.rewrite(md, List.of(Retarget.rename(Type.FUNCTION, "main", "entry"))));
    }

    @Test
    public void typeTagCaseAsTypedIsKept() {
        assertEquals("[[Function:b]]",
                LinkRewriter.rewrite("[[Function:a]]", List.of(Retarget.rename(Type.FUNCTION, "a", "b"))));
    }

    @Test
    public void exactMatchOnlyIgnoringSurroundingSpaces() {
        String md = "[[function:mainloop]] [[function: main ]]";
        assertEquals("[[function:mainloop]] [[function:entry]]",
                LinkRewriter.rewrite(md, List.of(Retarget.rename(Type.FUNCTION, "main", "entry"))));
    }

    @Test
    public void unchangedMarkdownIsReturnedAsIs() {
        String md = "nothing to see [[address:00401000]]";
        assertSame(md, LinkRewriter.rewrite(md, List.of(Retarget.rename(Type.FUNCTION, "x", "y"))));
    }

    @Test
    public void categoryMoveRewritesEveryTypeUnderIt() {
        String md = "[[datatype:/net/hdr_t]] [[datatype:/net/tcp/seg_t|seg]] [[datatype:/network/x]]";
        assertEquals("[[datatype:/proto/hdr_t]] [[datatype:/proto/tcp/seg_t|seg]] [[datatype:/network/x]]",
                LinkRewriter.rewrite(md, List.of(Retarget.movePathPrefix("/net", "/proto"))));
    }

    @Test
    public void retargetsChainInOrder() {
        // A type renamed, then its category moved, in one batch of events.
        String md = "[[datatype:/net/hdr]]";
        assertEquals("[[datatype:/proto/hdr_t]]", LinkRewriter.rewrite(md, List.of(
                Retarget.rename(Type.DATATYPE, "/net/hdr", "/net/hdr_t"),
                Retarget.movePathPrefix("/net", "/proto"))));
    }

    @Test
    public void unsafeNewTargetLeavesTheLinkAlone() {
        String md = "[[symbol:a]]";
        assertSame(md, LinkRewriter.rewrite(md, List.of(Retarget.rename(Type.SYMBOL, "a", "b|c"))));
        assertSame(md, LinkRewriter.rewrite(md, List.of(Retarget.rename(Type.SYMBOL, "a", "b]]"))));
    }

    @Test
    public void unknownLinkTypesAreSkipped() {
        String md = "[[bogus:a]] [[symbol:a]]";
        assertEquals("[[bogus:a]] [[symbol:b]]",
                LinkRewriter.rewrite(md, List.of(Retarget.rename(Type.SYMBOL, "a", "b"))));
    }
}
