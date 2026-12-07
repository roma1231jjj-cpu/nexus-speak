package com.local.aivoice;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Web access for the assistant: DuckDuckGo search + page reading. */
public final class WebTools {
    private static final int MAX_BODY = 1_000_000;
    /** Пул и политика общие с LlmClient, таймауты свои. */
    private static final OkHttpClient HTTP = com.local.aivoice.LlmClient.http().newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            // rebinding уже после validate(): IP проверяется на соединении
            .addNetworkInterceptor(Net.publicGuard())
            .build();

    private WebTools() {}

    /** Returns top results as "title | url | snippet" lines. */
    public static String search(String query) {
        try {
            String html = get("https://lite.duckduckgo.com/lite/?q=" +
                    java.net.URLEncoder.encode(query, "UTF-8"));
            List<String[]> out = new ArrayList<>();
            Matcher m = Pattern.compile(
                    "<a rel=\"nofollow\" href=\"([^\"]+)\" class='result-link'>(.*?)</a>",
                    Pattern.DOTALL).matcher(html);
            Matcher s = Pattern.compile(
                    "class='result-snippet'>(.*?)</td>", Pattern.DOTALL).matcher(html);
            List<String> snippets = new ArrayList<>();
            while (s.find()) snippets.add(strip(s.group(1)));
            int i = 0;
            while (m.find() && out.size() < 5) {
                String url = m.group(1);
                String title = strip(m.group(2));
                String snip = i < snippets.size() ? snippets.get(i) : "";
                i++;
                if (title.isEmpty()) continue;
                out.add(new String[]{title, url, snip});
            }
            if (out.isEmpty()) return "Ничего не найдено в поиске.";
            StringBuilder sb = new StringBuilder();
            for (int j = 0; j < out.size(); j++) {
                sb.append(j + 1).append(". ").append(out.get(j)[0]).append(" | ")
                        .append(out.get(j)[1]).append(" | ").append(out.get(j)[2]).append("\n");
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return "Ошибка поиска: " + e.getMessage();
        }
    }

    /** Fetches a page and returns readable text (limit ~4000 chars). */
    public static String openUrl(String url) {
        try {
            String raw = url == null ? "" : url.trim();
            String low = raw.toLowerCase(java.util.Locale.ROOT);
            if (low.startsWith("intent:") || low.startsWith("javascript:")
                    || low.startsWith("data:") || low.startsWith("file:")) {
                return "Такую ссылку открывать не буду.";
            }
            if (!low.startsWith("http://") && !low.startsWith("https://")) raw = "https://" + raw;
            String html = get(raw);
            String text = strip(html);
            text = text.replaceAll("\\n{3,}", "\n\n").trim();
            if (text.length() > 4000) text = text.substring(0, 4000) + " …(обрезано)";
            return text;
        } catch (Exception e) {
            return "Ошибка открытия страницы: " + e.getMessage();
        }
    }

    private static String get(String url) throws Exception {
        String next = url;
        for (int hop = 0; hop < 4; hop++) {
            validate(next);
            Request req = new Request.Builder().url(next)
                    .header("User-Agent", "NexusSpeak/1.10.11 (Android)")
                    .build();
            try (Response r = HTTP.newCall(req).execute()) {
                int code = r.code();
                if (code >= 300 && code < 400) {
                    String location = r.header("Location");
                    if (location == null || location.trim().isEmpty()) {
                        throw new Exception("редирект без адреса");
                    }
                    HttpUrl base = HttpUrl.parse(next);
                    HttpUrl resolved = base == null ? null : base.resolve(location);
                    if (resolved == null) throw new Exception("битый редирект");
                    next = resolved.toString();
                    continue;
                }
                if (!r.isSuccessful()) throw new Exception("HTTP " + code);
                if (r.body() == null) return "";
                try (InputStream in = r.body().byteStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (out.size() + n > MAX_BODY) {
                            out.write(buf, 0, MAX_BODY - out.size());
                            break;
                        }
                        out.write(buf, 0, n);
                    }
                    return out.toString("UTF-8");
                }
            }
        }
        throw new Exception("слишком много редиректов");
    }

    /**
     * SSRRF-политика: по http:// доступны только loopback и частные IPv4
     * (локальные серверы), всё остальное, только по https. Для https держим
     * прежний запрет локальных/зарезервированных адресов.
     */
    private static void validate(String url) throws Exception {
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null) throw new Exception("битый адрес");
        String scheme = parsed.scheme().toLowerCase(java.util.Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new Exception("разрешены только http и https");
        }
        if (!parsed.username().isEmpty() || !parsed.password().isEmpty()) {
            throw new Exception("ссылка содержит логин");
        }
        String host = parsed.host().toLowerCase(java.util.Locale.ROOT);
        if ("http".equals(scheme)) {
            if (!Net.isPlainHttpAllowed(host)) {
                throw new Exception("по http:// доступны только адреса локальной сети, "
                        + "для интернета используйте https://");
            }
            return;
        }
        for (InetAddress a : InetAddress.getAllByName(host)) {
            if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                    || a.isSiteLocalAddress() || a.isMulticastAddress()) {
                throw new Exception("локальные адреса запрещены");
            }
            byte[] b = a.getAddress();
            if (b.length == 4) {
                int first = b[0] & 0xff, second = b[1] & 0xff;
                if (first == 0 || (first == 100 && second >= 64 && second <= 127)
                        || (first == 169 && second == 254)) {
                    throw new Exception("локальные адреса запрещены");
                }
            } else if (b.length == 16 && (b[0] & 0xfe) == 0xfc) {
                throw new Exception("локальные адреса запрещены"); // IPv6 unique-local fc00::/7
            }
        }
    }

    private static String strip(String html) {
        html = html.replaceAll("(?s)<script.*?</script>", " ")
                .replaceAll("(?s)<style.*?</style>", " ")
                .replaceAll("(?s)<[^>]+>", " ")
                .replace("&nbsp;", " ").replace("&amp;", "&")
                .replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&lt;", "<").replace("&gt;", ">");
        return html.replaceAll("[ \\t]{2,}", " ").trim();
    }
}