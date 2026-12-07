package com.local.aivoice;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class LlmClient {
    /** Cancels the HTTP call and suppresses callbacks that arrive after barge-in. */
    public static final class CancelToken {
        private volatile boolean cancelled;
        private volatile Call call;

        public void cancel() {
            cancelled = true;
            Call c = call;
            if (c != null) {
                try { c.cancel(); } catch (Throwable ignored) {}
            }
        }

        public boolean isCancelled() { return cancelled; }

        private void attach(Call c) {
            call = c;
            if (cancelled) {
                try { c.cancel(); } catch (Throwable ignored) {}
            }
        }
    }

    /** usage + model of the completed call; CostTracker.add keeps the last one */
    public static final class Usage {
        public final String model;
        public final int prompt;
        public final int completion;

        Usage(String model, int prompt, int completion) {
            this.model = model;
            this.prompt = prompt;
            this.completion = completion;
        }
    }

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            // политика на уровне соединения: http только в локальную сеть,
            // проверка по фактическому IP закрывает DNS-rebinding между
            // проверкой адреса и отправкой ключа
            .addNetworkInterceptor(Net.httpGuard())
            .build();

    /** Общий клиент с общим пулом соединений: производные клики через newBuilder() пул не плодят. */
    public static OkHttpClient http() {
        return CLIENT;
    }

    /** Один пул потоков на все LLM-запросы вместо потока на каждый вызов. */
    private static final java.util.concurrent.ExecutorService POOL =
            Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "nexus-http");
                t.setDaemon(true);
                return t;
            });

    public interface Callback {
        void onResult(String text, String error);
        /** Usage of this exact call, delivered before onResult. */
        default void onUsage(Usage usage) {}
    }

    /** streaming callback: partial text arrives as it is generated */
    public interface StreamCb {
        void onDelta(String chunk);
        void onDone(String fullText, String error);
        /** Usage of this exact call; may arrive more than once, last one wins. */
        default void onUsage(Usage usage) {}
    }

    /** messages: [role, content] pairs, oldest first; sends as-is (system added separately) */
    public static void chat(String url, String key, String model, String systemPrompt,
                            List<String[]> messages, Callback cb) {
        doChat(url, key, model, systemPrompt, messages, null, cb, null);
    }

    public static void chat(String url, String key, String model, String systemPrompt,
                            List<String[]> messages, Callback cb, CancelToken token) {
        doChat(url, key, model, systemPrompt, messages, null, guard(cb, token), token);
    }

    /** vision: last user message content should be plain text; imageDataUrl optional */
    public static void chatVision(String url, String key, String model, String systemPrompt,
                                  List<String[]> messages, String imageDataUrl, Callback cb) {
        doChat(url, key, model, systemPrompt, messages, imageDataUrl, cb, null);
    }

    public static void chatVision(String url, String key, String model, String systemPrompt,
                                  List<String[]> messages, String imageDataUrl, Callback cb,
                                  CancelToken token) {
        doChat(url, key, model, systemPrompt, messages, imageDataUrl, guard(cb, token), token);
    }

    private static Callback guard(Callback cb, CancelToken token) {
        if (token == null) return cb;
        return new Callback() {
            @Override public void onResult(String text, String error) {
                if (!token.isCancelled()) cb.onResult(text, error);
            }
            @Override public void onUsage(Usage usage) {
                if (!token.isCancelled()) cb.onUsage(usage);
            }
        };
    }

    /**
     * Открытый HTTP допустим только для локальной сети, иначе ключ уйдёт в эфир.
     *
     * Адрес разбирается как URI, а не как строка: иначе запись вида
     * http://10.0.0.1:80@evil.com проходила проверку «начинается с частного IP»,
     * хотя реальным хостом был evil.com. Разбор URI плюс запрет userinfo
     * закрывают такие адреса, а также IPv6 и нестандартные порты.
     * Диапазоны и резолв хоста, общий метод {@link Net#isPlainHttpAllowed}.
     */
    public static String insecureUrl(String url) {
        String raw = url == null ? "" : url.trim();
        if (raw.isEmpty()) return null;
        String scheme;
        String host;
        String authority;
        try {
            java.net.URI uri = new java.net.URI(raw);
            scheme = uri.getScheme();
            authority = uri.getRawAuthority();
            host = uri.getHost();
        } catch (Exception e) {
            return L.s("Адрес провайдера выглядит битым, нужен вид https://host/api/v1");
        }
        if (scheme == null || !(scheme.equalsIgnoreCase("http")
                || scheme.equalsIgnoreCase("https"))) {
            return L.s("Адрес провайдера должен начинаться с https:// или http://");
        }
        if (host == null || host.isEmpty()) {
            return L.s("В адресе не выделяется хост, нужен вид https://host/api/v1");
        }
        if (authority != null && authority.contains("@")) {
            return L.s("В адресе есть логин или пароль (…@host), такие адреса не принимаю.");
        }
        // https защищает канал до любого хоста; дальше проверяем только http.
        if (scheme.equalsIgnoreCase("https")) return null;
        // единая политика: http, только loopback и частные IPv4, хост резолвится
        if (!Net.isPlainHttpAllowed(host)) return Net.plainHttpRejection(host);
        return null;
    }

    /** Асинхронный результат проверки адреса: null, ошибок нет. */
    public interface UrlCheck {
        void onResult(String error);
    }

    /**
     * Проверка адреса перед отправкой ключа. Имя хоста резолвится на
     * фоновом потоке (DNS на главном запрещён Android), литералы IP,
     * localhost и https проверяются сразу, без DNS-потока. Результат
     * всегда приходит на главном потоке: колбэк меняет UI.
     */
    public static void checkUrl(String url, UrlCheck cb) {
        String raw = url == null ? "" : url.trim();
        UrlCheck main = err -> new android.os.Handler(android.os.Looper.getMainLooper())
                .post(() -> cb.onResult(err));
        String scheme = null;
        String host = null;
        try {
            java.net.URI uri = new java.net.URI(raw);
            scheme = uri.getScheme();
            host = uri.getHost();
        } catch (Exception e) {
            // insecureUrl ещё раз объяснит, что с адресом не так
        }
        if (scheme != null && scheme.equalsIgnoreCase("https")) {
            // https защищает канал до любого хоста, DNS для политики не нужен:
            // один медленный резолв не должен задерживать остальные проверки
            main.onResult(insecureUrl(raw));
            return;
        }
        if (host == null || !Net.needsDns(host)) {
            main.onResult(insecureUrl(raw));
            return;
        }
        Net.onDnsThread(() -> main.onResult(insecureUrl(raw)));
    }

    private static int safeSize(List<String[]> messages) {
        return messages == null ? 0 : messages.size();
    }

    /** Some providers send content:null or an array of text parts instead of a string. */
    private static String messageText(JSONObject message) {
        if (message == null) return "";
        Object raw = message.opt("content");
        if (raw instanceof String) return (String) raw;
        if (raw instanceof JSONArray) {
            StringBuilder sb = new StringBuilder();
            JSONArray parts = (JSONArray) raw;
            for (int i = 0; i < parts.length(); i++) {
                Object p = parts.opt(i);
                if (p instanceof String) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append((String) p);
                } else if (p instanceof JSONObject) {
                    String t = ((JSONObject) p).optString("text", "");
                    if (!t.isEmpty()) {
                        if (sb.length() > 0) sb.append('\n');
                        sb.append(t);
                    }
                }
            }
            return sb.toString();
        }
        return "";
    }

    /** понятная ошибка вместо «HTTP 401» когда провайдер вообще не настроен */
    public static String notConfigured(String url, String key, String model) {
        if (url == null || url.trim().isEmpty())
            return L.s("Провайдер не выбран. Настройки → «Выбрать провайдера».");
        if (key == null || key.trim().isEmpty())
            return L.s("Нет API-ключа. Настройки → вставь ключ провайдера.");
        if (model == null || model.trim().isEmpty())
            return L.s("Модель не выбрана. Настройки → «Модель для ответов».");
        return null;
    }

    /** технические исключения превращаем в человеческий текст */
    public static String friendly(String err) {
        if (err == null) return null;
        String e = err.toLowerCase(java.util.Locale.ROOT);
        if (e.contains("expected url scheme") || e.contains("illegalargumentexception"))
            return L.s("Адрес провайдера выглядит битым. Настройки → «API» → вставь адрес заново "
                    + "(например https://polza.ai/api/v1).");
        if (e.contains("unable to resolve host") || e.contains("unknownhost"))
            return L.s("Не нашёл сервер провайдера. Проверь интернет и адрес в настройках.");
        if (e.contains("timeout") || e.contains("timed out"))
            return L.s("Провайдер не ответил вовремя. Попробуй ещё раз.");
        if (e.contains("connection refused") || e.contains("failed to connect"))
            return L.s("Сервер провайдера не отвечает. Проверь адрес в настройках.");
        return null;
    }

    /** короткая расшифровка частых кодов */
    public static String hint(int code) {
        switch (code) {
            case 400: return "провайдер отверг запрос, чаще всего неверная или пустая модель";
            case 401: return "неверный API-ключ";
            case 403: return "ключ без доступа к этой модели";
            case 404: return "неверный адрес провайдера";
            case 429: return "лимит запросов, попробуй позже";
            case 500: case 502: case 503: return "ошибка на стороне провайдера";
            default: return null;
        }
    }

    private static void doChat(String url, String key, String model, String systemPrompt,
                               List<String[]> messages, String imageDataUrl, Callback cb,
                               CancelToken token) {
        final String fUrl = url == null ? "" : url.trim();
        final String fKey = key == null ? "" : key.trim();
        final String fModel = model == null ? "" : model.trim();
        POOL.execute(() -> {
            try {
                if (token != null && token.isCancelled()) return;
                String bad = insecureUrl(fUrl);
                if (bad != null) { post(cb, null, bad); return; }
                JSONObject body = new JSONObject();
                body.put("model", fModel);
                body.put("stream", false);
                JSONArray msgs = new JSONArray();
                if (systemPrompt != null && !systemPrompt.trim().isEmpty()) {
                    msgs.put(new JSONObject().put("role", "system").put("content", systemPrompt));
                }
                for (int mi = 0; mi < safeSize(messages); mi++) {
                    String[] m = messages.get(mi);
                    if (m == null || m.length < 2) continue;
                    String role = m[0] == null || m[0].trim().isEmpty() ? "user" : m[0];
                    String text = m[1] == null ? "" : m[1];
                    if (imageDataUrl != null && "user".equals(role) && mi == safeSize(messages) - 1) {
                        JSONArray content = new JSONArray();
                        content.put(new JSONObject()
                                .put("type", "image_url")
                                .put("image_url", new JSONObject().put("url", imageDataUrl)));
                        content.put(new JSONObject().put("type", "text").put("text", text));
                        msgs.put(new JSONObject().put("role", "user").put("content", content));
                    } else {
                        msgs.put(new JSONObject().put("role", role).put("content", text));
                    }
                }
                body.put("messages", msgs);

                Request req = new Request.Builder()
                        .url(trimUrl(fUrl) + "/chat/completions")
                        .header("Authorization", "Bearer " + fKey)
                        .post(RequestBody.create(body.toString(),
                                MediaType.parse("application/json; charset=utf-8")))
                        .build();

                Call call = CLIENT.newCall(req);
                if (token != null) token.attach(call);
                try (Response resp = call.execute()) {
                    if (!resp.isSuccessful()) {
                        String detail = "";
                        try {
                            detail = resp.body() != null ? resp.body().string() : "";
                        } catch (Throwable ignored) {
                        }
                        String err = "HTTP " + resp.code() + " (" + scrub(trimUrl(fUrl))
                                + "/chat/completions, модель «" + fModel + "»)";
                        String h = hint(resp.code());
                        if (h != null) err += "\n" + h;
                        if (!detail.isEmpty()) err += "\n" + abbrev(detail);
                        post(cb, null, err);
                        return;
                    }
                    String json = resp.body() != null ? resp.body().string() : "";
                    JSONObject root = new JSONObject(json);
                    JSONArray choices = root.optJSONArray("choices");
                    if (choices == null || choices.length() == 0) {
                        post(cb, null, "Провайдер вернул ответ без choices, проверь адрес и модель.");
                        return;
                    }
                    JSONObject msg = choices.optJSONObject(0) == null ? null
                            : choices.optJSONObject(0).optJSONObject("message");
                    String content = messageText(msg);
                    try {
                        JSONObject u = root.optJSONObject("usage");
                        if (u != null) {
                            Usage usage = new Usage(fModel, u.optInt("prompt_tokens", -1),
                                    u.optInt("completion_tokens", -1));
                            cb.onUsage(usage);
                        }
                    } catch (Exception ignored) {
                    }
                    post(cb, content.trim(), null);
                }
            } catch (Exception e) {
                post(cb, null, friendly(String.valueOf(e)) != null ? friendly(String.valueOf(e)) : abbrev(String.valueOf(e)));
            }
        });
    }

    /**
     * Same request as chat() but with stream=true. Deltas are delivered on the
     * main thread; onDone carries the whole text (or an error).
     */
    public static void chatStream(String url, String key, String model, String systemPrompt,
                                  List<String[]> messages, StreamCb cb) {
        chatStream(url, key, model, systemPrompt, messages, cb, null);
    }

    public static void chatStream(String url, String key, String model, String systemPrompt,
                                  List<String[]> messages, StreamCb cb, CancelToken token) {
        streamOnce(url, key, model, systemPrompt, messages, null, guard(cb, token), token);
    }

    public static void chatStreamVision(String url, String key, String model, String systemPrompt,
                                        List<String[]> messages, String imageDataUrl, StreamCb cb) {
        chatStreamVision(url, key, model, systemPrompt, messages, imageDataUrl, cb, null);
    }

    public static void chatStreamVision(String url, String key, String model, String systemPrompt,
                                        List<String[]> messages, String imageDataUrl, StreamCb cb,
                                        CancelToken token) {
        streamOnce(url, key, model, systemPrompt, messages, imageDataUrl, guard(cb, token), token);
    }

    private static StreamCb guard(StreamCb cb, CancelToken token) {
        if (token == null) return cb;
        return new StreamCb() {
            @Override public void onDelta(String chunk) {
                if (!token.isCancelled()) cb.onDelta(chunk);
            }
            @Override public void onDone(String fullText, String error) {
                if (!token.isCancelled()) cb.onDone(fullText, error);
            }
            @Override public void onUsage(Usage usage) {
                if (!token.isCancelled()) cb.onUsage(usage);
            }
        };
    }

    /** One streaming attempt. The retry flag is internal: only a failed SSE handshake
     *  is retried non-streaming, and never after text has already been delivered. */
    private static void streamOnce(String url, String key, String model, String systemPrompt,
                                   List<String[]> messages, String imageDataUrl, StreamCb cb,
                                   CancelToken token) {
        final String fUrl = url == null ? "" : url.trim();
        final String fKey = key == null ? "" : key.trim();
        final String fModel = model == null ? "" : model.trim();
        POOL.execute(() -> {
            StringBuilder full = new StringBuilder();
            try {
                if (token != null && token.isCancelled()) return;
                String bad = insecureUrl(fUrl);
                if (bad != null) { postStream(cb, null, bad); return; }
                JSONObject body = new JSONObject();
                body.put("model", fModel);
                body.put("stream", true);
                // просим провайдера прислать usage последним событием, иначе расход не считается
                body.put("stream_options", new JSONObject().put("include_usage", true));
                JSONArray msgs = new JSONArray();
                if (systemPrompt != null && !systemPrompt.trim().isEmpty()) {
                    msgs.put(new JSONObject().put("role", "system").put("content", systemPrompt));
                }
                for (int mi = 0; mi < safeSize(messages); mi++) {
                    String[] m = messages.get(mi);
                    if (m == null || m.length < 2) continue;
                    String role = m[0] == null || m[0].trim().isEmpty() ? "user" : m[0];
                    String text = m[1] == null ? "" : m[1];
                    if (imageDataUrl != null && "user".equals(role) && mi == safeSize(messages) - 1) {
                        JSONArray content = new JSONArray();
                        content.put(new JSONObject().put("type", "image_url")
                                .put("image_url", new JSONObject().put("url", imageDataUrl)));
                        content.put(new JSONObject().put("type", "text").put("text", text));
                        msgs.put(new JSONObject().put("role", "user").put("content", content));
                    } else {
                        msgs.put(new JSONObject().put("role", role).put("content", text));
                    }
                }
                body.put("messages", msgs);

                Request req = new Request.Builder()
                        .url(trimUrl(fUrl) + "/chat/completions")
                        .header("Authorization", "Bearer " + fKey)
                        .header("Accept", "text/event-stream")
                        .post(RequestBody.create(body.toString(),
                                MediaType.parse("application/json; charset=utf-8")))
                        .build();

                Call call = CLIENT.newCall(req);
                if (token != null) token.attach(call);
                try (Response resp = call.execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) {
                        String err = "HTTP " + resp.code();
                        if (resp.body() != null) err += ": " + abbrev(resp.body().string());
                        if (sseFallbackAllowed(resp.code())) {
                            // Провайдер не умеет SSE, только такой отказ
                            // оправдывает второй запрос. На 401/403/429/5xx и
                            // таймаутах повтор только удваивал расход.
                            chat(url, key, model, systemPrompt, messages,
                                    (t, e2) -> postStream(cb, t, e2), token);
                            return;
                        }
                        postStream(cb, null, abbrev(err));
                        return;
                    }
                    java.io.BufferedReader r = new java.io.BufferedReader(
                            new java.io.InputStreamReader(resp.body().byteStream(),
                                    java.nio.charset.StandardCharsets.UTF_8));
                    String line;
                    boolean sawEvent = false;
                    while ((line = r.readLine()) != null) {
                        if (token != null && token.isCancelled()) return;
                        line = line.trim();
                        if (!line.startsWith("data:")) continue;
                        sawEvent = true;
                        String data = line.substring(5).trim();
                        if (data.isEmpty() || "[DONE]".equals(data)) continue;
                        try {
                            JSONObject o = new JSONObject(data);
                            JSONObject u = o.optJSONObject("usage");
                            if (u != null) {
                                Usage usage = new Usage(fModel, u.optInt("prompt_tokens", -1),
                                        u.optInt("completion_tokens", -1));
                                cb.onUsage(usage);
                            }
                            JSONArray ch = o.optJSONArray("choices");
                            if (ch == null || ch.length() == 0) continue;
                            JSONObject delta = ch.getJSONObject(0).optJSONObject("delta");
                            if (delta == null) continue;
                            if (delta.isNull("content")) continue;
                            Object raw = delta.opt("content");
                            String piece = raw instanceof String ? (String) raw : "";
                            if (piece.isEmpty() || "null".equals(piece)) continue;
                            full.append(piece);
                            final String p = piece;
                            new android.os.Handler(android.os.Looper.getMainLooper())
                                    .post(() -> cb.onDelta(p));
                        } catch (Exception ignored) {
                        }
                    }
                    String out = full.toString().trim();
                    if (out.isEmpty()) {
                        if (!sawEvent) {
                            // Совсем не потоковый ответ (провайдер вернул JSON
                            // вместо SSE), один обычный запрос вместо тишины.
                            chat(url, key, model, systemPrompt, messages,
                                    (t, e2) -> postStream(cb, t, e2), token);
                            return;
                        }
                        postStream(cb, null, "пустой потоковый ответ");
                        return;
                    }
                    postStream(cb, out, null);
                }
            } catch (org.json.JSONException e) {
                // Битая разметка ответа: провайдер ответил не тем, чем обещал.
                // Если часть текста уже ушла в озвучку, второй запрос дал бы
                // дубль, сообщаем об ошибке, не переспрашивая модель.
                if (full.length() == 0) {
                    chat(url, key, model, systemPrompt, messages,
                            (t, e2) -> postStream(cb, t, e2), token);
                } else {
                    postStream(cb, null, abbrev(String.valueOf(e)));
                }
            } catch (Exception e) {
                // Сеть, таймаут, TLS, повтор не поможет, только спишет деньги.
                postStream(cb, null, LlmClient.friendly(String.valueOf(e)) != null
                        ? LlmClient.friendly(String.valueOf(e))
                        : abbrev(String.valueOf(e)));
            }
        });
    }

    /** Только эти ответы означают «провайдер не понимает stream», а не отказ доступа. */
    private static boolean sseFallbackAllowed(int code) {
        return code == 400 || code == 404 || code == 405 || code == 415 || code == 501;
    }

    private static void postStream(StreamCb cb, String text, String err) {
        new android.os.Handler(android.os.Looper.getMainLooper())
                .post(() -> cb.onDone(text, err));
    }

    /** в журнал и на экран не должно попадать содержимое query-строки:
     *  туда нередко пишут персональный текст, а исключение OkHttp
     *  умеет тащить весь URL целиком. */
    private static String scrub(String s) {
        if (s == null || s.indexOf('?') < 0) return s;
        return s.replaceAll("(https?://[^\\s)\"']+?)\\?[^\\s)\"']+", "$1");
    }

    private static String abbrev(String s) {
        return (s == null ? "" : scrub(s)).length() > 400
                ? scrub(s).substring(0, 400) : scrub(s);
    }

    private static String trimUrl(String u) {
        u = u.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    private static void post(Callback cb, String text, String err) {
        new android.os.Handler(android.os.Looper.getMainLooper())
                .post(() -> cb.onResult(text, err));
    }
}