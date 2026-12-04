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

    private static final long CACHE_TTL_NANOS = 120_000L * 1_000_000L;

    private static final class Resolved {
        final boolean allowed;
        final long at;

        Resolved(boolean allowed, long at) {
            this.allowed = allowed;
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
        if (host == null) return false;
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.isEmpty()) return false;
        if (h.equals("localhost") || h.endsWith(".localhost")) return true;
        // литеральный IPv4, без DNS
        String[] p = h.split("\\.");
        if (p.length == 4) {
            try {
                int a = Integer.parseInt(p[0]);
                int b = Integer.parseInt(p[1]);
                Integer.parseInt(p[2]);
                Integer.parseInt(p[3]);
                return a == 10 || a == 127
                        || (a == 192 && b == 168)
                        || (a == 172 && b >= 16 && b <= 31);
            } catch (NumberFormatException ignored) {
            }
        }
        if (h.contains(":")) {
            // IPv6-литерал: разрешаем только loopback (::1)
            try {
                return InetAddress.getByName(h).isLoopbackAddress();
            } catch (Throwable ignored) {
                return false;
            }
        }
        // имя хоста: из кэша, без DNS на главном потоке
        Resolved r = RESOLVE_CACHE.get(h);
        boolean fresh = r != null && System.nanoTime() - r.at < CACHE_TTL_NANOS;
        if (Looper.myLooper() != null && Looper.myLooper() == Looper.getMainLooper()) {
            if (r != null && (fresh || !r.allowed)) return r.allowed;
            onDnsThread(() -> resolveNow(h));
            return false;
        }
        if (fresh) return r.allowed;
        return resolveNow(h);
    }

    private static boolean resolveNow(String h) {
        boolean ok = false;
        try {
            for (InetAddress a : InetAddress.getAllByName(h)) {
                if (a.isLoopbackAddress() || a.isSiteLocalAddress()) {
                    ok = true;
                    break;
                }
            }
        } catch (Throwable ignored) {
            ok = false;
        }
        RESOLVE_CACHE.put(h, new Resolved(ok, System.nanoTime()));
        return ok;
    }

    /** Человекочитаемый отказ для http:// мимо локальной сети. */
    public static String plainHttpRejection() {
        return L.s("Открытый трафик (http://) разрешён только адресам локальной сети, "
                + "для интернета нужен https://");
    }
}
