package app.simplenotes.offline;

final class Note {
    final String id;
    final long created;
    long modified;
    boolean locked;
    /** The plain text. Null for a locked note, except while it is open. */
    String text;
    /** The encrypted text of a locked note. */
    byte[] sealed;

    Note(String id, long created) {
        this.id = id;
        this.created = created;
        this.modified = created;
    }

    /** First line that isn't blank, or "". */
    String title() {
        return line(titleStart());
    }

    /** Everything after the title. */
    String body() {
        int start = titleStart() + title().length();
        return text.substring(Math.min(start, text.length())).trim();
    }

    private int titleStart() {
        int i = 0;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) i++;
        return i;
    }

    private String line(int start) {
        int end = text.indexOf('\n', start);
        return text.substring(start, end < 0 ? text.length() : end);
    }
}
