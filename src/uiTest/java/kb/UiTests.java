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

import java.awt.Window;
import java.util.Map;

import org.junit.internal.TextListener;
import org.junit.runner.Description;
import org.junit.runner.JUnitCore;
import org.junit.runner.Result;
import org.junit.runner.notification.Failure;

/**
 * Runs the interface tests: a program of its own instead of Gradle's test
 * runner, which settles the serialization filter Ghidra wants to set, and Ghidra
 * then ends the process. See the uiTest task.
 */
public final class UiTests {

    private static final long LIMIT_MS = 8 * 60_000;

    private static volatile String current = "starting Ghidra";

    private UiTests() {
    }

    public static void main(String[] args) throws Exception {
        // A dialog nobody answers would hang the build: say what it was.
        Thread watchdog = new Thread(() -> {
            try {
                Thread.sleep(LIMIT_MS);
            } catch (InterruptedException e) {
                return;
            }
            System.out.println("Took too long, in " + current + ". Open windows: " + GhidraSession.openWindows());
            for (Map.Entry<Thread, StackTraceElement[]> t : Thread.getAllStackTraces().entrySet()) {
                if (t.getKey().getName().startsWith("AWT-EventQueue") || t.getKey().getName().equals("main")) {
                    System.out.println(t.getKey());
                    for (StackTraceElement e : t.getValue()) {
                        System.out.println("    " + e);
                    }
                }
            }
            Runtime.getRuntime().halt(2);
        }, "watchdog");
        watchdog.setDaemon(true);
        watchdog.start();

        JUnitCore core = new JUnitCore();
        core.addListener(new TextListener(System.out) {
            private boolean failed;
            private long started;

            @Override
            public void testStarted(Description d) {
                current = d.getDisplayName();
                failed = false;
                started = System.currentTimeMillis();
            }

            @Override
            public void testFailure(Failure f) {
                failed = true;
            }

            @Override
            public void testFinished(Description d) {
                System.out.println(d.getTestClass().getSimpleName() + " > " + d.getMethodName()
                        + (failed ? " FAILED " : " PASSED ") + (System.currentTimeMillis() - started) + " ms");
            }
        });
        Class<?>[] classes = new Class<?>[args.length];
        for (int i = 0; i < args.length; i++) {
            classes[i] = Class.forName("kb." + args[i]);
        }
        Result result = core.run(classes);
        // Not exit(): Ghidra's own shutdown could ask something.
        for (Window w : Window.getWindows()) {
            w.setVisible(false);
        }
        System.out.flush();
        Runtime.getRuntime().halt(result.wasSuccessful() && result.getRunCount() > 0 ? 0 : 1);
    }
}
