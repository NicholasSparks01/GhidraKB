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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import kb.model.PageStatus.Status;
import kb.model.PageStatus.Workflow;
import org.junit.Test;

import java.util.List;

/** Page statuses kept as status/ tags, and the configurable workflow. */
public class PageStatusTest {

    @Test
    public void slugs() {
        assertEquals("in-progress", PageStatus.slug("  In   Progress "));
        assertEquals("wont-fix", PageStatus.slug("Won't fix"));
    }

    @Test
    public void statusLivesInATag() {
        List<String> tags = List.of("crypto", "Status/In-Progress");
        assertEquals("in-progress", PageStatus.of(tags));
        assertEquals(List.of("crypto"), PageStatus.withoutStatus(tags));
        assertEquals(List.of("crypto", "status/done"), PageStatus.withStatus(tags, "done"));
        assertEquals(List.of("crypto"), PageStatus.withStatus(tags, null));
        assertNull(PageStatus.of(List.of("crypto", "status/")));
        assertFalse(PageStatus.isStatusTag("statusquo"));
    }

    @Test
    public void defaultWorkflowFinishesWithItsLastStatus() {
        List<Status> s = Workflow.parse(Workflow.DEFAULT).statuses();
        assertEquals(4, s.size());
        assertEquals("Not started", s.get(0).name());
        assertTrue(Float.isNaN(s.get(0).hue()));
        assertTrue(s.get(3).done());
        assertFalse(s.get(2).done());
    }

    @Test
    public void starsMarkFinishedStatuses() {
        List<Status> s = Workflow.parse("Triage, Reversing, Done*, Won't fix *").statuses();
        assertEquals(List.of(false, false, true, true), s.stream().map(Status::done).toList());
        assertEquals("Won't fix", s.get(3).name());
        assertEquals("wont-fix", s.get(3).slug());
    }

    @Test
    public void blankOrDuplicateEntriesAreDropped() {
        assertEquals(4, Workflow.parse(" , ").statuses().size());
        assertEquals(2, Workflow.parse("Open, open, ,Closed").statuses().size());
    }

    @Test
    public void unknownSlugsStillGetAName() {
        Status s = Workflow.parse("Open, Closed").find("needs-review");
        assertEquals("Needs review", s.name());
        assertFalse(s.done());
        assertNull(Workflow.parse("Open").find(null));
    }
}
