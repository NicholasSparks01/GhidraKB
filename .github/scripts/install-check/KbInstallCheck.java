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
// Run by install-check.py: installs a GhidraKB zip the way Ghidra's Install
// Extensions window does, then uses what was installed.
//@category Knowledge Base

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;

import ghidra.app.script.GhidraScript;
import ghidra.framework.Application;
import ghidra.framework.plugintool.Plugin;
import ghidra.framework.project.extensions.ExtensionInstaller;
import ghidra.program.model.listing.Program;
import ghidra.util.classfinder.ClassSearcher;

public class KbInstallCheck extends GhidraScript {

    private static final String TITLE = "Install check \u2013 \u00fc\u4e2d";
    private static final String BODY = "Reads [[address:00000010]].\n\n- [x] saved\n";

    @Override
    protected void run() throws Exception {
        String step = getScriptArgs()[0];
        switch (step) {
            case "install" -> install(new File(getScriptArgs()[1]));
            case "write" -> write(getScriptArgs()[1]);
            case "read" -> read();
            default -> throw new IllegalArgumentException(step);
        }
        println("KB-CHECK " + step + " ok");
    }

    private void install(File zip) throws Exception {
        check(plugin() == null, "GhidraKB is already installed here");
        check(ExtensionInstaller.install(zip), "Ghidra didn't install " + zip);
    }

    private void write(String version) throws Exception {
        Class<?> plugin = plugin();
        check(plugin != null, "Ghidra doesn't find the plugin");
        File from = new File(plugin.getProtectionDomain().getCodeSource().getLocation().toURI());
        check(from.getCanonicalPath().startsWith(Application.getUserSettingsDirectory().getCanonicalPath()),
                "The plugin came from " + from + ", not from what was installed");
        Object found = load(plugin, "kb.KbVersion").getMethod("get").invoke(null);
        check(version.equals(found), "It says it's " + found + ", not " + version);

        Class<?> service = load(plugin, "kb.PageService");
        Object pages = service.getConstructor(Program.class).newInstance(currentProgram);
        service.getMethod("createPage", String.class, String.class, String.class, String.class)
                .invoke(pages, TITLE, null, "ci", BODY);
    }

    private void read() throws Exception {
        Class<?> plugin = plugin();
        check(plugin != null, "Ghidra doesn't find the plugin");
        Class<?> service = load(plugin, "kb.PageService");
        Constructor<?> make = service.getConstructor(Program.class);
        List<?> pages = (List<?>) service.getMethod("loadAll").invoke(make.newInstance(currentProgram));
        check(pages.size() == 1, pages.size() + " pages instead of 1");
        Object page = pages.get(0);
        check(TITLE.equals(get(page, "getTitle")), "The title is " + get(page, "getTitle"));
        check(BODY.equals(get(page, "getMarkdownBody")), "The text is " + get(page, "getMarkdownBody"));
    }

    private static Object get(Object of, String getter) throws Exception {
        Method m = of.getClass().getMethod(getter);
        return m.invoke(of);
    }

    private static Class<?> plugin() {
        return ClassSearcher.getClasses(Plugin.class).stream()
                .filter(c -> c.getName().equals("kb.KnowledgeBasePlugin")).findFirst().orElse(null);
    }

    private static Class<?> load(Class<?> beside, String name) throws ClassNotFoundException {
        return Class.forName(name, true, beside.getClassLoader());
    }

    private static void check(boolean so, String otherwise) {
        if (!so) {
            throw new IllegalStateException(otherwise);
        }
    }
}
