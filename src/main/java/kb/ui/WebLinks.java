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
package kb.ui;

import ghidra.util.Msg;

import java.awt.Component;
import java.awt.Desktop;
import java.net.URI;

/** Opens an address in the system's browser or mail program. */
public final class WebLinks {

    public static final String PROJECT = "https://github.com/NicholasSparks01/GhidraKB";

    private WebLinks() {
    }

    public static void open(Component parent, String address) {
        try {
            if (address.startsWith("mailto:")) {
                Desktop.getDesktop().mail(new URI(address));
            } else {
                // The JDK's browser launcher rather than Ghidra's BrowserLoader,
                // whose signature changed in Ghidra 12.2.
                Desktop.getDesktop().browse(new URI(address));
            }
        } catch (Exception e) {
            Msg.showError(WebLinks.class, parent, "Knowledge Base", "Could not open " + address, e);
        }
    }
}
