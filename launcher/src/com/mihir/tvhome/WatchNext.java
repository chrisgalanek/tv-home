package com.mihir.tvhome;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Android TV's Continue Watching list ("Watch Next"), where streaming apps publish the episode or
 * movie you're part-way through, or the next episode when you finish one, each with a link that
 * opens it in the app. Used to open a Recently watched tile on its own episode. Reading other apps'
 * entries needs READ_TV_LISTINGS, granted over ADB by launcher/build-and-install.sh; without it the
 * list looks empty. Read only, and nothing leaves the TV.
 */
final class WatchNext {
    static final Uri URI = Uri.parse("content://android.media.tv/watch_next_program");
    private static final int NEXT = 1, WATCHLIST = 3; // TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_*
    private static final long HOUR = 60 * 60 * 1000L;

    static final class Entry {
        String pkg = "", title = "", episode = "", link = "";
        int type;
        long time; // when it was last watched, or finished for a next episode

        /** The show's or movie's name: Peacock adds the episode number ("Below Deck S4 E6"). */
        String name() { return title.replaceFirst("\\s+S\\d+\\s*E\\d+$", ""); }
    }

    private WatchNext() { }

    /** Every app's entries, newest first. */
    static List<Entry> load(Context c) {
        List<Entry> out = new ArrayList<>();
        try (Cursor q = c.getContentResolver().query(URI, null, null, null, null)) {
            while (q != null && q.moveToNext()) {
                Entry e = new Entry();
                e.pkg = text(q, "package_name");
                e.title = text(q, "title");
                e.episode = text(q, "episode_title");
                e.link = text(q, "intent_uri");
                e.type = (int) number(q, "watch_next_type");
                e.time = number(q, "last_engagement_time_utc_millis");
                if (!e.link.isEmpty()) out.add(e);
            }
        } catch (RuntimeException ignored) { } // no access, or no TV provider
        out.sort((a, b) -> Long.compare(b.time, a.time));
        return out;
    }

    /**
     * The link to open for a Recently watched item, or null. Part-way through: that episode or movie.
     * Finished: the show's next episode if the app published one, else the same one again.
     */
    static String linkFor(WatchHistory.Item it, List<Entry> newestFirst) {
        Entry same = null, show = null, next = null;
        int best = 0;
        boolean newest = true;
        for (Entry e : newestFirst) {
            if (!e.pkg.equals(it.pkg)) continue;
            int m = match(it, e);
            if (m > best) { best = m; same = e; }
            if (e.type == WATCHLIST) continue;
            boolean sameShow = sameShow(it, e);
            if (show == null && sameShow) show = e;
            // An episode whose app never named the show (Peacock): the next episode is the entry it
            // published around the time that one ended.
            boolean justAfter = newest && it.unknownShow() && Math.abs(e.time - it.time) < 2 * HOUR;
            if (next == null && e.type == NEXT && m == 0 && ((sameShow && e.time > it.time - 6 * HOUR) || justAfter)) next = e;
            newest = false;
        }
        if (it.finished() && next != null) return next.link;
        if (same != null) return same.link;
        if (!it.link.isEmpty()) return it.link;
        return show == null ? null : show.link;
    }

    /** How surely an entry is this very episode or movie: 0 = it isn't. */
    static int match(WatchHistory.Item it, Entry e) {
        String title = squash(it.title), sub = squash(it.subtitle), name = squash(e.name()), ep = squash(e.episode);
        if (title.isEmpty()) return 0;
        if (!ep.isEmpty()) {
            if (ep.equals(title)) return sub.isEmpty() || name.contains(sub) || sub.contains(name) ? 3 : title.length() >= 8 ? 2 : 0;
            return name.equals(title) && ep.equals(sub) ? 3 : 0; // show and episode the other way round
        }
        if (name.equals(title)) return 3;
        // Paramount+ puts both in the title: "MobLand - Stick or Twist".
        if (!e.title.contains(" - ") || !name.endsWith(title)) return 0;
        return !sub.isEmpty() && name.startsWith(sub) ? 3 : sub.isEmpty() && title.length() >= 8 ? 2 : 0;
    }

    private static boolean sameShow(WatchHistory.Item it, Entry e) {
        String sub = squash(it.subtitle), name = squash(e.name());
        if (sub.isEmpty()) return !e.episode.isEmpty() && name.equals(squash(it.title));
        return name.equals(sub) || (e.episode.isEmpty() && e.title.contains(" - ")
                && squash(e.title.substring(0, e.title.indexOf(" - "))).equals(sub));
    }

    /**
     * Saves the links (and show names an app's player doesn't report) of recently watched items while
     * the apps still publish them: most drop an entry once it's finished.
     */
    static void capture(Context c) {
        List<Entry> entries = load(c);
        if (entries.isEmpty()) return;
        for (WatchHistory.Item it : WatchHistory.load(c)) {
            Entry same = null;
            int best = 0;
            for (Entry e : entries) {
                int m = e.pkg.equals(it.pkg) ? match(it, e) : 0;
                if (m > best) { best = m; same = e; }
            }
            if (same == null) continue;
            WatchHistory.setLink(c, it.key(), same.link);
            if (it.unknownShow() && squash(same.episode).equals(squash(it.title))) {
                WatchHistory.setShow(c, it.key(), same.name(), false);
            }
        }
    }

    /** The app's link as an intent that can only open that app, or null if it can't. */
    static Intent intent(Context c, String link, String pkg) {
        try {
            Intent i = Intent.parseUri(link, Intent.URI_INTENT_SCHEME);
            if (i.getAction() == null) i.setAction(Intent.ACTION_VIEW);
            i.setSelector(null);
            if (i.getComponent() != null && !pkg.equals(i.getComponent().getPackageName())) i.setComponent(null);
            i.setPackage(pkg);
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK); // drops any permission grants in the link
            return c.getPackageManager().queryIntentActivities(i, 0).isEmpty() ? null : i;
        } catch (java.net.URISyntaxException | RuntimeException e) {
            return null;
        }
    }

    private static String squash(String s) {
        return s.replaceAll("[^\\p{L}\\p{N}]", "").toLowerCase(Locale.ROOT);
    }

    private static String text(Cursor q, String col) {
        int i = q.getColumnIndex(col);
        String v = i < 0 ? null : q.getString(i);
        return v == null ? "" : v.trim();
    }

    private static long number(Cursor q, String col) {
        int i = q.getColumnIndex(col);
        return i < 0 || q.isNull(i) ? 0 : q.getLong(i);
    }
}
