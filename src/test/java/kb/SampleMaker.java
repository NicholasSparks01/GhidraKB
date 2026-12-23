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
import java.lang.reflect.Method;
import java.util.List;

import ghidra.program.model.listing.Program;
import ghidra.util.task.TaskMonitor;

/**
 * Makes src/test/resources/samples: a program with a Knowledge Base in it, saved
 * by an older release, for {@link UpgradeTest}. Runs against that release's own
 * jar (see the makeSample task and the "Upgrade samples" workflow), so it finds
 * everything by name and skips what the release didn't have yet.
 */
public final class SampleMaker {

    static final String AUTHOR = "analyst";
    static final String BOOT_BODY = """
            # Boot \u2013 \u8d77\u52d5

            Starts at [[function:main]], then [[function:parse_header|the header]] at [[address:00401100]].
            Settings are in [[symbol:g_config]], frames are [[datatype:/UartFrame]], see [[bookmark:Boot]]
            and [[page:Keys]].

            - [x] entry point
            - [ ] checksum

            | Offset | Meaning |
            |---|---|
            | 0 | version |

            ```c
            if (a < b && c > d) { return "\\0"; }
            ```
            """;
    static final String KEYS_BODY = "Under Boot. Quotes \" and ' and \\ and a tab\there.";
    static final String KEYS_DRAFT = "A draft \u2013 \u4e2d.";
    static final String TEMPLATE_BODY = "## {{title}}\n\n[[function:{{function}}]]\n";
    static final List<String> TAGS = List.of("boot", "needs-review", "\u4e2d\u6587");

    private SampleMaker() {
    }

    public static void main(String[] args) throws Exception {
        try (TestProgram t = new TestProgram()) {
            fill(t.program);
            File out = new File(args[0]);
            out.getParentFile().mkdirs();
            t.program.saveToPackedFile(out, TaskMonitor.DUMMY);
        }
        System.exit(0); // Ghidra leaves threads behind
    }

    private static void fill(Program program) throws Exception {
        Object pages = Class.forName("kb.PageService").getConstructor(Program.class).newInstance(program);
        Object boot = page(pages, "Boot \u2013 loader", null, BOOT_BODY);
        call(pages, "setTags", boot, TAGS, AUTHOR);
        Object keys = page(pages, "Keys", (String) call(boot, "getId"), KEYS_BODY);
        if (has(pages, "history")) { // from v0.12.0
            call(pages, "saveBody", keys, KEYS_DRAFT, "reviewer");
            call(pages, "saveBody", keys, KEYS_BODY, AUTHOR);
        }
        page(pages, "Empty", null, "");

        if (has(pages, "saveAsTemplate")) { // from v0.6.0
            Object source = page(pages, "Template source", null, TEMPLATE_BODY);
            call(pages, "saveAsTemplate", source, "Driver", null, AUTHOR);
            call(pages, "deleteAll", List.of(source));
        }
        Class<?> service;
        try {
            service = Class.forName("kb.subsystem.SubsystemService"); // from v0.5.0
        } catch (ClassNotFoundException e) {
            return;
        }
        Class<?> subsystem = Class.forName("kb.subsystem.Subsystem");
        Class<?> member = Class.forName("kb.subsystem.Subsystem$Member");
        Class<?> kind = Class.forName("kb.subsystem.Subsystem$MemberKind");
        Object function = member.getConstructors()[0].newInstance(kind.getEnumConstants()[0], "00401400", "uart_send");
        Object network = subsystem.getMethod("create", String.class, String.class, int.class)
                .invoke(null, "Network", "Frames in and out", 2);
        network = call(network, "adding", List.of(function));
        call(service.getConstructor(Program.class).newInstance(program), "create", network);
    }

    private static Object page(Object pages, String title, String parentId, String body) throws Exception {
        Object page = call(pages, "createPage", title, parentId, AUTHOR);
        call(pages, "saveBody", page, body, AUTHOR);
        return page;
    }

    private static boolean has(Object of, String method) {
        for (Method m : of.getClass().getMethods()) {
            if (m.getName().equals(method)) {
                return true;
            }
        }
        return false;
    }

    private static Object call(Object of, String method, Object... args) throws Exception {
        for (Method m : of.getClass().getMethods()) {
            if (m.getName().equals(method) && m.getParameterCount() == args.length) {
                return m.invoke(of, args);
            }
        }
        throw new NoSuchMethodException(of.getClass() + "." + method);
    }
}
