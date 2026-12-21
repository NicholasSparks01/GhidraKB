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

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import ghidra.program.model.address.AddressSpace;
import ghidra.program.model.address.GenericAddressSpace;
import kb.discovery.Discovery.Fn;
import kb.discovery.DiscoveryService.FunctionInsight;
import kb.discovery.DiscoveryService.Related;
import kb.discovery.DiscoveryService.TypeUse;
import kb.model.KbPage;
import org.junit.Test;

import java.util.List;

/** The "Around this function" section's HTML. */
public class DiscoveryRendererTest {

    private final AddressSpace ram = new GenericAddressSpace("ram", 32, AddressSpace.TYPE_RAM, 0);
    private final Fn self = new Fn(ram.getAddress(0x100), "parse_header");
    private final Fn read = new Fn(ram.getAddress(0x200), "read_block");
    private final Fn crc = new Fn(ram.getAddress(0x300), "crc<32>");
    private final KbPage readPage = new KbPage("Reading blocks", null, "me");
    private final KbPage hdrPage = new KbPage("Header & layout", null, "me");

    @Test
    public void undocumentedFunctionOffersAPageAndListsWhatsAround() {
        FunctionInsight in = new FunctionInsight(self, List.of(), List.of(new Related(read, List.of(readPage))),
                List.of(), List.of(crc), List.of(new TypeUse("/fw/img_hdr_t", "img_hdr_t", List.of(hdrPage))));
        String html = DiscoveryRenderer.render(in);
        assertTrue(html, html.contains("No page about this function yet. <a href='kb-new://00000100'>"));
        assertTrue(html.contains("Calls documented functions"));
        assertTrue(html.contains("<a class='kb-function' href='kb://address/00000200'>read_block</a>"));
        assertTrue(html.contains("<a class='page' href='kb://page/" + readPage.getId() + "'>Reading blocks</a>"));
        assertTrue(html.contains("href='kb://datatype/%2Ffw%2Fimg_hdr_t'>img_hdr_t</a>"));
        assertTrue(html.contains("Header &amp; layout"));
        assertTrue(html.contains("crc&lt;32&gt;</a> <a class='add' href='kb-new://00000300'>+ Page</a>"));
        assertFalse(html.contains("Called by documented"));
        assertFalse(html.contains("Nothing around it"));
    }

    @Test
    public void documentedFunctionNamesItsPagesAndSaysWhenNothingElseIs() {
        List<KbPage> many = List.of(readPage, hdrPage, new KbPage("C", null, "me"), new KbPage("D", null, "me"));
        String html = DiscoveryRenderer.render(new FunctionInsight(self, many, List.of(), List.of(), List.of(),
                List.of()));
        assertTrue(html, html.startsWith("<div class='lead'>Documented in <a class='page'"));
        assertTrue(html.contains("<span class='muted'>+1</span>"));
        assertTrue(html.contains("Nothing around it is documented yet."));
    }
}
