package kb.model;

/**
 * A typed reference embedded in a KbPage that points at something
 * inside the live Ghidra Program: an address, a bookmark, a data type, or a
 * function/symbol. Rendered as a clickable "kb-link" in the page view, and
 * resolved back into a Ghidra navigation action by KbLinkResolver.
 *
 * Markdown encoding (kept deliberately simple, similar in spirit to wiki
 * link syntax used by Confluence/XWiki macros):
 *
 *   [[address:00401000|optional label]]
 *   [[bookmark:<bookmark category name>|optional label]]
 *   [[datatype:/Category/Path/StructName|optional label]]
 *   [[function:FUN_00401000|optional label]]
 *   [[symbol:some_symbol_name|optional label]]
 */
public class KbReference {

    public enum Type {
        ADDRESS,
        BOOKMARK,
        DATATYPE,
        FUNCTION,
        SYMBOL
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
