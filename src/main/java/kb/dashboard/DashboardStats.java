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

import kb.model.KbPage;
import kb.model.KbReference;
import kb.model.PageStatus;
import kb.model.PageStatus.Status;
import kb.model.TaskLists;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The dashboard's figures that come from the pages alone (no program
 * lookups beyond the broken-link check): statuses, tags, tasks, recent
 * edits and broken links.
 */
public record DashboardStats(
        int pageCount,
        int linkCount,
        List<StatusCount> statuses,
        int withoutStatus,
        int finished,
        List<TagCount> tags,
        TaskLists.Progress tasks,
        List<PageTasks> openTaskPages,
        List<KbPage> recent,
        List<PageBroken> brokenPages) {

    /** Pages with one status. */
    public record StatusCount(Status status, int pages) {
    }

    /** Pages with one tag, and how many of them have a finished status. */
    public record TagCount(String tag, int pages, int finished) {
    }

    public record PageTasks(KbPage page, TaskLists.Progress tasks) {
    }

    public record PageBroken(KbPage page, int broken) {
    }

    public static final int RECENT = 8;
    public static final int LIST_LIMIT = 8;

    public int brokenLinkCount() {
        return brokenPages.stream().mapToInt(PageBroken::broken).sum();
    }

    public static DashboardStats compute(List<KbPage> pages, PageStatus.Workflow workflow,
            Predicate<KbReference> isBroken) {
        Map<String, Integer> statusCounts = new LinkedHashMap<>();
        for (Status s : workflow.statuses()) {
            statusCounts.put(s.slug(), 0);
        }
        Map<String, int[]> tagCounts = new LinkedHashMap<>();
        int links = 0;
        int withoutStatus = 0;
        int finished = 0;
        TaskLists.Progress allTasks = new TaskLists.Progress(0, 0);
        List<PageTasks> open = new ArrayList<>();
        List<PageBroken> broken = new ArrayList<>();

        for (KbPage page : pages) {
            links += page.getReferences().size();
            Status status = workflow.find(PageStatus.of(page.getTags()));
            boolean done = status != null && status.done();
            if (status == null) {
                withoutStatus++;
            } else {
                statusCounts.merge(status.slug(), 1, Integer::sum);
            }
            if (done) {
                finished++;
            }
            for (String tag : PageStatus.withoutStatus(page.getTags())) {
                int[] c = tagCounts.computeIfAbsent(tag.trim(), t -> new int[2]);
                c[0]++;
                if (done) {
                    c[1]++;
                }
            }
            TaskLists.Progress tasks = TaskLists.count(page.getMarkdownBody());
            allTasks = allTasks.plus(tasks);
            if (tasks.open() > 0) {
                open.add(new PageTasks(page, tasks));
            }
            int b = 0;
            for (KbReference ref : page.getReferences()) {
                if (isBroken != null && isBroken.test(ref)) {
                    b++;
                }
            }
            if (b > 0) {
                broken.add(new PageBroken(page, b));
            }
        }

        List<StatusCount> statuses = new ArrayList<>();
        statusCounts.forEach((slug, n) -> statuses.add(new StatusCount(workflow.find(slug), n)));

        List<TagCount> tags = new ArrayList<>();
        tagCounts.forEach((tag, c) -> tags.add(new TagCount(tag, c[0], c[1])));
        tags.sort(Comparator.comparingInt(TagCount::pages).reversed()
                .thenComparing(t -> t.tag().toLowerCase()));

        open.sort(Comparator.comparingInt((PageTasks p) -> p.tasks().open()).reversed()
                .thenComparing(p -> p.page().getTitle().toLowerCase()));
        broken.sort(Comparator.comparingInt(PageBroken::broken).reversed());
        List<KbPage> recent = pages.stream()
                .sorted(Comparator.comparingLong(KbPage::getLastModifiedAt).reversed())
                .limit(RECENT).toList();

        return new DashboardStats(pages.size(), links, List.copyOf(statuses), withoutStatus, finished,
                List.copyOf(tags), allTasks, limit(open), recent, limit(broken));
    }

    private static <T> List<T> limit(List<T> list) {
        return List.copyOf(list.subList(0, Math.min(list.size(), LIST_LIMIT)));
    }
}
