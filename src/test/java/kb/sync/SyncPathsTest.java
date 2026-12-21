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

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Which files the sync engine treats as Knowledge Base pages. A hidden
 * folder leaking in here is how a note deleted in Obsidian (moved into
 * .trash/ with its id intact) used to come back as a live page.
 */
public class SyncPathsTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Path write(Path root, String relative) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "---\nid: some-id\n---\nbody");
        return file;
    }

    private Set<String> relativeNames(Path root, List<Path> files) {
        Set<String> names = new TreeSet<>();
        for (Path f : files) {
            names.add(root.relativize(f).toString().replace('\\', '/'));
        }
        return names;
    }

    @Test
    public void skipsObsidianTrashAndOtherDotFolders() throws IOException {
        Path root = tmp.newFolder("vault").toPath();
        write(root, "Networking.md");
        write(root, "Networking/TCP.md");
        write(root, ".trash/Deleted page.md");
        write(root, ".trash/sub/Deleted child.md");
        write(root, ".obsidian/templates/Template.md");
        write(root, ".git/notes.md");
        write(root, "Networking/.hidden/Nope.md");

        assertEquals(Set.of("Networking.md", "Networking/TCP.md"),
                relativeNames(root, SyncPaths.findMarkdownFiles(root)));
    }

    @Test
    public void skipsHiddenFilesAndNonMarkdown() throws IOException {
        Path root = tmp.newFolder("vault").toPath();
        write(root, "Page.md");
        write(root, ".Hidden.md");
        write(root, "image.png");
        write(root, "notes.txt");

        assertEquals(Set.of("Page.md"), relativeNames(root, SyncPaths.findMarkdownFiles(root)));
    }

    @Test
    public void syncRootInsideADotFolderStillWorks() throws IOException {
        Path root = tmp.newFolder(".config", "vault").toPath();
        write(root, "Page.md");
        write(root, ".trash/Gone.md");

        assertEquals(Set.of("Page.md"), relativeNames(root, SyncPaths.findMarkdownFiles(root)));
    }

    @Test
    public void isHiddenIsRelativeToRoot() {
        Path root = Path.of("base", ".dotted", "vault");
        assertFalse(SyncPaths.isHidden(root, root));
        assertFalse(SyncPaths.isHidden(root, root.resolve("Networking")));
        assertTrue(SyncPaths.isHidden(root, root.resolve(".trash")));
        assertTrue(SyncPaths.isHidden(root, root.resolve("a/.obsidian/b")));
    }
}
