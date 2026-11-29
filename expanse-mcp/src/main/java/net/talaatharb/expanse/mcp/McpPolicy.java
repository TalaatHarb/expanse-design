package net.talaatharb.expanse.mcp;

/**
 * Tool authorization policy. Read-only tools are always exposed. Mutating tools are exposed only when
 * {@code allowMutations} is set; operations that remove user data additionally need {@code allowDestructive}.
 * Change sets containing destructive operations must always carry the {@code previewToken} returned by
 * {@code project.preview_changes} for the same revision and operations; {@code requirePreview} extends that
 * preview-then-apply approval step to every {@code project.apply_changes} call.
 */
public record McpPolicy(boolean allowMutations, boolean allowDestructive, boolean requirePreview) {
    public McpPolicy(boolean allowMutations, boolean allowDestructive) {
        this(allowMutations, allowDestructive, false);
    }

    public static McpPolicy readOnly() {
        return new McpPolicy(false, false);
    }

    public static McpPolicy editing() {
        return new McpPolicy(true, false);
    }

    public static McpPolicy full() {
        return new McpPolicy(true, true);
    }
}
