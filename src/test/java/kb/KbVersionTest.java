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

import org.junit.Test;

public class KbVersionTest {

    @Test
    public void label() {
        assertEquals("v0.11.0", KbVersion.label("v0.11.0"));
        assertEquals("v0.11.0-rc.1", KbVersion.label("v0.11.0-rc.1"));
        assertEquals("dev build e9eb57c", KbVersion.label("dev-e9eb57c"));
        assertEquals("dev build", KbVersion.label("dev"));
    }
}
