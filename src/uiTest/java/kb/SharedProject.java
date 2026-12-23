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

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import ghidra.framework.client.ClientUtil;
import ghidra.framework.client.RepositoryAdapter;
import ghidra.framework.client.RepositoryServerAdapter;
import ghidra.framework.data.CheckinHandler;
import ghidra.framework.model.DomainFile;
import ghidra.framework.model.Project;
import ghidra.framework.model.ProjectLocator;
import ghidra.framework.project.DefaultProjectManager;
import ghidra.framework.remote.User;
import ghidra.program.model.listing.Program;
import ghidra.util.task.TaskMonitor;
import kb.model.KbPage;
import kb.storage.CurrentUser;

/**
 * One user's project on a shared repository. Also a program of its own: the
 * second user in {@link MergeUiTest}, who changes pages and checks them in from
 * another process.
 */
final class SharedProject implements AutoCloseable {

    static final String REPOSITORY = "KbShared";

    interface Change {
        void in(Program program) throws Exception;
    }

    private static final class Projects extends DefaultProjectManager {
    }

    private final Project project;
    private String name;

    SharedProject(int port, boolean create) throws Exception {
        RepositoryServerAdapter server = ClientUtil.getRepositoryServer("127.0.0.1", port, true);
        if (server == null || !server.isConnected()) {
            throw new IOException("No connection to the server", server == null ? null : server.getLastConnectError());
        }
        RepositoryAdapter repository = create ? server.createRepository(REPOSITORY)
                : server.getRepository(REPOSITORY);
        repository.connect();
        if (create) {
            repository.setUserList(new User[] { new User(CurrentUser.get(), User.ADMIN),
                    new User("bob", User.WRITE) }, false);
        }
        Path folder = Files.createTempDirectory("kb-shared");
        project = new Projects().createProject(new ProjectLocator(folder.toString(), "Shared"), repository, false);
    }

    DomainFile file() {
        return project.getProjectData().getRootFolder().getFile(name);
    }

    void use(String fileName) {
        name = fileName;
    }

    void add(Program program) throws Exception {
        project.getProjectData().getRootFolder().createFile(name, program, TaskMonitor.DUMMY);
    }

    void change(Change change) throws Exception {
        open(program -> {
            change.in(program);
            program.save("pages", TaskMonitor.DUMMY);
        });
    }

    /** Opens it and closes it again without saving. */
    void open(Change change) throws Exception {
        Object consumer = new Object();
        Program program = (Program) file().getDomainObject(consumer, true, false, TaskMonitor.DUMMY);
        try {
            change.in(program);
        } finally {
            program.release(consumer);
        }
    }

    /** Reads what's checked in or, while checked out, this user's copy. */
    void read(Change look) throws Exception {
        Object consumer = new Object();
        Program program = (Program) file().getReadOnlyDomainObject(consumer, DomainFile.DEFAULT_VERSION,
                TaskMonitor.DUMMY);
        try {
            look.in(program);
        } finally {
            program.release(consumer);
        }
    }

    void checkIn(String comment) throws Exception {
        file().checkin(new CheckinHandler() {
            @Override
            public boolean keepCheckedOut() {
                return false;
            }

            @Override
            public String getComment() {
                return comment;
            }

            @Override
            public boolean createKeepFile() {
                return false;
            }
        }, TaskMonitor.DUMMY);
    }

    @Override
    public void close() {
        project.close();
    }

    static KbPage page(PageService pages, String title) {
        return pages.loadAll().stream().filter(p -> p.getTitle().equals(title)).findFirst().orElse(null);
    }

    // -- the server, and the other user

    /** Starts Java with this process's classpath and settings folder. */
    static Process java(File log, Map<String, String> properties, String mainClass, String... args)
            throws IOException {
        // In a file: it's far too long for a Windows command line.
        Path arguments = Files.createTempFile("kb-java", ".args");
        List<String> lines = new ArrayList<>();
        for (String name : List.of("kb.settings", "application.settingsdir", "application.cachedir",
                "application.tempdir", "user.home", "ghidra.disable.loopback.server.authentication")) {
            lines.add("-D" + name + "=" + System.getProperty(name));
        }
        properties.forEach((k, v) -> lines.add("-D" + k + "=" + v));
        lines.add("-cp");
        lines.add(System.getProperty("java.class.path"));
        lines.add(mainClass);
        lines.addAll(List.of(args));
        Files.write(arguments, lines.stream().map(l -> '"' + l.replace("\\", "\\\\") + '"').toList());
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "@" + arguments).redirectErrorStream(true).redirectOutput(log).start();
    }

    /** {@code <port> <file> <page to edit> <new text> <page to add>} */
    public static void main(String[] args) throws Exception {
        ghidra.framework.Application.initializeApplication(new ghidra.GhidraApplicationLayout(),
                new ghidra.framework.HeadlessGhidraApplicationConfiguration());
        try (SharedProject mine = new SharedProject(Integer.parseInt(args[0]), false)) {
            mine.use(args[1]);
            if (!mine.file().checkout(false, TaskMonitor.DUMMY)) {
                throw new IOException("Couldn't check it out");
            }
            mine.change(program -> {
                PageService pages = new PageService(program);
                pages.saveBody(page(pages, args[2]), args[3], CurrentUser.get());
                pages.createPage(args[4], null, CurrentUser.get(), "Added by " + CurrentUser.get());
            });
            mine.checkIn("From " + CurrentUser.get());
            System.out.println("checked in by " + CurrentUser.get());
        } catch (Throwable t) {
            t.printStackTrace(System.out);
            System.exit(1);
        }
        System.exit(0);
    }
}
