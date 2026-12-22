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

import java.awt.Component;
import java.awt.Container;
import java.awt.Dialog;
import java.awt.Window;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

import javax.swing.AbstractButton;
import javax.swing.SwingUtilities;

import docking.ActionContext;
import docking.ComponentProvider;
import docking.DefaultActionContext;
import docking.action.DockingActionIf;
import ghidra.GhidraApplicationLayout;
import ghidra.app.services.ProgramManager;
import ghidra.framework.Application;
import ghidra.framework.GhidraApplicationConfiguration;
import ghidra.framework.main.FrontEndTool;
import ghidra.framework.model.DomainFile;
import ghidra.framework.model.Project;
import ghidra.framework.model.ProjectLocator;
import ghidra.framework.plugintool.PluginTool;
import ghidra.framework.project.DefaultProjectManager;
import ghidra.program.model.listing.Program;
import ghidra.util.ErrorDisplay;
import ghidra.util.ErrorLogger;
import ghidra.util.Msg;
import ghidra.util.task.TaskMonitor;

/**
 * Ghidra as a person runs it, for the interface tests: a project, a CodeBrowser
 * with its usual plugins, and the Knowledge Base plugin added to it. Runs in a
 * settings folder of its own (see the uiTest task), never the user's.
 *
 * Anything Ghidra would show an error dialog for is kept in {@link #errors}
 * instead, and fails the test it happened in.
 */
final class GhidraSession {

    interface Work {
        void run() throws Exception;
    }

    interface DialogWork {
        void run(Window dialog) throws Exception;
    }

    private static final class Projects extends DefaultProjectManager {
    }

    private static final int PATIENCE_MS = Integer.getInteger("kb.patience", 30) * 1000;

    private static GhidraSession session;
    private static boolean started;

    private static String holding = "";

    final List<String> errors = new CopyOnWriteArrayList<>();
    final Project project;
    final FrontEndTool front;
    final PluginTool tool;

    /** The one session of this JVM: Ghidra can only be started once. */
    static synchronized GhidraSession get() throws Exception {
        if (session == null) {
            org.junit.Assume.assumeFalse("Ghidra didn't start; see the first failure", started);
            started = true;
            session = new GhidraSession();
        }
        return session;
    }

    private GhidraSession() throws Exception {
        startApplication(errors);
        Path folder = Files.createTempDirectory("kb-project");
        Object[] made = new Object[3];
        ui(() -> {
            Projects projects = new Projects();
            FrontEndTool f = new FrontEndTool(projects);
            Project p = projects.createProject(new ProjectLocator(folder.toString(), "KbTest"), null, false);
            f.setActiveProject(p);
            f.setVisible(true);
            PluginTool t = p.getToolManager().getActiveWorkspace()
                    .runTool(p.getLocalToolChest().getToolTemplate("CodeBrowser"));
            t.addPlugins(List.of(KnowledgeBasePlugin.class.getName()));
            made[0] = p;
            made[1] = f;
            made[2] = t;
        });
        project = (Project) made[0];
        front = (FrontEndTool) made[1];
        tool = (PluginTool) made[2];
        noErrors();
    }

    /** Starts Ghidra with windows, without its splash screen and agreement. */
    static void startApplication(List<String> errors) throws Exception {
        String settings = System.getProperty("kb.settings");
        if (settings == null) {
            throw new IllegalStateException("Run with the uiTest task: it keeps these tests out of your settings");
        }
        GhidraApplicationConfiguration configuration = new GhidraApplicationConfiguration();
        configuration.setShowSplashScreen(false);
        Application.initializeApplication(new GhidraApplicationLayout(), configuration);
        File used = Application.getUserSettingsDirectory().getCanonicalFile();
        if (!used.toPath().startsWith(new File(settings).getCanonicalFile().toPath())) {
            throw new IllegalStateException("Ghidra took the settings in " + used);
        }
        ErrorDisplay display = new ErrorDisplay() {
            @Override
            public void displayErrorMessage(ErrorLogger logger, Object originator, Component parent, String title,
                    Object message, Throwable t) {
                error(title + ": " + message, t);
            }

            @Override
            public void displayWarningMessage(ErrorLogger logger, Object originator, Component parent, String title,
                    Object message, Throwable t) {
                error("(warning) " + title + ": " + message, t);
            }

            @Override
            public void displayInfoMessage(ErrorLogger logger, Object originator, Component parent, String title,
                    Object message) {
                System.out.println("[info] " + title + ": " + message);
            }

            private void error(String text, Throwable t) {
                if (isGhidrasOwn(t)) {
                    System.out.println("[Ghidra's own] " + text + " -- " + t);
                    return;
                }
                errors.add(text + (t == null ? "" : " -- " + t));
                System.out.println("[error] " + text);
                if (t != null) {
                    t.printStackTrace(System.out);
                }
            }
        };
        Msg.setErrorDisplay(display);
        Thread.setDefaultUncaughtExceptionHandler((thread, t) -> display.displayErrorMessage(null, thread, null,
                "Uncaught in " + thread.getName(), String.valueOf(t.getMessage()), t));
    }

    /** Ghidra's Decompiler still wants to show where the cursor went when the
     *  program is closed right after, and finds no program; it recovers. */
    private static boolean isGhidrasOwn(Throwable t) {
        return t instanceof NullPointerException && t.getStackTrace().length > 0
                && t.getStackTrace()[0].getClassName().endsWith(".DecompilerController");
    }

    void noErrors() {
        if (!errors.isEmpty()) {
            String all = String.join("\n", errors);
            errors.clear();
            throw new AssertionError("Ghidra reported:\n" + all);
        }
    }

    // -- programs

    DomainFile store(Program program, String name) throws Exception {
        DomainFile file = project.getProjectData().getRootFolder().getFile(name);
        if (file != null) {
            file.delete();
        }
        return project.getProjectData().getRootFolder().createFile(name, program, TaskMonitor.DUMMY);
    }

    Program open(DomainFile file) throws Exception {
        Program[] opened = new Program[1];
        ui(() -> opened[0] = programs().openProgram(file));
        until("the panel shows " + file.getName(), () -> pages().program() == opened[0]);
        return opened[0];
    }

    /** Closes a program without saving it, and waits until nothing holds on
     *  to it: anything of ours that did would keep it from being deleted. */
    void discard(Program program) throws Exception {
        DomainFile file = program.getDomainFile();
        ui(() -> programs().closeProgram(program, true));
        until("nothing uses " + file.getName() + " any more", () -> {
            holding = file.getConsumers().isEmpty() ? "" : "Used by " + file.getConsumers();
            return holding.isEmpty();
        });
    }

    ProgramManager programs() {
        return tool.getService(ProgramManager.class);
    }

    // -- the panel

    KnowledgeBasePlugin plugin() {
        return (KnowledgeBasePlugin) tool.getManagedPlugins().stream()
                .filter(p -> p instanceof KnowledgeBasePlugin).findFirst().orElse(null);
    }

    KnowledgeBaseProvider panel() throws Exception {
        return (KnowledgeBaseProvider) field(plugin(), "provider");
    }

    PageController pages() throws Exception {
        return (PageController) field(panel(), "pageController");
    }

    EditorController editor() throws Exception {
        return (EditorController) field(panel(), "editorController");
    }

    TreeController tree() throws Exception {
        return (TreeController) field(panel(), "treeController");
    }

    /** One of Knowledge Base's own actions, by name. */
    DockingActionIf action(String name) {
        return tool.getAllActions().stream()
                .filter(a -> a.getName().equals(name) && a.getOwner().equals("KB"))
                .findFirst().orElseThrow(() -> new AssertionError("No action \"" + name + "\""));
    }

    /** Runs a toolbar or menu action of the panel, as clicking it would. */
    void run(String name) throws Exception {
        ui(() -> perform(name));
    }

    private void perform(String name) throws Exception {
        DockingActionIf action = action(name);
        ActionContext context = panel().getActionContext(null);
        if (context == null) {
            context = new DefaultActionContext(panel());
        }
        if (!action.isEnabledForContext(context)) {
            throw new AssertionError(name + " is disabled");
        }
        if (action instanceof docking.action.ToggleDockingActionIf toggle) {
            toggle.setSelected(!toggle.isSelected());
        }
        action.actionPerformed(context);
    }

    ComponentProvider window(String title) {
        return tool.getComponentProvider(title);
    }

    // -- dialogs

    /** Runs an action that opens a dialog, and answers it. */
    void dialog(String actionName, String title, DialogWork answer) throws Exception {
        answer(() -> perform(actionName), title, answer);
    }

    /** Starts something that opens a dialog, answers it, and waits for the
     *  thing to finish. */
    static void answer(Work open, String title, DialogWork answer) throws Exception {
        boolean[] done = new boolean[1];
        Throwable[] failed = new Throwable[1];
        SwingUtilities.invokeLater(() -> {
            try {
                open.run();
            } catch (Throwable t) {
                failed[0] = t;
            } finally {
                done[0] = true;
            }
        });
        until("a dialog \"" + title + "\"", () -> done[0] || dialogTitled(title) != null);
        if (failed[0] == null) {
            answer(title, answer);
            until("done after " + title, () -> done[0]);
        }
        if (failed[0] != null) {
            throw new AssertionError(failed[0]);
        }
    }

    /** Answers a dialog that's about to open. */
    static void answer(String title, DialogWork answer) throws Exception {
        Window[] dialog = new Window[1];
        until("a dialog \"" + title + "\"", () -> (dialog[0] = dialogTitled(title)) != null);
        ui(() -> answer.run(dialog[0]));
        until(title + " closes", () -> !dialog[0].isShowing() || dialogTitled(title) != dialog[0]);
    }

    private static Window dialogTitled(String title) {
        for (Window w : Window.getWindows()) {
            if (w instanceof Dialog d && d.isShowing() && d.getTitle() != null && d.getTitle().startsWith(title)) {
                return d;
            }
        }
        return null;
    }

    /** Presses a button once the current event is done, since what it opens
     *  may block. */
    static void press(Container in, String text) {
        AbstractButton button = find(in, AbstractButton.class,
                b -> text.equals(b.getText()) && b.isShowing());
        if (button == null) {
            throw new AssertionError("No button \"" + text + "\" in:\n" + describe(in, ""));
        }
        if (!button.isEnabled()) {
            throw new AssertionError("\"" + text + "\" is disabled");
        }
        SwingUtilities.invokeLater(button::doClick);
    }

    static <T extends Component> T find(Component in, Class<T> type, Predicate<T> matching) {
        if (type.isInstance(in) && matching.test(type.cast(in))) {
            return type.cast(in);
        }
        if (in instanceof Container c) {
            for (Component child : c.getComponents()) {
                T found = find(child, type, matching);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    static <T extends Component> T find(Component in, Class<T> type) {
        T found = find(in, type, x -> true);
        if (found == null) {
            throw new AssertionError("No " + type.getSimpleName() + " in:\n" + describe(in, ""));
        }
        return found;
    }

    private static String describe(Component c, String indent) {
        StringBuilder sb = new StringBuilder(indent).append(c.getClass().getSimpleName());
        if (c instanceof AbstractButton b) {
            sb.append(" \"").append(b.getText()).append('"');
        }
        sb.append('\n');
        if (c instanceof Container k) {
            for (Component child : k.getComponents()) {
                sb.append(describe(child, indent + "  "));
            }
        }
        return sb.toString();
    }

    // -- waiting

    /** Runs on the interface's thread, and waits for it. */
    static void ui(Work work) throws Exception {
        Throwable[] failed = new Throwable[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                work.run();
            } catch (InvocationTargetException e) {
                failed[0] = e.getCause();
            } catch (Throwable t) {
                failed[0] = t;
            }
        });
        if (failed[0] instanceof AssertionError e) {
            throw e;
        }
        if (failed[0] != null) {
            throw new AssertionError(failed[0].toString(), failed[0]);
        }
    }

    /** Waits until something is so, asking on the interface's thread. */
    static void until(String what, Callable<Boolean> condition) throws Exception {
        long end = System.currentTimeMillis() + PATIENCE_MS;
        boolean[] so = new boolean[1];
        while (true) {
            ui(() -> so[0] = condition.call());
            if (so[0]) {
                return;
            }
            if (System.currentTimeMillis() > end) {
                throw new AssertionError("Waited in vain: " + what + "\nOpen windows: " + openWindows() + "\n" + holding);
            }
            Thread.sleep(40);
        }
    }

    static List<String> openWindows() {
        List<String> titles = new ArrayList<>();
        for (Window w : Window.getWindows()) {
            if (w.isShowing()) {
                titles.add(w instanceof Dialog d ? "dialog " + d.getTitle()
                        : w instanceof java.awt.Frame f ? f.getTitle() : w.getClass().getSimpleName());
            }
        }
        return titles;
    }

    // -- what has no other way in

    static Object field(Object of, String name) throws Exception {
        for (Class<?> c = of.getClass(); c != null; c = c.getSuperclass()) {
            try {
                var f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(of);
            } catch (NoSuchFieldException e) {
                // in a superclass, then
            }
        }
        throw new NoSuchFieldException(of.getClass() + "." + name);
    }
}
