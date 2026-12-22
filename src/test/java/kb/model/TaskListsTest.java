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
package kb.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import org.junit.Test;

/** Ticking task items in page markdown. */
public class TaskListsTest {

    @Test
    public void togglesOpenToDoneAndBack() {
        String md = "Todo:\n- [ ] audit parser\n- [x] map memory";
        String once = TaskLists.toggle(md, 1);
        assertEquals("Todo:\n- [x] audit parser\n- [x] map memory", once);
        assertEquals(md, TaskLists.toggle(once, 1));
        assertEquals("Todo:\n- [ ] audit parser\n- [ ] map memory", TaskLists.toggle(md, 2));
    }

    @Test
    public void keepsIndentMarkerAndCarriageReturn() {
        String md = "  * [X] nested\r\n1. [ ] numbered";
        assertEquals("  * [ ] nested\r\n1. [ ] numbered", TaskLists.toggle(md, 0));
        assertEquals("  * [X] nested\r\n1. [x] numbered", TaskLists.toggle(md, 1));
    }

    @Test
    public void nonTaskLinesAndOutOfRangeAreLeftAlone() {
        String md = "- plain item\n- [ ] task";
        assertSame(md, TaskLists.toggle(md, 0));
        assertSame(md, TaskLists.toggle(md, 5));
        assertSame(md, TaskLists.toggle(md, -1));
    }

    @Test
    public void countsTasksOutsideCodeFences() {
        String md = "- [x] a\n- [ ] b\n```\n- [ ] not a task\n```\n> - [X] c\n- plain";
        assertEquals(new TaskLists.Progress(2, 3), TaskLists.count(md));
        assertEquals(1, TaskLists.count(md).open());
        assertEquals(new TaskLists.Progress(0, 0), TaskLists.count(null));
    }

    /** A line that's nearly a task, many quotes deep, must not take forever. */
    @Test(timeout = 5000)
    public void deepQuotesAreQuick() {
        String deep = "> ".repeat(2000);
        assertEquals(new TaskLists.Progress(0, 0), TaskLists.count(deep + "text"));
        assertEquals(new TaskLists.Progress(1, 1), TaskLists.count(deep + "- [x] done"));
        assertEquals(deep + "- [ ] done", TaskLists.toggle(deep + "- [x] done", 0));
    }

    @Test
    public void tasksInsideQuotesAndCallouts() {
        String md = "> [!todo] Next\n> - [ ] diff the builds\n> > * [x] nested";
        assertEquals("> [!todo] Next\n> - [x] diff the builds\n> > * [x] nested", TaskLists.toggle(md, 1));
        assertEquals("> [!todo] Next\n> - [ ] diff the builds\n> > * [ ] nested", TaskLists.toggle(md, 2));
        assertSame(md, TaskLists.toggle(md, 0));
    }
}
