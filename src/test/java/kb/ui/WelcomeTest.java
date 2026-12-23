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

import org.junit.Test;

import java.awt.image.BufferedImage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WelcomeTest {

    @Test
    public void everyWayToStartIsALink() {
        String html = WelcomeRenderer.html("ns::parse<int>");
        for (WelcomeRenderer.Way way : WelcomeRenderer.Way.values()) {
            assertTrue(way.name(), html.contains("href='kb-start://" + way + "'"));
        }
        assertTrue(html, html.contains("Write about ns::parse&lt;int&gt;"));
        assertFalse("no function at the cursor", WelcomeRenderer.html(null).contains("Write about"));
    }

    @Test
    public void theArtIsThere() {
        for (KbArt art : KbArt.values()) {
            BufferedImage small = art.at(16);
            assertEquals(16, small.getWidth());
            int seen = 0;
            for (int i = 0; i < 256; i++) {
                seen += small.getRGB(i % 16, i / 16) >>> 24 > 128 ? 1 : 0;
            }
            assertTrue(art + " has something in it: " + seen, seen > 60);
            assertEquals("its corner is see-through", 0, small.getRGB(0, 0) >>> 24);
        }
    }

    @Test
    public void shrinkingAverages() {
        BufferedImage dots = new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB);
        for (int i = 0; i < 16; i++) {
            dots.setRGB(i % 4, i / 4, (i + i / 4) % 2 == 0 ? 0xffff0000 : 0);
        }
        BufferedImage small = KbArt.shrink(dots, 2);
        assertEquals("half covered, and still pure red", 0x80ff0000, small.getRGB(0, 0));
    }
}
