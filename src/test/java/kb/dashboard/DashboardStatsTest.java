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
package kb.dashboard;

import static org.junit.Assert.assertEquals;

import kb.model.KbPage;
import kb.model.KbReference;
import kb.model.PageStatus;
import kb.model.TaskLists;
import kb.storage.KbPageCodec;
import org.junit.Test;

import java.util.List;

/** The dashboard's page-only figures. */
public class DashboardStatsTest {

    private static final PageStatus.Workflow WORKFLOW = PageStatus.Workflow.parse("Open, Reversing, Done");

    private static KbPage page(String title, long modified, String body, String... tags) {
        KbPage p = new KbPage(title, null, "me");
        p.setMarkdownBody(body);
        p.setTags(List.of(tags));
        p.setLastModifiedAt(modified);
        KbPageCodec.extractReferences(p);
        return p;
    }

    private final List<KbPage> pages = List.of(
            page("Parser", 30, "[[function:parse]] [[function:gone]]\n- [ ] a\n- [x] b", "crypto", "status/reversing"),
            page("Keys", 20, "- [x] done", "crypto", "status/done"),
            page("Boot", 10, "[[address:1000]]", "boot", "status/wontfix"),
            page("Notes", 40, "", "boot", "crypto"));

    private final DashboardStats stats = DashboardStats.compute(pages, WORKFLOW,
            ref -> ref.getTarget().equals("gone"));

    @Test
    public void counts() {
        assertEquals(4, stats.pageCount());
        assertEquals(3, stats.linkCount());
        assertEquals(1, stats.brokenLinkCount());
        assertEquals("Parser", stats.brokenPages().get(0).page().getTitle());
    }

    @Test
    public void statusesInWorkflowOrderThenUnknownOnes() {
        assertEquals(List.of("open", "reversing", "done", "wontfix"),
                stats.statuses().stream().map(s -> s.status().slug()).toList());
        assertEquals(List.of(0, 1, 1, 1), stats.statuses().stream().map(DashboardStats.StatusCount::pages).toList());
        assertEquals(1, stats.withoutStatus());
        assertEquals(1, stats.finished());
    }

    @Test
    public void tagsByCountWithFinishedPages() {
        assertEquals(List.of(new DashboardStats.TagCount("crypto", 3, 1), new DashboardStats.TagCount("boot", 2, 0)),
                stats.tags());
    }

    @Test
    public void tasksAndRecentEdits() {
        assertEquals(new TaskLists.Progress(2, 3), stats.tasks());
        assertEquals(1, stats.openTaskPages().size());
        assertEquals(List.of("Notes", "Parser", "Keys", "Boot"),
                stats.recent().stream().map(KbPage::getTitle).toList());
    }

    @Test
    public void emptyKnowledgeBase() {
        DashboardStats empty = DashboardStats.compute(List.of(), WORKFLOW, (KbReference r) -> false);
        assertEquals(0, empty.pageCount());
        assertEquals(3, empty.statuses().size());
        assertEquals(new TaskLists.Progress(0, 0), empty.tasks());
    }
}
