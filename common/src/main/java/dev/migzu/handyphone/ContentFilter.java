package dev.migzu.handyphone;

import java.net.IDN;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Keeps the phone's Browser and Music sharing family-friendly: adult, gore and hate content. Used by the client (Browser requests,
 * typed searches, songs shown from others) and by the server (songs players share).
 *
 * <p>shortcut: a fixed word and domain list, so it catches the obvious but not everything, and a modified client can skip the client
 * side; upgrade to a server-sent list or a DNS filter if a server needs more.
 */
public final class ContentFilter {
	/** Whole words (after folding look-alike characters): short or ambiguous terms that must not match inside other words. */
	private static final Set<String> WORDS = Set.of(
		"porn", "porno", "xxx", "nsfw", "nude", "nudes", "naked", "sex", "sexy", "hentai", "boobs", "tits", "pussy", "dick", "cock",
		"cum", "milf", "anal", "blowjob", "handjob", "fetish", "bdsm", "erotic", "erotica", "camgirl", "camgirls", "stripper", "escort",
		"escorts", "r34", "gore", "beheading", "beheaded", "nazi", "kkk", "fag", "fags", "faggot", "faggots", "nigga", "niggas",
		"nigger", "niggers", "1488", "chink", "chinks", "spic", "spics", "kike", "kikes", "wetback", "tranny", "retard", "coon", "gook"
	);
	/** Inside any word: long, unambiguous terms and site names. */
	private static final String[] PARTS = {
		"pornhub", "xvideos", "xhamster", "xnxx", "redtube", "youporn", "onlyfans", "chaturbate", "rule34", "nhentai", "hentai",
		"bestgore", "liveleak", "spankbang", "brazzers", "nigger", "faggot", "whitepower", "heilhitler", "siegheil"
	};
	/** Blocked sites, matched on the host and every parent domain. */
	private static final Set<String> DOMAINS = Set.of(
		"pornhub.com", "xvideos.com", "xnxx.com", "xhamster.com", "redtube.com", "youporn.com", "onlyfans.com", "fansly.com",
		"chaturbate.com", "stripchat.com", "livejasmin.com", "bongacams.com", "spankbang.com", "eporner.com", "motherless.com",
		"rule34.xxx", "rule34.paheal.net", "e621.net", "nhentai.net", "hanime.tv", "bestgore.com", "bestgore.fun", "kiwifarms.net",
		"4chan.org", "4channel.org", "stormfront.org", "theync.com", "erome.com", "redgifs.com", "thothub.to", "efukt.com"
	);
	/** Adult top-level domains. */
	private static final Set<String> TLDS = Set.of("xxx", "porn", "adult", "sex", "sexy");

	/** Query parameters that carry a typed search on common sites. */
	private static final Set<String> SEARCH_PARAMS = Set.of("q", "query", "search_query", "search", "p", "text", "k", "term", "keyword", "keywords");

	private static final Pattern WORD = Pattern.compile("[a-z0-9]+");

	private ContentFilter() {
	}

	/** True if the text (a search, a song title) contains a blocked term. */
	public static boolean blockedText(String text) {
		if (text == null || text.isEmpty()) {
			return false;
		}
		// Both spellings: folded catches "p0rn", plain keeps digits for terms like "r34".
		return matches(fold(text)) || matches(text.toLowerCase(Locale.ROOT));
	}

	private static boolean matches(String lower) {
		String joined = lower.replaceAll("[^a-z0-9]", "");
		for (String part : PARTS) {
			if (joined.contains(part)) {
				return true;
			}
		}
		Matcher m = WORD.matcher(lower);
		while (m.find()) {
			if (WORDS.contains(m.group())) {
				return true;
			}
		}
		return false;
	}

	/** True if the page or resource at this URL must not load: a blocked site, or a blocked term in its address (searches included). */
	public static boolean blockedUrl(String url) {
		if (url == null) {
			return false;
		}
		URI uri;
		try {
			uri = new URI(url.trim());
		} catch (Exception e) {
			return blockedText(decode(url));
		}
		String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
		if (scheme.equals("data") || scheme.equals("about") || scheme.equals("blob")) {
			return false;
		}
		String host = host(uri);
		if (host != null) {
			String tld = host.substring(host.lastIndexOf('.') + 1);
			if (TLDS.contains(tld)) {
				return true;
			}
			for (String h = host; h.contains("."); h = h.substring(h.indexOf('.') + 1)) {
				if (DOMAINS.contains(h)) {
					return true;
				}
			}
		}
		// Only the host and search terms: paths and other parameters are full of ids that would trip the word list.
		StringBuilder text = new StringBuilder(host == null ? "" : host);
		String query = uri.getRawQuery() == null ? "" : uri.getRawQuery();
		for (String pair : query.split("&")) {
			int eq = pair.indexOf('=');
			if (eq > 0 && SEARCH_PARAMS.contains(pair.substring(0, eq).toLowerCase(Locale.ROOT))) {
				text.append(' ').append(decode(pair.substring(eq + 1)));
			}
		}
		return blockedText(text.toString());
	}

	/** The same address with the search engine's strict safe search forced on (Google, Bing, DuckDuckGo); other URLs unchanged. */
	public static String safeSearch(String url) {
		URI uri;
		try {
			uri = new URI(url);
		} catch (Exception e) {
			return url;
		}
		String host = host(uri);
		if (host == null) {
			return url;
		}
		String path = uri.getRawPath() == null ? "" : uri.getRawPath();
		String param = null;
		if ((host.startsWith("google.") || host.contains(".google.")) && (path.equals("/search") || path.startsWith("/search/"))) {
			param = "safe=active";
		} else if (host.endsWith("bing.com") && path.startsWith("/search")) {
			param = "adlt=strict";
		} else if (host.endsWith("duckduckgo.com") && (path.isEmpty() || path.equals("/"))) {
			param = "kp=1";
		}
		if (param == null) {
			return url;
		}
		String key = param.substring(0, param.indexOf('=') + 1);
		String query = uri.getRawQuery() == null ? "" : uri.getRawQuery();
		StringBuilder q = new StringBuilder();
		for (String pair : query.split("&")) {
			if (!pair.isEmpty() && !pair.startsWith(key)) {
				q.append(q.length() == 0 ? "" : "&").append(pair);
			}
		}
		q.append(q.length() == 0 ? "" : "&").append(param);
		int cut = url.indexOf('?');
		int hash = url.indexOf('#');
		String base = cut >= 0 ? url.substring(0, cut) : hash >= 0 ? url.substring(0, hash) : url;
		return base + "?" + q + (hash >= 0 ? url.substring(hash) : "");
	}

	/** YouTube host: its requests get Google's official "YouTube-Restrict: Strict" header (Restricted Mode). */
	public static boolean youtube(String url) {
		try {
			String host = host(new URI(url));
			return host != null && (host.equals("youtube.com") || host.endsWith(".youtube.com") || host.equals("youtube-nocookie.com")
				|| host.endsWith(".youtube-nocookie.com") || host.equals("youtubei.googleapis.com") || host.equals("youtube.googleapis.com"));
		} catch (Exception e) {
			return false;
		}
	}

	/** Lowercase ASCII host without a trailing dot (punycode for international names), or null. */
	private static String host(URI uri) {
		String host = uri.getHost();
		if (host == null) {
			// URI leaves the host empty for some valid inputs (an underscore in a label); fall back to the raw authority.
			String auth = uri.getRawAuthority();
			if (auth == null) {
				return null;
			}
			host = auth.substring(auth.lastIndexOf('@') + 1);
			int colon = host.lastIndexOf(':');
			if (colon > 0 && !host.endsWith("]")) {
				host = host.substring(0, colon);
			}
		}
		try {
			host = IDN.toASCII(host, IDN.ALLOW_UNASSIGNED);
		} catch (IllegalArgumentException ignored) {
		}
		host = host.toLowerCase(Locale.ROOT);
		while (host.endsWith(".")) {
			host = host.substring(0, host.length() - 1);
		}
		return host.isEmpty() ? null : host;
	}

	private static String decode(String s) {
		try {
			return URLDecoder.decode(s, StandardCharsets.UTF_8);
		} catch (IllegalArgumentException e) {
			return s;
		}
	}

	/** Lowercase with common look-alike characters folded (0 to o, 1 to i, 3 to e, @ to a, ...). */
	private static String fold(String text) {
		StringBuilder sb = new StringBuilder(text.length());
		for (char c : text.toLowerCase(Locale.ROOT).toCharArray()) {
			sb.append(switch (c) {
				case '0' -> 'o';
				case '1', '!', '|' -> 'i';
				case '3' -> 'e';
				case '4', '@' -> 'a';
				case '5', '$' -> 's';
				case '7' -> 't';
				default -> c;
			});
		}
		return sb.toString();
	}

	/** Self-check (run by hand: java ContentFilter.java). */
	public static void main(String[] args) {
		check(blockedText("free P0RN videos"), "leet word");
		check(blockedText("watch pornhub"), "site name");
		check(blockedText("r34 art") && blockedText("1488"), "digit terms");
		check(!blockedText("Essex county history"), "no match inside essex");
		check(!blockedText("minecraft redstone tutorial"), "normal search");
		check(!blockedText("Scunthorpe United"), "scunthorpe");
		check(blockedUrl("https://www.pornhub.com/view"), "domain");
		check(blockedUrl("https://WWW.XVIDEOS.COM./"), "uppercase and trailing dot");
		check(blockedUrl("https://user@pornhub.com/"), "userinfo");
		check(blockedUrl("https://google.com@pornhub.com/"), "userinfo trick");
		check(blockedUrl("https://anything.xxx/"), "tld");
		check(blockedUrl("https://www.google.com/search?q=free+n%75des"), "encoded query");
		check(!blockedUrl("https://www.google.com/search?q=minecraft+builds"), "fine search");
		check(!blockedUrl("https://www.youtube.com/shorts"), "shorts");
		check(!blockedUrl("data:text/html,hi"), "data url");
		check(!blockedUrl("https://example.com/photo/31488123?id=xxx1488"), "ids are not words");
		check(blockedUrl("https://www.youtube.com/results?search_query=n1gger"), "youtube search");
		check(safeSearch("https://www.google.com/search?q=cats").equals("https://www.google.com/search?q=cats&safe=active"), "google");
		check(safeSearch("https://www.google.com/search?q=cats&safe=off").equals("https://www.google.com/search?q=cats&safe=active"), "google off");
		check(safeSearch("https://www.bing.com/search?q=x#top").equals("https://www.bing.com/search?q=x&adlt=strict#top"), "bing");
		check(safeSearch("https://duckduckgo.com/?q=x").equals("https://duckduckgo.com/?q=x&kp=1"), "ddg");
		check(safeSearch("https://example.com/search?q=x").equals("https://example.com/search?q=x"), "other");
		check(youtube("https://m.youtube.com/watch?v=1") && !youtube("https://notyoutube.com/"), "youtube");
		System.out.println("ContentFilter self-check ok");
	}

	private static void check(boolean ok, String what) {
		if (!ok) {
			throw new AssertionError(what);
		}
	}
}
