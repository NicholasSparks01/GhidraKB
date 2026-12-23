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
package kb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.AfterClass;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

import db.DBHandle;
import ghidra.framework.data.OpenMode;
import ghidra.framework.store.db.PackedDatabase;
import ghidra.program.database.ProgramDB;
import ghidra.util.task.TaskMonitor;
import kb.model.KbPage;
import kb.model.UserTemplates;
import kb.storage.PageHistory.Version;
import kb.subsystem.Subsystem;
import kb.subsystem.SubsystemService;

/**
 * Opens programs that older releases saved (see {@link SampleMaker}): everything
 * in them has to still be there, and stay there once this version has written to
 * them.
 */
@RunWith(Parameterized.class)
public class UpgradeTest {

    @Parameters(name = "{0}")
    public static List<Object[]> samples() {
        File[] files = new File("src/test/resources/samples").listFiles((d, n) -> n.endsWith(".gzf"));
        List<Object[]> result = new ArrayList<>();
        Arrays.stream(files == null ? new File[0] : files).sorted()
                .forEach(f -> result.add(new Object[] { f.getName().replace(".gzf", ""), f }));
        if (result.isEmpty()) {
            throw new IllegalStateException("No samples in src/test/resources/samples");
        }
        return result;
    }

    private static TestProgram ghidra;
    private static final long STARTED = System.currentTimeMillis();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final int minor;
    private final File sample;

    public UpgradeTest(String version, File sample) {
        this.minor = Integer.parseInt(version.split("\\.")[1]) + 1000 * Integer.parseInt(
                version.substring(1).split("\\.")[0]);
        this.sample = sample;
    }

    @BeforeClass
    public static void startGhidra() throws Exception {
        ghidra = new TestProgram(); // for what it sets up
    }

    @AfterClass
    public static void close() {
        ghidra.close();
    }

    @Test
    public void everythingIsStillThere() throws Exception {
        ProgramDB program = open(sample);
        try {
            checkPages(program, SampleMaker.KEYS_BODY);
            assertFalse("only looking doesn't change the program", program.isChanged());
        } finally {
            program.release(this);
        }
    }

    @Test
    public void subsystemsAreStillThere() throws Exception {
        Assume.assumeTrue(minor >= 5);
        ProgramDB program = open(sample);
        try {
            checkSubsystems(program);
        } finally {
            program.release(this);
        }
    }

    @Test
    public void historyIsStillThere() throws Exception {
        Assume.assumeTrue(minor >= 12);
        ProgramDB program = open(sample);
        try {
            List<Version> versions = new PageService(program).history(byTitle(program).get("Keys").getId());
            assertTrue(versions.get(0).isCurrent(byTitle(program).get("Keys")));
            assertTrue(versions.stream().anyMatch(v -> v.author().equals("reviewer")
                    && v.page().getMarkdownBody().equals(SampleMaker.KEYS_DRAFT)));
        } finally {
            program.release(this);
        }
    }

    @Test
    public void itCanBeEditedSavedAndReopened() throws Exception {
        File saved = new File(folder.getRoot(), "saved.gzf");
        ProgramDB program = open(sample);
        try {
            PageService pages = new PageService(program);
            pages.saveBody(byTitle(program).get("Keys"), "Changed now.", "someone");
            KbPage added = pages.createPage("New", byTitle(program).get("Keys").getId(), "someone", "New text.");
            pages.setTags(added, List.of("new"), "someone");
            program.saveToPackedFile(saved, TaskMonitor.DUMMY);
        } finally {
            program.release(this);
        }
        program = open(saved);
        try {
            KbPage added = byTitle(program).get("New");
            assertEquals("New text.", added.getMarkdownBody());
            assertEquals(byTitle(program).get("Keys").getId(), added.getParentId());
            assertTrue("what an older release wrote is in the history of the page", new PageService(program)
                    .history(added.getParentId()).stream()
                    .anyMatch(v -> v.page().getMarkdownBody().equals(SampleMaker.KEYS_BODY)
                            && v.author().equals(SampleMaker.AUTHOR)));
            new PageService(program).deleteAll(List.of(added));
            checkPages(program, "Changed now.");
            if (minor >= 5) {
                checkSubsystems(program);
            }
        } finally {
            program.release(this);
        }
    }

    private void checkPages(ProgramDB program, String keysBody) {
        Map<String, KbPage> pages = byTitle(program);
        assertEquals("[Boot \u2013 loader, Empty, Keys]", pages.keySet().toString());
        KbPage boot = pages.get("Boot \u2013 loader");
        assertEquals(SampleMaker.BOOT_BODY, boot.getMarkdownBody());
        assertEquals(SampleMaker.TAGS, boot.getTags());
        assertEquals(SampleMaker.AUTHOR, boot.getLastModifiedBy());
        assertTrue("it keeps its dates", boot.getCreatedAt() > 0 && boot.getLastModifiedAt() >= boot.getCreatedAt()
                && boot.getLastModifiedAt() < STARTED);
        assertEquals(boot.getId(), pages.get("Keys").getParentId());
        assertEquals(keysBody, pages.get("Keys").getMarkdownBody());
        assertEquals("", pages.get("Empty").getMarkdownBody());

        List<KbPage> templates = UserTemplates.split(new PageService(program).loadAll()).templates();
        if (minor >= 6) {
            KbPage template = templates.stream().filter(p -> p.getTitle().equals("Driver")).findFirst().orElseThrow();
            assertEquals(SampleMaker.TEMPLATE_BODY, template.getMarkdownBody());
        } else {
            assertTrue(templates.isEmpty());
        }
    }

    private void checkSubsystems(ProgramDB program) {
        List<Subsystem> subsystems = new SubsystemService(program).loadAll();
        assertEquals(1, subsystems.size());
        Subsystem network = subsystems.get(0);
        assertEquals("Network", network.name());
        assertEquals("Frames in and out", network.description());
        assertEquals(1, network.members().size());
        assertEquals("uart_send", network.members().get(0).name());
    }

    private static Map<String, KbPage> byTitle(ProgramDB program) {
        Map<String, KbPage> result = new TreeMap<>();
        for (KbPage p : UserTemplates.split(new PageService(program).loadAll()).pages()) {
            result.put(p.getTitle(), p);
        }
        return result;
    }

    /** Opens a copy as Ghidra would when asked to upgrade it. A copy, because
     *  the upgrade is saved to the file, and older Ghidras then can't open it. */
    private ProgramDB open(File file) throws Exception {
        File copy = new File(folder.newFolder(), file.getName());
        Files.copy(file.toPath(), copy.toPath());
        PackedDatabase packed = PackedDatabase.getPackedDatabase(copy, true, TaskMonitor.DUMMY);
        DBHandle handle = packed.openForUpdate(TaskMonitor.DUMMY);
        ProgramDB program = new ProgramDB(handle, OpenMode.UPGRADE, TaskMonitor.DUMMY, this);
        if (program.isChanged()) { // by Ghidra's own upgrade
            program.save("upgraded", TaskMonitor.DUMMY);
        }
        return program;
    }
}
