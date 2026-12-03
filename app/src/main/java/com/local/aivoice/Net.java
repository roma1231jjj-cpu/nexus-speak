package com.local.aivoice;

import android.os.Looper;

import java.net.InetAddress;

/**
 * Единая политика открытого трафика. Система (network_security_config) разрешает
 * cleartext для всей сети, потому что Android не умеет диапазоны IP, а локальные
 * LM Studio/Ollama живут в 192.168.*. Поэтому на уровне кода: приложение само
 * ходит по http:// ТОЛЬКО к loopback (127/8, ::1) и приватным IPv4
 * (10/8, 172.16/12, 192.168/16). Наружу — только https.
 */
public final class Net {

    private Net() {}

    /**
     * http:// разрешён только loopback и приватным адресам. Хост резолвится
     * через InetAddress — имя, указывающее на частный адрес, тоже проходит.
     * На главном потоке DNS-резолв запрещён Android: там имя хоста (не литерал
     * IP) даёт отказ; полную проверку перед самим запросом делает фоновый поток.
     */
    public static boolean isPlainHttpAllowed(String host) {
        if (host == null) return false;
        String h = host.trim().toLowerCase(java.util.Locale.ROOT);
        if (h.isEmpty()) return false;
        if (h.equals("localhost") || h.endsWith(".localhost")) return true;
        // литеральный IPv4 — без DNS
        String[] p = h.split("\\.");
        if (p.length == 4) {
            try {
                int a = Integer.parseInt(p[0]);
                int b = Integer.parseInt(p[1]);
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
        // имя хоста: резолв недопустим на главном потоке
        if (Looper.myLooper() != null && Looper.myLooper() == Looper.getMainLooper()) {
            return false;
        }
        try {
            for (InetAddress a : InetAddress.getAllByName(h)) {
                if (a.isLoopbackAddress() || a.isSiteLocalAddress()) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** Человекочитаемый отказ для http:// мимо локальной сети. */
    public static String plainHttpRejection() {
        return L.s("Открытый трафик (http://) разрешён только адресам локальной сети "
                + "— для интернета нужен https://");
    }
}
