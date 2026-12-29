package app.simplenotes.offline;

import android.content.Context;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.format.DateFormat;
import android.text.style.BackgroundColorSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The list: notes newest first under date headings, narrowed down by the search. */
final class NotesAdapter extends BaseAdapter {
    private static final int PREVIEW = 200;

    private final Context context;
    /** Headings (String) and notes (Note). */
    private final List<Object> items = new ArrayList<>();
    private Pattern search;
    int noteCount;

    NotesAdapter(Context context) {
        this.context = context;
    }

    /** What to look for, or null for an empty query. */
    static Pattern pattern(String query) {
        query = query.trim();
        return query.isEmpty() ? null
                : Pattern.compile(query, Pattern.LITERAL | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    void show(List<Note> notes, String query) {
        search = pattern(query);
        List<Note> found = new ArrayList<>();
        for (Note n : notes) {
            // The text of locked notes is encrypted, so they can't come up in a search.
            if (search == null || n.text != null && !n.locked && search.matcher(n.text).find()) found.add(n);
        }
        found.sort((a, b) -> Long.compare(b.modified, a.modified));
        noteCount = found.size();
        items.clear();
        String heading = null;
        LocalDate today = LocalDate.now();
        for (Note n : found) {
            String h = heading(day(n.modified), today);
            if (!h.equals(heading)) items.add(heading = h);
            items.add(n);
        }
        notifyDataSetChanged();
    }

    static LocalDate day(long millis) {
        return Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate();
    }

    static String heading(LocalDate day, LocalDate today) {
        if (!day.isBefore(today)) return "Today";
        if (day.equals(today.minusDays(1))) return "Yesterday";
        if (!day.isBefore(today.minusDays(7))) return "Previous 7 days";
        if (!day.isBefore(today.minusDays(30))) return "Previous 30 days";
        if (day.getYear() == today.getYear()) return day.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH);
        return String.valueOf(day.getYear());
    }

    private String when(long millis) {
        LocalDate day = day(millis), today = LocalDate.now();
        if (!day.isBefore(today.minusDays(1))) return DateFormat.getTimeFormat(context).format(new Date(millis));
        if (!day.isBefore(today.minusDays(7))) return day.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH);
        return DateFormat.getDateFormat(context).format(new Date(millis));
    }

    @Override
    public View getView(int position, View view, ViewGroup parent) {
        Object item = items.get(position);
        LayoutInflater inflater = LayoutInflater.from(context);
        if (item instanceof String) {
            if (view == null) view = inflater.inflate(R.layout.header, parent, false);
            ((TextView) view).setText((String) item);
            return view;
        }
        if (view == null) view = inflater.inflate(R.layout.row, parent, false);
        Note note = (Note) item;
        boolean first = items.get(position - 1) instanceof String;
        boolean last = position == items.size() - 1 || items.get(position + 1) instanceof String;
        View card = view.findViewById(R.id.card);
        int left = card.getPaddingLeft(), top = card.getPaddingTop();
        card.setBackgroundResource(first && last ? R.drawable.row_single : first ? R.drawable.row_top
                : last ? R.drawable.row_bottom : R.drawable.row_middle);
        card.setPadding(left, top, left, top);
        view.findViewById(R.id.separator).setVisibility(last ? View.GONE : View.VISIBLE);
        view.findViewById(R.id.row_lock).setVisibility(note.locked ? View.VISIBLE : View.GONE);

        String title, body;
        if (note.locked) {
            title = context.getString(R.string.locked_note);
            body = "";
        } else {
            title = note.title();
            body = line(note.body());
        }
        TextView titleView = view.findViewById(R.id.title), preview = view.findViewById(R.id.preview);
        CharSequence shownTitle = highlight(excerpt(title));
        titleView.setText(title.isEmpty() ? context.getString(R.string.empty_title) : shownTitle);
        titleView.setTextDirection(Bidi.isRtl(title) ? View.TEXT_DIRECTION_RTL : View.TEXT_DIRECTION_LTR);

        CharSequence text = highlight(excerpt(body));
        if (text.length() == 0 && !note.locked) text = context.getString(R.string.no_more_text);
        // The date is isolated (U+2066…U+2069) so that Hebrew next to it doesn't scramble it.
        preview.setText(new SpannableStringBuilder("\u2066" + when(note.modified) + "\u2069   ").append(text));
        preview.setTextDirection(Bidi.isRtl(body.isEmpty() ? title : text) ? View.TEXT_DIRECTION_RTL : View.TEXT_DIRECTION_LTR);
        return view;
    }

    /** The first line, or the first one with a match. One line only, as each has its own direction. */
    private String line(String body) {
        String first = "";
        for (String line : body.split("\n")) {
            if (line.trim().isEmpty()) continue;
            if (search == null || search.matcher(line).find()) return line.trim();
            if (first.isEmpty()) first = line.trim();
        }
        return first;
    }

    /** The beginning of the text, or the part around the first match if that is further on. */
    private String excerpt(String text) {
        int start = 0;
        if (search != null) {
            Matcher m = search.matcher(text);
            if (m.find() && m.start() > 24) {
                start = text.lastIndexOf(' ', m.start() - 12) + 1;
                if (start < m.start() - 30) start = m.start() - 12;
            }
        }
        String part = text.substring(start, Math.min(text.length(), start + PREVIEW)).replaceAll("\\s+", " ");
        return start > 0 ? "…" + part : part;
    }

    private CharSequence highlight(String text) {
        SpannableStringBuilder s = new SpannableStringBuilder(text);
        if (search == null) return s;
        for (Matcher m = search.matcher(text); m.find(); ) {
            s.setSpan(new BackgroundColorSpan(context.getColor(R.color.highlight)), m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return s;
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public Object getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public int getViewTypeCount() {
        return 2;
    }

    @Override
    public int getItemViewType(int position) {
        return items.get(position) instanceof String ? 0 : 1;
    }

    @Override
    public boolean areAllItemsEnabled() {
        return false;
    }

    @Override
    public boolean isEnabled(int position) {
        return items.get(position) instanceof Note;
    }
}
