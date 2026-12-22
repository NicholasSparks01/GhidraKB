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

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/** GhidraKB's own version, e.g. "v0.10.0", as the build wrote it into the jar.
 *  Ghidra can't tell: its extension list shows the version of Ghidra an
 *  extension is for. */
public final class KbVersion {

    private static final String DEV = "dev";
    private static final String VERSION = read();

    private KbVersion() {
    }

    public static String get() {
        return VERSION;
    }

    public static String label() {
        return label(VERSION);
    }

    /** For showing: "v0.10.0" and "v0.11.0-rc.1" as they are, "dev build" for
     *  one that isn't a release, with its commit if it has one. */
    static String label(String version) {
        return version.startsWith("v") ? version
                : version.startsWith("dev-") ? "dev build " + version.substring(4) : "dev build";
    }

    private static String read() {
        try (InputStream in = KbVersion.class.getResourceAsStream("version.properties")) {
            if (in == null) {
                return DEV; // classes run straight from an IDE
            }
            Properties properties = new Properties();
            properties.load(in);
            return properties.getProperty("version", DEV);
        } catch (IOException e) {
            return DEV;
        }
    }
}
