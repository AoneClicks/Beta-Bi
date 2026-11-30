package com.confluencia.pro;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/*
 * Modo FEED EXACTO: lector del flujo de precios de Pocket Option (portado de feed.py y
 * candles.py de tu bot de PC). Java puro, sin Android, para poder probarlo en PC.
 */

/** Mini lector JSON (objetos → Map, listas → List, números → Double). */
final class Json {
    private final String s; private int i;
    private Json(String s) { this.s = s; }
    static Object parse(String s) {
        Json j = new Json(s);
        j.ws();
        Object v = j.val();
        return v;
    }
    private void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }
    private Object val() {
        ws();
        if (i >= s.length()) throw new IllegalArgumentException("fin");
        char c = s.charAt(i);
        if (c == '{') return obj();
        if (c == '[') return arr();
        if (c == '"') return str();
        if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
        if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
        if (s.startsWith("null", i)) { i += 4; return null; }
        return num();
    }
    private Map<String, Object> obj() {
        Map<String, Object> m = new HashMap<>();
        i++; ws();
        if (s.charAt(i) == '}') { i++; return m; }
        while (true) {
            ws(); String k = str(); ws();
            if (s.charAt(i) != ':') throw new IllegalArgumentException(":");
            i++;
            m.put(k, val()); ws();
            char c = s.charAt(i++);
            if (c == '}') return m;
            if (c != ',') throw new IllegalArgumentException(",");
        }
    }
    private List<Object> arr() {
        List<Object> a = new ArrayList<>();
        i++; ws();
        if (s.charAt(i) == ']') { i++; return a; }
        while (true) {
            a.add(val()); ws();
            char c = s.charAt(i++);
            if (c == ']') return a;
            if (c != ',') throw new IllegalArgumentException(",");
        }
    }
    private String str() {
        if (s.charAt(i) != '"') throw new IllegalArgumentException("\"");
        StringBuilder b = new StringBuilder();
        i++;
        while (true) {
            char c = s.charAt(i++);
            if (c == '"') return b.toString();
            if (c == '\\') {
                char e = s.charAt(i++);
                switch (e) {
                    case 'n': b.append('\n'); break;
                    case 't': b.append('\t'); break;
                    case 'r': b.append('\r'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'u': b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; break;
                    default: b.append(e);
                }
            } else b.append(c);
        }
    }
    private Double num() {
        int st = i;
        while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
        if (st == i) throw new IllegalArgumentException("num");
        return Double.parseDouble(s.substring(st, i));
    }
}

/** Tick del bróker. */
final class Tick {
    final String asset; final double t, p; final boolean hist;
    Tick(String a, double t, double p, boolean h) { asset = a; this.t = t; this.p = p; hist = h; }
}

/** Vela del bróker (historial). */
final class RawCandle {
    final String asset; final long start; final double o, h, l, c;
    RawCandle(String a, long s, double o, double h, double l, double c) { asset = a; start = s; this.o = o; this.h = h; this.l = l; this.c = c; }
}

/** Intérprete de los mensajes Socket.IO de Pocket Option (feed.py). */
final class FeedParser {
    static final double T_MIN = 1_500_000_000.0, T_MAX = 4_000_000_000.0;
    static final Pattern SIO = Pattern.compile("^4([25])(\\d*)-?(?:/[^,\\[]*,)?\\d*\\[");
    static final Pattern ASSET = Pattern.compile("^[A-Za-z0-9#._/-]{2,40}$");

    final List<Tick> ticks = new ArrayList<>();
    final List<RawCandle> candles = new ArrayList<>();

    static boolean isNum(Object x) { return x instanceof Double && !((Double) x).isNaN() && !((Double) x).isInfinite(); }
    static Double time(Object x) {
        if (!isNum(x)) return null;
        double v = (Double) x;
        if (v >= T_MIN && v <= T_MAX) return v;
        if (v >= T_MIN * 1000 && v <= T_MAX * 1000) return v / 1000.0;
        return null;
    }
    static Double price(Object x) { return isNum(x) && (Double) x > 0 ? (Double) x : null; }
    static String asset(Object x) {
        if (!(x instanceof String)) return null;
        String a = ((String) x).trim();
        return ASSET.matcher(a).matches() ? a : null;
    }

    /** Procesa un mensaje: kind "t" (texto Socket.IO) o "b" (adjunto binario ya decodificado). */
    void feed(String kind, String event, String raw) {
        try {
            Object data;
            String ev;
            if ("t".equals(kind)) {
                Matcher m = SIO.matcher(raw);
                if (!m.find()) return;
                int st = raw.indexOf('[', m.end() - 1);
                Object arr = Json.parse(raw.substring(st));
                if (!(arr instanceof List) || ((List<?>) arr).isEmpty() || !(((List<?>) arr).get(0) instanceof String)) return;
                List<?> a = (List<?>) arr;
                ev = (String) a.get(0);
                data = a.size() > 1 ? a.get(1) : null;
                if (data instanceof Map && Boolean.TRUE.equals(((Map<?, ?>) data).get("_placeholder"))) return;
            } else {
                ev = event == null ? "?" : event;
                int k = 0;
                while (k < raw.length() && k < 4 && raw.charAt(k) < 0x20) k++;
                data = Json.parse(raw.substring(k));
            }
            Boolean hist = classify(ev);
            List<Tick> tmp = new ArrayList<>();
            walk(data, tmp, null, null, null, hist != null && hist, 0);
            if (hist == null) {
                boolean live = tmp.size() <= 20;
                for (Tick t : tmp) ticks.add(new Tick(t.asset, t.t, t.p, !live));
            } else ticks.addAll(tmp);
        } catch (Exception ignored) { /* nunca romper por un mensaje raro */ }
    }

    static Boolean classify(String ev) {
        if (ev == null || ev.equals("?")) return null;
        String e = ev.toLowerCase();
        if (e.contains("stream") && !e.contains("history")) return false;
        return true;
    }

    private void walk(Object node, List<Tick> out, String actx, Double pctx, String kctx, boolean hist, int depth) {
        if (depth > 5 || node == null) return;
        if (node instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) node;
            if (Boolean.TRUE.equals(m.get("_placeholder"))) return;
            String a = asset(m.get("asset"));
            if (a == null) a = asset(m.get("active"));
            if (a == null) a = asset(m.get("symbol"));
            if (a == null) a = actx;
            Double period = isNum(m.get("period")) ? (Double) m.get("period") : pctx;
            Double t = time(m.get("time")), p = price(m.get("price"));
            if (a != null && t != null && p != null) { out.add(new Tick(a, t, p, hist)); return; }
            if (a != null && t != null && isNum(m.get("open")) && isNum(m.get("high")) && isNum(m.get("low")) && isNum(m.get("close"))) {
                if ((period != null && period.intValue() == 60) || (period == null && "candles".equals(kctx))) {   // solo velas M1
                    double o = (Double) m.get("open"), h = (Double) m.get("high"), l = (Double) m.get("low"), c = (Double) m.get("close");
                    if (h >= Math.max(o, c) && l <= Math.min(o, c) && Math.min(Math.min(o, h), Math.min(l, c)) > 0)
                        candles.add(new RawCandle(a, (long) (t / 60) * 60, o, h, l, c));
                }
                return;
            }
            for (String key : new String[]{"history", "data", "candles", "ticks", "list"})
                if (m.containsKey(key)) walk(m.get(key), out, a, period, key, hist, depth + 1);
            return;
        }
        if (!(node instanceof List) || ((List<?>) node).isEmpty()) return;
        List<?> L = (List<?>) node;
        boolean allTicks = true;
        for (Object r : L) {
            if (!(r instanceof List) || ((List<?>) r).size() < 3) { allTicks = false; break; }
            List<?> q = (List<?>) r;
            if (asset(q.get(0)) == null || time(q.get(1)) == null || price(q.get(2)) == null) { allTicks = false; break; }
        }
        if (allTicks) {
            for (Object r : L) { List<?> q = (List<?>) r; out.add(new Tick(asset(q.get(0)), time(q.get(1)), price(q.get(2)), hist)); }
            return;
        }
        if (L.size() >= 3 && asset(L.get(0)) != null && time(L.get(1)) != null && price(L.get(2)) != null) {
            boolean flat = true;
            for (Object x : L) if (x instanceof List || x instanceof Map) flat = false;
            if (flat) { out.add(new Tick(asset(L.get(0)), time(L.get(1)), price(L.get(2)), hist)); return; }
        }
        if (actx != null) {
            boolean rows = true;
            for (Object r : L) if (!(r instanceof List)) { rows = false; break; }
            if (rows) {
                boolean candleCtx = (pctx != null && pctx.intValue() == 60) || (pctx == null && "candles".equals(kctx));
                boolean all5 = true;
                for (Object r : L) {
                    List<?> q = (List<?>) r;
                    if (q.size() < 5 || time(q.get(0)) == null) { all5 = false; break; }
                    for (int k = 1; k < 5; k++) if (price(q.get(k)) == null) { all5 = false; break; }
                    if (!all5) break;
                }
                if (candleCtx && all5) {
                    boolean och = true, ohl = true;
                    for (Object r : L) {
                        List<?> q = (List<?>) r;
                        double a1 = (Double) q.get(1), a2 = (Double) q.get(2), a3 = (Double) q.get(3), a4 = (Double) q.get(4);
                        if (!(a3 >= Math.max(a1, a2) && a4 <= Math.min(a1, a2))) och = false;   // o,c,h,l
                        if (!(a2 >= Math.max(a1, a4) && a3 <= Math.min(a1, a4))) ohl = false;   // o,h,l,c
                    }
                    if (och || ohl) {
                        for (Object r : L) {
                            List<?> q = (List<?>) r;
                            long t0 = (long) (time(q.get(0)) / 60) * 60;
                            double a1 = (Double) q.get(1), a2 = (Double) q.get(2), a3 = (Double) q.get(3), a4 = (Double) q.get(4);
                            if (och) candles.add(new RawCandle(actx, t0, a1, a3, a4, a2));
                            else candles.add(new RawCandle(actx, t0, a1, a2, a3, a4));
                        }
                    }
                    return;
                }
                boolean pairs = true;
                for (Object r : L) {
                    List<?> q = (List<?>) r;
                    if (q.size() < 2 || time(q.get(0)) == null || price(q.get(1)) == null) { pairs = false; break; }
                }
                if (pairs) {
                    for (Object r : L) { List<?> q = (List<?>) r; out.add(new Tick(actx, time(q.get(0)), price(q.get(1)), true)); }
                    return;
                }
            }
        }
        for (Object item : L) if (item instanceof List || item instanceof Map) walk(item, out, actx, pctx, kctx, hist, depth + 1);
    }
}

/** Vela M1 construida con ticks exactos (candles.py). */
final class FCandle {
    final long start; double o, h, l, c, firstT, lastT; int ticks; boolean fromBroker;
    FCandle(long start, double t, double p) { this.start = start; o = h = l = c = p; firstT = lastT = t; ticks = 1; }
    FCandle(RawCandle r) { start = r.start; o = r.o; h = r.h; l = r.l; c = r.c; firstT = start; lastT = start; ticks = 99; fromBroker = true; }   // lastT=start: los ticks en vivo actualizan el cierre
    void add(double t, double p) {
        if (t < firstT) { firstT = t; o = p; }
        if (t >= lastT) { lastT = t; c = p; }
        h = Math.max(h, p); l = Math.min(l, p); ticks++;
    }
}

/** Velas y ticks por activo. Detecta el cierre de cada vela con la hora del servidor. */
final class FeedBook {
    interface Listener { void onClose(String asset, FCandle closed); }

    final Map<String, TreeMap<Long, FCandle>> books = new HashMap<>();
    final Map<String, List<double[]>> recent = new HashMap<>();     // últimos ticks en vivo {t, p}
    String active;                    // activo que se está viendo (el último que mandó ticks en vivo)
    double lastLiveT, lastLiveP, lastRx;
    int liveCount;
    Listener listener;

    TreeMap<Long, FCandle> book(String a) {
        TreeMap<Long, FCandle> b = books.get(a);
        if (b == null) { b = new TreeMap<>(); books.put(a, b); }
        return b;
    }

    void ingest(FeedParser res, double rxSec) {
        for (RawCandle r : res.candles) {
            TreeMap<Long, FCandle> b = book(r.asset);
            if (!b.containsKey(r.start)) b.put(r.start, new FCandle(r));
        }
        for (Tick t : res.ticks) {
            long st = (long) (t.t / 60) * 60;
            TreeMap<Long, FCandle> b = book(t.asset);
            if (t.hist) {
                FCandle k = b.get(st);
                if (k == null) b.put(st, new FCandle(st, t.t, t.p));
                else if (!k.fromBroker) k.add(t.t, t.p);
                continue;
            }
            // en vivo
            active = t.asset;
            lastLiveT = t.t; lastLiveP = t.p; lastRx = rxSec; liveCount++;
            List<double[]> rc = recent.get(t.asset);
            if (rc == null) { rc = new ArrayList<>(); recent.put(t.asset, rc); }
            rc.add(new double[]{t.t, t.p});
            while (rc.size() > 600 || (rc.size() > 1 && t.t - rc.get(0)[0] > 180)) rc.remove(0);
            Map.Entry<Long, FCandle> lastE = b.lastEntry();
            FCandle k = b.get(st);
            if (k == null) {
                b.put(st, new FCandle(st, t.t, t.p));
                if (lastE != null && lastE.getKey() < st && listener != null) listener.onClose(t.asset, lastE.getValue());
            } else k.add(t.t, t.p);
            while (b.size() > 300) b.pollFirstEntry();
        }
    }

    /** Velas cerradas contiguas (sin huecos) que terminan en endStart. */
    List<FCandle> contiguous(String a, long endStart, int max) {
        List<FCandle> out = new ArrayList<>();
        TreeMap<Long, FCandle> b = books.get(a);
        if (b == null) return out;
        long s = endStart;
        while (out.size() < max) {
            FCandle k = b.get(s);
            if (k == null) break;
            out.add(0, k);
            s -= 60;
        }
        return out;
    }

    FCandle current(String a) {
        TreeMap<Long, FCandle> b = books.get(a);
        return b == null || b.isEmpty() ? null : b.lastEntry().getValue();
    }

    List<double[]> recentTicks(String a) {
        List<double[]> r = recent.get(a);
        return r == null ? new ArrayList<>() : r;
    }

    /**
     * Convierte velas de precio real a la escala interna del motor (rango medio ≈ 40 unidades),
     * para que todos los módulos funcionen igual que con píxeles. El modelo PC no cambia: es invariante a la escala.
     */
    static double scale(List<FCandle> ks) {
        double s = 0; int n = 0;
        for (int i = Math.max(0, ks.size() - 20); i < ks.size(); i++) { s += ks.get(i).h - ks.get(i).l; n++; }
        double avg = n == 0 ? 0 : s / n;
        return avg > 0 ? 40.0 / avg : 1e5;
    }

    static Candle toCandle(FCandle k, int idx, double sc) {
        // y = -precio·escala (el motor usa coordenadas de pantalla: precio = -y)
        return new Candle(idx * 10f, k.c >= k.o, -k.h * sc, -k.l * sc, -Math.max(k.o, k.c) * sc, -Math.min(k.o, k.c) * sc);
    }
}

/** Operación PAPER medida con ticks exactos (engine.py _update_paper). */
final class PaperTrade {
    final String asset, dir; final double entryDue, duration;
    double entryT = -1, entryP, lastT = -1, lastP;
    String result;      // null mientras está abierta
    PaperTrade(String asset, String dir, double entryDue, double duration) {
        this.asset = asset; this.dir = dir; this.entryDue = entryDue; this.duration = duration;
    }
    /** Devuelve true cuando la operación termina. */
    boolean onTick(double t, double p) {
        if (result != null) return false;
        if (entryT < 0) {
            if (t >= entryDue) {
                if (t - entryDue > 5) { result = "inv"; return true; }
                entryT = t; entryP = p; lastT = t; lastP = p;
            }
            return false;
        }
        if (t <= entryT + duration) { lastT = t; lastP = p; return false; }
        if (entryT + duration - lastT > 5) result = "inv";
        else if (lastP == entryP) result = "draw";
        else result = ((lastP > entryP) == dir.equals("CALL")) ? "win" : "loss";
        return true;
    }
}
