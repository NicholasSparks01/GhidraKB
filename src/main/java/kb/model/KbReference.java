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
package kb.model;

/**
 * A typed reference embedded in a KbPage. Most types point at something
 * inside the live Ghidra Program (an address, a bookmark, a data type, or a
 * function/symbol) and are resolved back into a Ghidra navigation action by
 * KbLinkResolver. The {@code PAGE} type instead points at another Knowledge
 * Base page and navigates the page tree (resolved via
 * {@link kb.model.PageLinks}). Every type renders as a clickable "kb-link"
 * in the page view.
 *
 * Markdown encoding (kept deliberately simple, similar in spirit to wiki
 * link syntax used by Confluence/XWiki macros):
 *
 *   [[address:00401000|optional label]]
 *   [[bookmark:<bookmark category name>|optional label]]
 *   [[datatype:/Category/Path/StructName|optional label]]
 *   [[function:FUN_00401000|optional label]]
 *   [[symbol:some_symbol_name|optional label]]
 *   [[page:<page title or id>|optional label]]
 */
public class KbReference {

    public enum Type {
        ADDRESS,
        BOOKMARK,
        DATATYPE,
        FUNCTION,
        SYMBOL,
        PAGE
    }

    private Type type;
    private String target;   // raw target string, meaning depends on type
    private String label;    // optional human-readable label shown in the link

    public KbReference() {
    }

    public KbReference(Type type, String target, String label) {
        this.type = type;
        this.target = target;
        this.label = label;
    }

    public Type getType() {
        return type;
    }

    public void setType(Type type) {
        this.type = type;
    }

    public String getTarget() {
        return target;
    }

    public void setTarget(String target) {
        this.target = target;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    /** Re-encodes this reference back into kb-link markdown syntax. */
    public String toMarkdown() {
        String typeTag = type.name().toLowerCase();
        if (label != null && !label.isEmpty()) {
            return "[[" + typeTag + ":" + target + "|" + label + "]]";
        }
        return "[[" + typeTag + ":" + target + "]]";
    }
}
