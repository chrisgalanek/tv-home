package com.mihir.tvhome;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.Normalizer;
import java.util.Locale;

/**
 * Links to a movie's, show's or episode's page in Plex. Plex publishes nothing to Continue Watching
 * (see WatchNext), but its TV app opens watch.plex.tv addresses, which are made from the title:
 * watch.plex.tv/movie/home-alone-2-lost-in-new-york-1992, or /show/below-deck/season/4/episode/6.
 * Each address is checked against the site first, by title page and year. Call from a background thread.
 */
final class PlexLinks {
    static final String PKG = "com.plexapp.android";
    private static final String SITE = "https://watch.plex.tv/";

    private PlexLinks() { }

    /** The page for a TMDB title, or null. For a show, {@code episode} {season, number} may be null. */
    static String page(Tmdb.Result r, int[] episode) throws Exception {
        String base = SITE + ("movie".equals(r.type) ? "movie/" : "show/") + slug(r.title);
        for (String url : new String[]{base + "-" + r.year, base}) {
            if (r.year.isEmpty() || !title(url).contains("(" + r.year + ")")) continue; // missing, or a namesake
            if (episode == null) return url;
            String ep = url + "/season/" + episode[0] + "/episode/" + episode[1];
            return title(ep).isEmpty() ? url : ep;
        }
        return null;
    }

    /** "Home Alone 2: Lost in New York" → "home-alone-2-lost-in-new-york". */
    static String slug(String title) {
        return Normalizer.normalize(title, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
                .replaceAll("['’.]", "").replace("&", " and ").replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }

    /** The page's title, or "" if there's no such page. */
    private static String title(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        try {
            if (c.getResponseCode() != 200) return "";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[16384];
                for (int n; out.size() < 1 << 20 && (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    String s = out.toString("UTF-8");
                    int a = s.indexOf("<title>"), b = a < 0 ? -1 : s.indexOf("</title>", a);
                    if (b > 0) return s.substring(a + 7, b);
                }
            }
            return "";
        } finally {
            c.disconnect();
        }
    }
}
