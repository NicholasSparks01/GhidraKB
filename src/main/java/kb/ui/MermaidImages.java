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
import kb.mermaid.MermaidException;
import kb.mermaid.MermaidRenderer;

import javax.imageio.ImageIO;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Mermaid diagrams for the page viewer: drawn by {@link MermaidRenderer}
 * in the theme's colors at the screen's scale, written once to a temporary
 * folder (named by a hash of the source, theme and scale, so an edited
 * diagram is a new file) and shown with an {@code <img>} tag.
 */
public final class MermaidImages {

    private static final int MAX_WIDTH = 1200;
    private static final Map<String, String> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > 200;
        }
    };
    private static Path folder;

    private MermaidImages() {
    }

    /** HTML for the diagram: an image, or a note saying why it can't be
     *  drawn followed by its source. */
    public static synchronized String html(String source) {
        double scale = screenScale();
        String key = hash(source + "\u0000" + KbTheme.isDark() + "\u0000" + scale + "\u0000"
                + KbTheme.uiFont().getSize() + "\u0000" + KbTheme.hex(KbTheme.background()));
        String cached = CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        String html;
        try {
            MermaidRenderer.Diagram d = MermaidRenderer.render(source, palette(), KbTheme.uiFont(), scale);
            Path file = folder().resolve("diagram-" + key + ".png");
            if (!Files.exists(file)) {
                ImageIO.write(d.image(), "png", file.toFile());
                file.toFile().deleteOnExit();
            }
            int w = d.width();
            int h = d.height();
            if (w > MAX_WIDTH) {
                h = (int) Math.round(h * (double) MAX_WIDTH / w);
                w = MAX_WIDTH;
            }
            html = "<p class='diagram'><img src='" + file.toUri() + "' width='" + w + "' height='" + h
                    + "' alt='diagram'></p>";
        } catch (MermaidException e) {
            html = error(e.getMessage(), source);
        } catch (IOException | RuntimeException e) {
            Msg.debug(MermaidImages.class, "Could not draw a Mermaid diagram", e);
            html = error("The diagram couldn't be drawn (" + e.getClass().getSimpleName() + ").", source);
        }
        CACHE.put(key, html);
        return html;
    }

    private static String error(String message, String source) {
        return "<div class='callout-failure'><div class='callout-title-failure'>\u2717&nbsp; Diagram</div>"
                + MarkdownRenderer.escapeHtml(message) + "</div><pre>" + MarkdownRenderer.escapeHtml(source)
                + "</pre>";
    }

    static MermaidRenderer.Palette palette() {
        java.awt.Color accent = KbTheme.accent();
        java.awt.Color bg = KbTheme.background();
        return new MermaidRenderer.Palette(bg, KbTheme.foreground(), KbTheme.muted(),
                KbTheme.blend(KbTheme.foreground(), bg, 0.35),
                KbTheme.blend(bg, accent, KbTheme.isDark() ? 0.22 : 0.10),
                KbTheme.blend(accent, KbTheme.foreground(), 0.15),
                KbTheme.hueBackground(42), KbTheme.blend(KbTheme.hueStrong(42), bg, 0.3),
                KbTheme.blend(KbTheme.muted(), bg, 0.2));
    }

    /** The main screen's scale (1 on a standard display, 2 on Retina /
     *  200%), so diagrams are drawn pixel for pixel. 1 when headless. */
    private static double screenScale() {
        if (GraphicsEnvironment.isHeadless()) {
            return 1;
        }
        double s = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice()
                .getDefaultConfiguration().getDefaultTransform().getScaleX();
        return Math.max(1, Math.min(3, s));
    }

    private static Path folder() throws IOException {
        if (folder == null || !Files.isDirectory(folder)) {
            folder = Files.createTempDirectory("ghidrakb-diagrams");
            folder.toFile().deleteOnExit();
        }
        return folder;
    }

    private static String hash(String s) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 12);
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString(s.hashCode());
        }
    }
}
