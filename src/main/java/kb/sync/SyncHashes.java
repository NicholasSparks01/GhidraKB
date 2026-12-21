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
package kb.sync;

import kb.model.KbPage;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * Content fingerprints for change detection. A page has changed since the
 * last sync when its {@link #page} hash differs from the one recorded then;
 * a file has when its {@link #file} hash (path and text) does. Unlike
 * timestamps, saving a page or touching a file without changing anything
 * isn't a change, clocks can disagree, and a moved or renamed file is.
 */
public final class SyncHashes {

    private SyncHashes() {
    }

    /** What syncing carries: title, parent, tags and body. */
    public static String page(KbPage page) {
        return content(page.getTitle(), page.getParentId(), page.getTags(), page.getMarkdownBody());
    }

    public static String content(String title, String parentId, List<String> tags, String body) {
        StringBuilder s = new StringBuilder();
        s.append(nullToEmpty(title)).append('\0').append(nullToEmpty(parentId)).append('\0');
        for (String tag : tags) {
            s.append(tag).append('\u0001');
        }
        s.append('\0').append(normalize(body));
        return sha(s.toString());
    }

    /** A file's path (relative to the sync folder, '/'-separated) and its
     *  text. */
    public static String file(String relativePath, String text) {
        return sha(relativePath + "\0" + normalize(text));
    }

    private static String normalize(String text) {
        return text == null ? "" : text.replace("\r\n", "\n");
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static String sha(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
