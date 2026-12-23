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

import javax.imageio.ImageIO;
import javax.swing.Icon;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * GhidraKB's own art (the originals are in docs/art), at the size and screen
 * scale it's needed in. It's scaled here because Java's own scaling, by this
 * much, leaves the edges ragged.
 */
public enum KbArt {

    /** The burning book: the panel's icon, and the welcome. */
    BOOK("book.png"),
    /** The dragon around the book: the About window. */
    DRAGON("dragon.png");

    private final String file;
    private final Map<Integer, BufferedImage> sizes = new HashMap<>();
    private BufferedImage original;

    KbArt(String file) {
        this.file = file;
    }

    public Icon icon(int size) {
        return new Scaled(size);
    }

    /** An {@code <img>} for Swing's HTML; empty if it can't be written. */
    String html(int size) {
        int pixels = (int) Math.round(size * MermaidImages.screenScale());
        try {
            Path image = MermaidImages.folder().resolve(pixels + "-" + file);
            if (!Files.exists(image)) {
                ImageIO.write(at(pixels), "png", image.toFile());
                image.toFile().deleteOnExit();
            }
            return "<img src='" + image.toUri() + "' width='" + size + "' height='" + size + "' alt=''>";
        } catch (IOException e) {
            Msg.debug(KbArt.class, "Could not write " + file, e);
            return "";
        }
    }

    /** It's square, so {@code size} is both sides. */
    synchronized BufferedImage at(int size) {
        return sizes.computeIfAbsent(size, s -> shrink(original(), s));
    }

    private BufferedImage original() {
        if (original == null) {
            try (InputStream in = KbArt.class.getResourceAsStream(file)) {
                original = ImageIO.read(in);
            } catch (IOException | IllegalArgumentException e) {
                Msg.debug(KbArt.class, "Could not read " + file, e);
                original = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
            }
        }
        return original;
    }

    /** Each pixel is the average of all it covers. */
    static BufferedImage shrink(BufferedImage from, int size) {
        double f = (double) from.getWidth() / size;
        BufferedImage to = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double area = 0;
                double alpha = 0;
                double[] rgb = new double[3];
                for (int v = (int) (y * f); v < Math.min(from.getHeight(), (y + 1) * f); v++) {
                    double height = Math.min(v + 1, (y + 1) * f) - Math.max(v, y * f);
                    for (int u = (int) (x * f); u < Math.min(from.getWidth(), (x + 1) * f); u++) {
                        double part = height * (Math.min(u + 1, (x + 1) * f) - Math.max(u, x * f));
                        int p = from.getRGB(u, v);
                        double a = part * (p >>> 24);
                        area += part;
                        alpha += a;
                        for (int c = 0; c < 3; c++) {
                            rgb[c] += a * (p >> 16 - 8 * c & 0xff);
                        }
                    }
                }
                if (alpha > 0) {
                    to.setRGB(x, y, (int) Math.round(alpha / area) << 24 | (int) Math.round(rgb[0] / alpha) << 16
                            | (int) Math.round(rgb[1] / alpha) << 8 | (int) Math.round(rgb[2] / alpha));
                }
            }
        }
        return to;
    }

    private final class Scaled implements Icon {
        private final int size;

        Scaled(int size) {
            this.size = size;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                // Pixel for pixel, also on a screen that's scaled.
                AffineTransform t = g2.getTransform();
                int pixels = Math.max(1, (int) Math.round(size * Math.abs(t.getScaleX())));
                g2.drawImage(at(pixels), x, y, size, size, null);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }
    }
}
