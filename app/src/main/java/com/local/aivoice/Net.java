package com.local.aivoice;

import android.os.Looper;

import java.net.InetAddress;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Единая политика открытого трафика. Система (network_security_config) разрешает
 * cleartext для всей сети, потому что Android не умеет диапазоны IP, а локальные
 * LM Studio/Ollama живут в 192.168.*. Поэтому на уровне кода: приложение само
 * ходит по http:// ТОЛЬКО к loopback (127/8, ::1) и приватным IPv4
 * (10/8, 172.16/12, 192.168/16). Наружу, только https.
 */
public final class Net {

    private Net() {}

    /** Итог резолва имени хоста: приватный, публичный или «имя не нашлось». */
    public enum DnsState { PRIVATE, PUBLIC, FAIL }

    private static final long CACHE_TTL_NANOS = 120_000L * 1_000_000L;

    /** Отказ DNS живёт в кэше секунды, а не минуты: сеть вернулась — резолвим заново. */
    private static final long FAIL_TTL_NANOS = 10_000L * 1_000_000L;

    private static final class Resolved {
        final DnsState state;
        final long at;

        Resolved(DnsState state, long at) {
            this.state = state;
            this.at = at;
        }
    }

    private static final ConcurrentHashMap<String, Resolved> RESOLVE_CACHE =
            new ConcurrentHashMap<>();

    private static final ExecutorService DNS_POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "nexus-dns");
        t.setDaemon(true);
        return t;
    });

    /** True, если хосту нужен DNS: не литерал IP и не localhost. */
    public static boolean needsDns(String host) {
        if (host == null) return false;
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.isEmpty()) return false;
        if (h.equals("localhost") || h.endsWith(".localhost")) return false;
        if (h.contains(":")) return false;
        String[] p = h.split("\\.");
        if (p.length == 4) {
            try {
                Integer.parseInt(p[0]);
                Integer.parseInt(p[1]);
                Integer.parseInt(p[2]);
                Integer.parseInt(p[3]);
                return false;
            } catch (NumberFormatException e) {
                return true;
            }
        }
        return true;
    }

    /** Запускает задачу на фоновом потоке: DNS-резолв на главном запрещён Android. */
    public static void onDnsThread(Runnable r) {
        try {
            DNS_POOL.execute(() -> {
                try {
                    r.run();
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    /**
     * http:// разрешён только loopback и приватным адресам. Литералы IP и
     * localhost проверяются сразу, без DNS. Имя хоста (.local, .lan) требует
     * резолва: на главном потоке он запрещён, поэтому там ответ берётся из
     * кэша (TTL 2 минуты), а свежий резолв уходит в фоновый поток — повторный
     * вызов уже увидит результат. Полный резолв до отправки запроса делает
     * {@code LlmClient.checkUrl} на фоновом потоке.
     */
    public static boolean isPlainHttpAllowed(String host) {
        return classify(host) == DnsState.PRIVATE;
    }

    /** Классификация хоста с учётом кэша и запрета DNS на главном потоке. */
    public static DnsState classify(String host) {
        if (host == null) return DnsState.FAIL;
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.isEmpty()) return DnsState.FAIL;
        if (h.equals("localhost") || h.endsWith(".localhost")) return DnsState.PRIVATE;
        // литеральный IPv4, без DNS
        String[] p = h.split("\\.");
        if (p.length == 4) {
            try {
                int a = Integer.parseInt(p[0]);
                int b = Integer.parseInt(p[1]);
                Integer.parseInt(p[2]);
                Integer.parseInt(p[3]);
                boolean priv = a == 10 || a == 127
                        || (a == 192 && b == 168)
                        || (a == 172 && b >= 16 && b <= 31);
                return priv ? DnsState.PRIVATE : DnsState.PUBLIC;
            } catch (NumberFormatException ignored) {
            }
        }
        if (h.contains(":")) {
            // IPv6-литерал: разрешаем только loopback (::1)
            try {
                return InetAddress.getByName(h).isLoopbackAddress()
                        ? DnsState.PRIVATE : DnsState.PUBLIC;
            } catch (Throwable ignored) {
                return DnsState.FAIL;
            }
        }
        // имя хоста: из кэша, без DNS на главном потоке
        Resolved r = RESOLVE_CACHE.get(h);
        if (Looper.myLooper() != null && Looper.myLooper() == Looper.getMainLooper()) {
            // как и раньше: на главном верим только свежему кэшу,
            // просроченный резолв запускаем заново и пока отказываем
            if (r != null && fresh(r)) {
                onDnsThread(() -> refresh(h));
                return r.state;
            }
            onDnsThread(() -> resolveNow(h));
            return DnsState.FAIL;
        }
        if (r != null && fresh(r)) return r.state;
        return resolveNow(h);
    }

    private static boolean fresh(Resolved r) {
        return System.nanoTime() - r.at < ttlFor(r.state);
    }

    private static long ttlFor(DnsState state) {
        return state == DnsState.FAIL ? FAIL_TTL_NANOS : CACHE_TTL_NANOS;
    }

    /** Свежий резолв в кэш, без изменения смысла: вернуть прошлое состояние. */
    private static void refresh(String h) {
        resolveNow(h);
    }

    private static DnsState resolveNow(String h) {
        DnsState st = DnsState.FAIL;
        try {
            for (InetAddress a : InetAddress.getAllByName(h)) {
                if (a.isLoopbackAddress() || a.isSiteLocalAddress()) {
                    st = DnsState.PRIVATE;
                    break;
                }
                st = DnsState.PUBLIC;
            }
        } catch (Throwable ignored) {
            st = DnsState.FAIL;
        }
        RESOLVE_CACHE.put(h, new Resolved(st, System.nanoTime()));
        return st;
    }

    /** Задаёт состояние резолва напрямую (тесты). */
    static void putResolveState(String host, DnsState state) {
        RESOLVE_CACHE.put(host.trim().toLowerCase(Locale.ROOT),
                new Resolved(state, System.nanoTime()));
    }

    /** Локальный/зарезервированный адрес с точки зрения SSRF. */
    public static boolean isLocalIp(java.net.InetAddress a) {
        return a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                || a.isSiteLocalAddress() || a.isMulticastAddress();
    }

    /**
     * Проверка на уровне соединения: IP уже выбран, запрос ещё не отправлен,
     * значит ключ или текст не уйдут на адрес, который политика запрещает.
     * Закрывает DNS-rebinding между проверкой адреса (insecureUrl, checkUrl)
     * и самой отправкой: OkHttp резолвит имя заново, но соединение проходит
     * через этот guard. Reject-роуты (другие записи DNS) перебираются дальше.
     */
    public static okhttp3.Interceptor httpGuard() {
        return chain -> {
            okhttp3.Request req = chain.request();
            if (!"http".equalsIgnoreCase(req.url().scheme())) return chain.proceed(req);
            InetAddress ip = ipOf(chain);
            if (ip == null || !(ip.isLoopbackAddress() || ip.isSiteLocalAddress())) {
                throw new java.io.IOException(plainHttpRejection(req.url().host()));
            }
            return chain.proceed(req);
        };
    }

    /** Наружные выборки (web_search, open_url): сервер обязан быть публичным. */
    public static okhttp3.Interceptor publicGuard() {
        return chain -> {
            okhttp3.Request req = chain.request();
            InetAddress ip = ipOf(chain);
            if (ip == null || isLocalIp(ip)) {
                throw new java.io.IOException(L.s("Сервер «%s» оказался локальным адресом, "
                        + "такой ходить не буду.", req.url().host()));
            }
            return chain.proceed(req);
        };
    }

    private static InetAddress ipOf(okhttp3.Interceptor.Chain chain) {
        try {
            okhttp3.Connection c = chain.connection();
            return c != null && c.socket() != null ? c.socket().getInetAddress() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Человекочитаемый отказ для http:// мимо локальной сети. */
    public static String plainHttpRejection() {
        return L.s("Открытый трафик (http://) разрешён только адресам локальной сети, "
                + "для интернета нужен https://");
    }

    /** Отказ с диагнозом: «имя не резолвится» отличается от «не локальная сеть». */
    public static String plainHttpRejection(String host) {
        if (host != null && needsDns(host)) {
            String h = host.trim().toLowerCase(Locale.ROOT);
            Resolved r = RESOLVE_CACHE.get(h);
            if (r != null && r.state == DnsState.FAIL && System.nanoTime() - r.at < FAIL_TTL_NANOS) {
                return L.s("Не нашёл сервер «%s»: имя не резолвится. Проверь сеть и адрес в настройках.", h);
            }
        }
        return plainHttpRejection();
    }
}
