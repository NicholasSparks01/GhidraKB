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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import kb.links.LinkCompletion.Candidate;
import kb.links.LinkCompletion.Context;
import kb.links.LinkCompletion.Edit;
import kb.model.KbReference.Type;
import org.junit.Test;

import java.util.List;

/** What [[ completion offers at the caret, and the edit accepting one makes. */
public class LinkCompletionTest {

    /** Text with '^' marking the caret. */
    private static Context at(String textWithCaret) {
        int caret = textWithCaret.indexOf('^');
        return LinkCompletion.at(textWithCaret.replace("^", ""), caret);
    }

    private static String apply(String textWithCaret, String insert) {
        int caret = textWithCaret.indexOf('^');
        String text = textWithCaret.replace("^", "");
        Edit e = LinkCompletion.accept(text, LinkCompletion.at(text, caret), insert);
        String out = text.substring(0, e.start()) + e.replacement() + text.substring(e.end());
        return out.substring(0, e.caretAfter()) + "^" + out.substring(e.caretAfter());
    }

    @Test
    public void justTypedBracketsCompletesTheType() {
        Context c = at("see [[^");
        assertNull(c.type());
        assertEquals("", c.query());
    }

    @Test
    public void partialTypeIsTheQuery() {
        Context c = at("see [[fun^");
        assertNull(c.type());
        assertEquals("fun", c.query());
    }

    @Test
    public void afterTheColonCompletesTheTarget() {
        Context c = at("see [[function:par^");
        assertEquals(Type.FUNCTION, c.type());
        assertEquals("par", c.query());
    }

    @Test
    public void noCompletionOutsideAnOpenLink() {
        assertNull(at("plain text^"));
        assertNull(at("[[function:main]] then^"));
        assertNull(at("[[function:main|lab^"));
        assertNull(at("[[\nnext line^"));
        assertNull(at("[[nonsense:x^"));
        assertNull(at("[[two words^"));
    }

    @Test
    public void acceptingATypeAddsColonAndContinues() {
        String text = "[[fun";
        Edit e = LinkCompletion.accept(text, LinkCompletion.at(text, 5), "FUNCTION");
        assertTrue(e.continueCompleting());
        assertEquals("[[function:^", apply("[[fun^", "FUNCTION"));
    }

    @Test
    public void acceptingATargetClosesTheLink() {
        assertEquals("see [[function:parse_header]]^ now", apply("see [[function:par^ now", "parse_header"));
    }

    @Test
    public void acceptingInsideAnExistingLinkReplacesTheWholeTarget() {
        assertEquals("[[function:parse_header]]^ x", apply("[[function:pa^rse_old]] x", "parse_header"));
        assertEquals("[[function:parse_header^|label]]", apply("[[function:pa^rse|label]]", "parse_header"));
    }

    @Test
    public void acceptingTargetLeavesNoCompletionBehind() {
        String text = "[[symbol:g";
        Edit e = LinkCompletion.accept(text, LinkCompletion.at(text, text.length()), "g_table");
        assertFalse(e.continueCompleting());
        String out = text.substring(0, e.start()) + e.replacement() + text.substring(e.end());
        assertNull(LinkCompletion.at(out, e.caretAfter()));
    }

    @Test
    public void rankingPutsExactThenPrefixThenWordStartThenContains() {
        List<Candidate> all = List.of(
                c("reparse"), c("parse_header"), c("do_parse"), c("Parse"), c("doParseAll"), c("unrelated"));
        List<String> keys = LinkCompletion.rank(all, "parse", 10).stream().map(Candidate::key).toList();
        assertEquals(List.of("Parse", "parse_header", "do_parse", "doParseAll", "reparse"), keys);
    }

    @Test
    public void rankingRespectsLimitAndDropsDuplicateInserts() {
        List<Candidate> all = List.of(c("a1"), c("a2"), c("a3"), new Candidate("a1 again", "a1", ""));
        assertEquals(2, LinkCompletion.rank(all, "a", 2).size());
        assertEquals(3, LinkCompletion.rank(all, "a", 10).size());
    }

    @Test
    public void emptyQueryKeepsEverythingShortestFirst() {
        List<Candidate> all = List.of(c("ccc"), c("a"), c("bb"));
        assertEquals(List.of("a", "bb", "ccc"),
                LinkCompletion.rank(all, "", 10).stream().map(Candidate::key).toList());
    }

    private static Candidate c(String key) {
        return new Candidate(key, key, "");
    }
}
