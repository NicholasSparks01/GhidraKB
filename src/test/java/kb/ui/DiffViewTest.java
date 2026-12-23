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

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DiffViewTest {

    /** Nothing in a text may go unnoticed by whoever accepts it. */
    @Test
    public void whatCannotBeSeenIsSpelledOut() {
        assertEquals("plain \u00e9 \u4e2d \ud83d\ude00\n\tend", DiffView.visible("plain \u00e9 \u4e2d \ud83d\ude00\n\tend"));
        assertEquals("a[U+200B]b[U+202E]c[U+0000][U+E0041][U+FEFF]",
                DiffView.visible("a\u200bb\u202ec\0" + Character.toString(0xE0041) + "\ufeff"));
        String html = DiffView.lines("same", "same\n  x\u200b<b>", true);
        assertTrue(html, html.contains("<div class='add'>+ &nbsp; x[U+200B]&lt;b&gt;</div>"));
        assertTrue(DiffView.field("Tags", "a", "b\u202e").contains("b[U+202E]"));
    }

    @Test
    public void unchangedLinesAreFolded() {
        String same = "1\n2\n3\n4\n5\n6\n7\n8\n";
        String html = DiffView.lines(same + "old", same + "new", true);
        assertTrue(html, html.contains("5 unchanged lines"));
        assertFalse(DiffView.lines(same + "old", same + "new", false).contains("unchanged"));
    }
}
