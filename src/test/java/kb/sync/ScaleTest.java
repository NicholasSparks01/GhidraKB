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
package kb.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import kb.dashboard.DashboardStats;
import kb.model.KbPage;
import kb.model.PageLinks;
import kb.model.PageStatus;
import kb.storage.KbPageCodec;
import kb.ui.KbTreeBuilder;
import kb.ui.MarkdownRenderer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;

/**
 * A Knowledge Base of 1,000 linked pages: what the panel does on every
 * refresh (load, tree, dashboard, a page with its backlinks) and a sync
 * pass must stay fast. The limits are loose -- they're there to catch
 * accidentally quadratic code, not to benchmark.
 */
public class ScaleTest {

    private static final int PAGES = 1000;

    private final List<KbPage> pages = new ArrayList<>();
    private Path root;

    @Before
    public void setUp() throws IOException {
        Random rnd = new Random(42);
        String[] tags = { "triage", "crypto", "net", "boot", "fs", "status/in-progress", "status/done" };
        for (int i = 0; i < PAGES; i++) {
            KbPage parent = i < 20 ? null : pages.get(rnd.nextInt(Math.min(i, 200)));
            KbPage p = new KbPage("Page " + i, parent == null ? null : parent.getId(), "me");
            StringBuilder body = new StringBuilder("# Page " + i + "\n\n");
            for (int k = 0; k < 6; k++) {
                int other = rnd.nextInt(PAGES);
                body.append("See [[page:Page ").append(other).append("]] and [[function:FUN_")
                        .append(Integer.toHexString(0x401000 + other * 16)).append("]].\n");
            }
            body.append("\n- [ ] check one\n- [x] check two\n\n| a | b |\n|---|---|\n| 1 | 2 |\n");
            p.setMarkdownBody(body.toString());
            p.setTags(List.of(tags[i % 5], tags[5 + i % 2]));
            p.setLastModifiedAt(1_700_000_000_000L + i * 1000L);
            KbPageCodec.extractReferences(p);
            pages.add(p);
        }
        root = Files.createTempDirectory("kb-scale-test");
    }

    @After
    public void tearDown() throws IOException {
        try (Stream<Path> all = Files.walk(root)) {
            for (Path p : all.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private static long millis(Runnable r) {
        long start = System.nanoTime();
        r.run();
        return (System.nanoTime() - start) / 1_000_000;
    }

    @Test
    public void refreshWorkStaysFast() {
        // Loading: every page is decoded from its stored form.
        List<String> stored = pages.stream().map(KbPageCodec::encode).toList();
        long load = millis(() -> {
            for (String s : stored) {
                KbPage p = new KbPage();
                KbPageCodec.decode(p, s);
                KbPageCodec.extractReferences(p);
            }
        });
        long tree = millis(() -> new KbTreeBuilder().buildTree(pages));
        PageLinks.Index index = new PageLinks.Index(pages);
        long dashboard = millis(() -> DashboardStats.compute(pages, PageStatus.Workflow.parse(null),
                ref -> ref.getType() == kb.model.KbReference.Type.PAGE && index.find(ref.getTarget()) == null));
        long onePage = millis(() -> {
            List<KbPage> from = PageLinks.backlinksTo(pages.get(500), pages);
            new MarkdownRenderer().render(pages.get(500).getMarkdownBody());
            assertFalse(from.isEmpty());
        });
        long everyBacklink = millis(() -> {
            PageLinks.Index ix = new PageLinks.Index(pages);
            for (KbPage p : pages) {
                PageLinks.backlinksTo(p, pages, ix);
            }
        });
        String report = "load " + load + " ms, tree " + tree + " ms, dashboard " + dashboard + " ms, one page "
                + onePage + " ms, all backlinks " + everyBacklink + " ms";
        System.out.println("ScaleTest (" + PAGES + " pages): " + report);
        assertTrue(report, load < 2000);
        assertTrue(report, tree < 2000);
        assertTrue(report, dashboard < 2000);
        assertTrue(report, onePage < 1000);
        assertTrue(report, everyBacklink < 10_000);
    }

    @Test
    public void syncPassesStayFast() throws IOException {
        MarkdownSyncEngineTest.MemoryPages repo = new MarkdownSyncEngineTest.MemoryPages();
        pages.forEach(repo::put);
        MarkdownSyncEngineTest.MemoryState state = new MarkdownSyncEngineTest.MemoryState();
        state.folder = root.toString();
        MarkdownSyncEngineTest.Answers answers = new MarkdownSyncEngineTest.Answers();
        MarkdownSyncEngine engine = new MarkdownSyncEngine(repo, state, Files::deleteIfExists);

        long first = millis(() -> assertTrue(engine.reconcile(answers)));
        long quiet = millis(() -> assertFalse(engine.reconcile(answers)));
        KbPage edited = repo.get(pages.get(700).getId());
        edited.setMarkdownBody("changed");
        repo.put(edited);
        long oneEdit = millis(() -> assertTrue(engine.reconcile(answers)));
        try (Stream<Path> files = Files.walk(root)) {
            assertEquals(PAGES, files.filter(f -> f.toString().endsWith(".md")).count());
        }
        assertTrue(answers.conflicts.isEmpty());
        String report = "first pass " + first + " ms, quiet pass " + quiet + " ms, one edit " + oneEdit + " ms";
        System.out.println("ScaleTest (" + PAGES + " pages): " + report);
        assertTrue(report, first < 60_000);
        assertTrue(report, quiet < 15_000);
        assertTrue(report, oneEdit < 15_000);
    }
}
