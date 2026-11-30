package com.confluencia.pro;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/*
 * Motor de Confluencia PRO. Java puro (sin Android) para poder probarlo en PC.
 * Convención: coordenadas de pantalla (y crece hacia abajo); precio = -y.
 */

/** Una vela reconstruida a partir de los píxeles. */
final class Candle {
    final float x;          // centro horizontal (px)
    final boolean green;
    final double top, bot;     // extremos de mechas (y)
    final double btop, bbot;   // extremos del cuerpo (y)

    Candle(float x, boolean green, double top, double bot, double btop, double bbot) {
        this.x = x; this.green = green; this.top = top; this.bot = bot; this.btop = btop; this.bbot = bbot;
    }
    double hi() { return -top; }
    double lo() { return -bot; }
    double open() { return green ? -bbot : -btop; }
    double close() { return green ? -btop : -bbot; }
    double range() { return hi() - lo(); }
    double body() { return Math.abs(close() - open()); }
}

/** Muestra de precio en el tiempo (vela viva). */
final class Sample {
    final long t; final double p;
    Sample(long t, double p) { this.t = t; this.p = p; }
}

/** Resultado de un módulo de análisis. */
final class Mod {
    final String id, name;
    double weight;
    double vote;        // -1 (PUT) .. +1 (CALL)
    String text = "";
    boolean veto;       // bloquea la señal (filtro)
    Mod(String id, String name, double weight) { this.id = id; this.name = name; this.weight = weight; }
}

/** Señal final. */
final class Signal {
    String dir = "NONE";        // CALL / PUT / NONE
    int score;                  // -100..100
    String key = "neutral";     // razón principal (para estadísticas)
    String veto = "";           // motivo del bloqueo, si lo hay
    String note = "";           // nota del aprendizaje (reforzada / bloqueada)
    PcModel pc;                 // resultado del modelo de la PC
    int thrUsed;                // umbral aplicado (dinámico por rachas)
    boolean shadow;             // señal bloqueada: se verifica en silencio para seguir aprendiendo
    /** Firma de la señal: razón + dirección + tramo de fuerza. */
    String sig() { return key + "|" + dir + "|" + (Math.min(9, Math.abs(score) / 10) * 10); }
    final List<Mod> mods = new ArrayList<>();
    String votes() {
        StringBuilder sb = new StringBuilder();
        for (Mod m : mods) {
            if (m.weight <= 0) continue;
            int v = m.vote > 0.15 ? 1 : (m.vote < -0.15 ? -1 : 0);
            if (sb.length() > 0) sb.append(',');
            sb.append(m.id).append(':').append(v);
        }
        return sb.toString();
    }
}

/** Utilidades de escala. */
final class Vision {
    /** Unidad de normalización: rango medio de las últimas 12 velas (mín. 4 px). */
    static double unit(List<Candle> closed) {
        int n = Math.min(12, closed.size());
        if (n == 0) return 4;
        double s = 0;
        for (int i = closed.size() - n; i < closed.size(); i++) s += closed.get(i).range();
        return Math.max(4, s / n);
    }

}

/** Los módulos cuantitativos. Todos calculan sobre datos reales leídos del gráfico. */
final class Quant {
    static double tanh(double v) { return Math.tanh(v); }
    static double clamp(double v, double a, double b) { return Math.max(a, Math.min(b, v)); }
    static String f(double v) { return String.format(java.util.Locale.US, "%+.2f", v); }

    static double[] returns(double[] c) {
        if (c.length < 2) return new double[0];
        double[] r = new double[c.length - 1];
        for (int i = 1; i < c.length; i++) r[i - 1] = c[i] - c[i - 1];
        return r;
    }
    static double mean(double[] a) { double s = 0; for (double v : a) s += v; return a.length == 0 ? 0 : s / a.length; }
    static double var(double[] a) {
        if (a.length < 2) return 0;
        double m = mean(a), s = 0;
        for (double v : a) s += (v - m) * (v - m);
        return s / (a.length - 1);
    }
    static double median(double[] a) {
        if (a.length == 0) return 0;
        double[] b = a.clone(); Arrays.sort(b);
        int n = b.length;
        return n % 2 == 1 ? b[n / 2] : (b[n / 2 - 1] + b[n / 2]) / 2;
    }
    static double acf(double[] r, int lag) {
        int n = r.length;
        if (n <= lag + 2) return 0;
        double m = mean(r), num = 0, den = 0;
        for (int i = 0; i < n; i++) den += (r[i] - m) * (r[i] - m);
        for (int i = lag; i < n; i++) num += (r[i] - m) * (r[i - lag] - m);
        return den == 0 ? 0 : num / den;
    }

    /** Autocorrelación parcial: ¿hay memoria (momentum) o reversión? */
    static void pacf(Mod m, double[] r) {
        if (r.length < 8) { m.text = "pocos datos"; return; }
        double a1 = acf(r, 1), a2 = acf(r, 2);
        double p2 = (a2 - a1 * a1) / Math.max(1e-9, 1 - a1 * a1);
        double last = r[r.length - 1];
        double thr = 1.96 / Math.sqrt(r.length);      // significancia aproximada
        if (Math.abs(a1) < Math.max(0.15, thr * 0.75)) {
            m.vote = 0; m.text = "aleatorio (r1 " + f(a1) + ")";
        } else if (a1 > 0) {
            m.vote = Math.signum(last) * clamp(a1 * 2, 0, 1);
            m.text = "momentum r1 " + f(a1) + " r2 " + f(p2);
        } else {
            m.vote = -Math.signum(last) * clamp(-a1 * 2, 0, 1);
            m.text = "reversión r1 " + f(a1) + " r2 " + f(p2);
        }
    }

    /** GARCH(1,1) con parámetros fijos: régimen de volatilidad (filtro). */
    static void garch(Mod m, double[] r) {
        if (r.length < 8) { m.text = "pocos datos"; return; }
        double v = var(r);
        if (v <= 0) { m.veto = true; m.text = "sin movimiento"; return; }
        double a = 0.10, b = 0.85, w = v * (1 - a - b), s2 = v, mu = mean(r);
        for (double x : r) s2 = w + a * (x - mu) * (x - mu) + b * s2;
        double ratio = Math.sqrt(s2 / v);
        m.text = String.format(java.util.Locale.US, "volatilidad x%.2f", ratio);
        if (ratio > 2.2) { m.veto = true; m.text += " (extrema)"; }
        else if (ratio < 0.35) { m.veto = true; m.text += " (plano)"; }
    }

    /** MAD: ruido robusto y relación señal/ruido (filtro). */
    static double mad(Mod m, double[] r, double unit) {
        if (r.length < 5) { m.text = "pocos datos"; return 0; }
        double med = median(r);
        double[] d = new double[r.length];
        for (int i = 0; i < r.length; i++) d[i] = Math.abs(r[i] - med);
        double noise = median(d) * 1.4826;
        double snr = Math.abs(r[r.length - 1]) / Math.max(noise, 1e-9);
        m.text = String.format(java.util.Locale.US, "ruido %.2f · S/R %.1f", noise / unit, snr);
        if (noise < unit * 0.01 && Math.abs(r[r.length - 1]) < unit * 0.01) { m.veto = true; m.text += " (sin movimiento)"; }
        return snr;
    }

    /** EWMA rápida vs lenta, ponderada por volatilidad. */
    static void ewma(Mod m, double[] c) {
        if (c.length < 6) { m.text = "pocos datos"; return; }
        double af = 2.0 / 4, as = 2.0 / 9, fast = c[0], slow = c[0], vol = 0;
        for (int i = 1; i < c.length; i++) {
            fast += af * (c[i] - fast); slow += as * (c[i] - slow);
            vol += 0.2 * (Math.abs(c[i] - c[i - 1]) - vol);
        }
        double z = (fast - slow) / Math.max(vol * 2, 1e-9);
        m.vote = tanh(z);
        m.text = "rápida-lenta " + f(z);
    }

    /** Multi-timeframe: velas M1 agrupadas en M3 y M5 sintéticas. */
    static void mtf(Mod m, List<Candle> closed) {
        int n = closed.size();
        if (n < 5) { m.text = "pocos datos"; return; }
        double d1 = closed.get(n - 1).close() - closed.get(n - 1).open();
        double d3 = closed.get(n - 1).close() - closed.get(n - Math.min(3, n)).open();
        double d3b = n >= 6 ? closed.get(n - 4).close() - closed.get(n - 6).open() : 0;
        double d5 = closed.get(n - 1).close() - closed.get(n - Math.min(5, n)).open();
        double d1last = closed.get(n - 1).close() - closed.get(n - 1).open();
        int s1 = (int) Math.signum(d1last), s3 = (int) Math.signum(d3 + 0.5 * d3b), s5 = (int) Math.signum(d5);
        int sum = s1 + s3 + s5;
        if (Math.abs(sum) == 3) { m.vote = s1; m.text = "M1/M3/M5 alineados " + (s1 > 0 ? "▲" : "▼"); }
        else if (Math.abs(sum) >= 1) { m.vote = Math.signum(sum) * 0.4; m.text = "mayoría " + (sum > 0 ? "▲" : "▼"); }
        else { m.vote = 0; m.text = "marcos en conflicto"; }
        if (d1 == 0) m.vote *= 0.5;
    }

    /** Impulso de la vela viva en los últimos segundos. */
    static void impulse(Mod m, List<Sample> path, long windowMs, double unit) {
        if (path.size() < 3) { m.text = "pocos datos"; return; }
        long tEnd = path.get(path.size() - 1).t;
        Sample first = null;
        for (Sample s : path) if (tEnd - s.t <= windowMs) { first = s; break; }
        if (first == null) first = path.get(0);
        double d = (path.get(path.size() - 1).p - first.p) / unit;
        m.vote = tanh(d * 4);
        m.text = "Δ " + f(d) + " en " + ((tEnd - first.t) / 1000) + "s";
    }
}

/** Combina todos los módulos en una señal. */
final class Engine {
    static final int MODE_1M = 0, MODE_5S = 1;
    /** Umbral que usa el modelo de la PC (el dinámico por rachas). */
    static int pcThreshold = 70;

    /**
     * @param closed velas cerradas (izq→der)
     * @param cur    vela viva (puede ser null)
     * @param path   muestras del precio de la vela viva
     * @param mode   MODE_1M o MODE_5S
     * @param threshold umbral de puntuación para emitir señal (0..100)
     */
    static PcModel runPc(Mod m, List<Candle> closed, Candle cur, List<Sample> path, int threshold, boolean m5) {
        // En 1M la vela viva está casi cerrada (segundo 55): se trata como la última cerrada.
        List<Candle> rows = new ArrayList<>(closed);
        if (cur != null && !m5) rows.add(cur);
        int n = rows.size();
        double[] o = new double[n], h = new double[n], l = new double[n], c = new double[n];
        for (int i = 0; i < n; i++) { Candle k = rows.get(i); o[i] = k.open(); h[i] = k.hi(); l[i] = k.lo(); c[i] = k.close(); }
        int bull = -1, bear = -1;                       // ticks de los últimos 10 s
        if (path.size() >= 4) {
            bull = 0; bear = 0;
            long tEnd = path.get(path.size() - 1).t;
            for (int i = 1; i < path.size(); i++) {
                if (tEnd - path.get(i).t > 10000) continue;
                double d = path.get(i).p - path.get(i - 1).p;
                if (d > 0) bull++; else if (d < 0) bear++;
            }
        }
        PcModel pm = new PcModel();
        double liveAge = -1, lo = 0, ln = 0;
        if (m5 && cur != null && path.size() >= 2) { liveAge = 20; lo = cur.open(); ln = cur.close(); }
        pm.analyze(o, h, l, c, threshold, bull, bear, liveAge, lo, ln, 30);
        if (!pm.ready) { m.text = pm.readReason + " (aleja el zoom)"; m.weight = 0; return pm; }
        if (!pm.signal.equals("WAIT")) {
            m.vote = pm.signal.equals("CALL") ? 1 : -1;
            m.text = pm.signal + " ✓ conf " + pm.conf + " · " + pm.readReason;
        } else if (!pm.tentative.equals("WAIT")) {
            m.vote = pm.tentative.equals("CALL") ? 0.35 : -0.35;
            m.text = pm.tentative + " no pasa: " + String.join(", ", pm.fails);
        } else m.text = pm.readReason + " · conf " + pm.conf;
        return pm;
    }

    static Signal run(List<Candle> closed, Candle cur, List<Sample> path, int mode, int threshold, Map<String, Double> wf) {
        Signal s = new Signal();
        boolean m5 = mode == MODE_5S;
        double unit = Vision.unit(closed);

        // Serie de precios: velas cerradas (+ vela recién cerrada) en 1M; ticks en 5S.
        double[] series;
        if (m5) {
            series = new double[path.size()];
            for (int i = 0; i < path.size(); i++) series[i] = path.get(i).p;
        } else {
            int n = closed.size() + (cur != null ? 1 : 0);
            series = new double[n];
            for (int i = 0; i < closed.size(); i++) series[i] = closed.get(i).close();
            if (cur != null) series[n - 1] = cur.close();
        }
        double sUnit = m5 ? Math.max(1, unit / 6) : unit;
        double[] r = Quant.returns(series);

        // v4.1: se quitaron los módulos redundantes (Kalman y Wavelet = misma tendencia que EWMA;
        // CUSUM = mismo impulso corto; Patrones = mismos patrones que el Modelo PC).
        Mod pcv = new Mod("pcv", "Modelo PC", m5 ? 0.6 : 1.6);
        s.pc = runPc(pcv, closed, cur, path, pcThreshold, m5);
        Mod ewm = new Mod("ewm", "EWMA", 1.0);
        Mod mtf = new Mod("mtf", "MTF", m5 ? 0.6 : 1.0);
        Mod pac = new Mod("pac", "PACF", 0.7);
        Mod imp = new Mod("imp", "Impulso", m5 ? 1.2 : 0.6);
        Mod gar = new Mod("gar", "GARCH(1,1)", 0);
        Mod mad = new Mod("mad", "MAD", 0);

        Quant.ewma(ewm, series);
        Quant.mtf(mtf, closed);
        Quant.pacf(pac, r);
        Quant.impulse(imp, path, m5 ? 3000 : 20000, m5 ? sUnit : unit);
        Quant.garch(gar, r);
        Quant.mad(mad, r, sUnit);

        Mod[] all = {pcv, ewm, mtf, pac, imp, gar, mad};
        for (Mod m : all) {
            s.mods.add(m);
            if (wf != null && wf.containsKey(m.id) && m.weight > 0) m.weight *= wf.get(m.id);
        }

        // Confluencia de los módulos de confirmación (los que no votan no restan).
        double cw = 0, cv = 0; int nv = 0;
        for (Mod m : new Mod[]{ewm, mtf, pac, imp}) {
            if (m.weight <= 0 || Math.abs(m.vote) < 0.15) continue;
            cw += m.weight; cv += m.weight * m.vote; nv++;
        }
        double agree = cw > 0 ? cv / cw : 0;               // -1..+1

        boolean pcFires = !m5 && s.pc != null && s.pc.ready && !s.pc.signal.equals("WAIT");
        if (pcFires) {
            // El Modelo PC manda (su confianza está en la misma escala que tu umbral 70).
            // Confluencia obligatoria: si los demás módulos no confirman, resta 8; si van en contra, resta hasta 23.
            // Si confirman, suma hasta 10.
            int d = s.pc.signal.equals("CALL") ? 1 : -1;
            double a = agree * d * Math.min(1.0, nv / 2.0);
            int sc = (int) Math.round(s.pc.conf + (a > 0.25 ? a * 10 : -8 + Math.min(0, a) * 15));
            s.score = d * (int) Quant.clamp(sc, 0, 99);
            s.key = "pc_" + s.pc.pattern.toLowerCase(java.util.Locale.US);
        } else {
            // Sin patrón del Modelo PC: solo confluencia fuerte de todos los módulos.
            double w = cw, v = cv; int k = nv;
            if (pcv.weight > 0 && Math.abs(pcv.vote) >= 0.15) { w += pcv.weight; v += pcv.weight * pcv.vote; k++; }
            double cover = Math.min(1.0, k / 4.0);          // hacen falta 4 módulos votando
            s.score = (int) Math.round(100 * (w > 0 ? v / w : 0) * cover);
            double best = 0; String bestId = "neutral";
            for (Mod m : all) if (m.weight > 0 && Math.abs(m.weight * m.vote) > best) { best = Math.abs(m.weight * m.vote); bestId = m.id; }
            s.key = bestId.equals("pcv") ? "pc_" + s.pc.pattern.toLowerCase(java.util.Locale.US) : "conf_" + bestId;
        }
        for (Mod m : all) if (m.veto) { s.veto = m.name + ": " + m.text; break; }
        if (closed.size() < 5) s.veto = "pocas velas";
        if (s.veto.isEmpty()) {
            if (s.score >= threshold) s.dir = "CALL";
            else if (s.score <= -threshold) s.dir = "PUT";
        }
        return s;
    }
}

/** Estadística honesta: acierto, break-even y prueba binomial. */
final class Stats {
    int n, win, loss, draw, inv;
    double rate() { return (win + loss) == 0 ? 0 : (double) win / (win + loss); }

    static double breakEven(double payout) { return 1.0 / (1.0 + payout); }

    /** Cola binomial P(X<=k) (lower=true) o P(X>=k). */
    static double tail(int k, int n, double p, boolean lower) {
        double lp = n * Math.log(1 - p), s = 0;
        for (int i = 0; i <= n; i++) {
            if ((lower && i <= k) || (!lower && i >= k)) s += Math.exp(lp);
            if (i < n) lp += Math.log((double) (n - i) / (i + 1)) + Math.log(p / (1 - p));
        }
        return Math.min(1, s);
    }

    /** "ventaja", "sin ventaja", "negativo" o "muestra<100". */
    String verdict(double payout) {
        int m = win + loss;
        if (m < 100) return "muestra<100";
        double be = breakEven(payout);
        if (rate() > be && tail(win, m, be, false) < 0.05) return "VENTAJA";
        if (rate() < be && tail(win, m, be, true) < 0.05) return "NEGATIVO";
        return "sin ventaja";
    }

    void add(String res) {
        n++;
        switch (res) {
            case "win": win++; break;
            case "loss": loss++; break;
            case "draw": draw++; break;
            default: inv++;
        }
    }

    /** Acierto por módulo: cuando el módulo votó, ¿acertó la dirección? */
    static Map<String, int[]> perModule(List<String[]> rows) {
        // rows: {votes, resultado, dir}
        Map<String, int[]> mp = new LinkedHashMap<>();
        for (String[] row : rows) {
            String res = row[1];
            if (!res.equals("win") && !res.equals("loss")) continue;
            boolean up = (row[2].equals("CALL") && res.equals("win")) || (row[2].equals("PUT") && res.equals("loss"));
            for (String kv : row[0].split(",")) {
                String[] p = kv.split(":");
                if (p.length != 2) continue;
                int v;
                try { v = Integer.parseInt(p[1]); } catch (NumberFormatException e) { continue; }
                if (v == 0) continue;
                int[] a = mp.get(p[0]);
                if (a == null) { a = new int[2]; mp.put(p[0], a); }
                a[1]++;
                if ((v > 0) == up) a[0]++;
            }
        }
        return mp;
    }
}

/**
 * Aprendizaje a partir del historial (incluidas las señales "sombra").
 *  - Firmas perdedoras: con 10 o más pérdidas y acierto estimado por debajo del equilibrio se bloquean.
 *    Se siguen verificando en silencio, así que si mejoran se desbloquean solas.
 *  - Firmas ganadoras: con 10 o más aciertos y acierto estimado claramente por encima del equilibrio
 *    se refuerzan, es decir, se envían aunque su fuerza quede hasta 10 puntos bajo el umbral.
 *  - Pesos de los módulos: cada módulo pesa más o menos según su acierto real cuando votó.
 */
final class Learner {
    final Map<String, Double> wf = new LinkedHashMap<>();
    final Map<String, int[]> sigs = new LinkedHashMap<>();   // firma -> {aciertos, fallos}
    final double be;

    /** rows: {votes, res, dir, sig} */
    Learner(List<String[]> rows, double breakEven) {
        be = breakEven;
        for (String[] r : rows) {
            if (!r[1].equals("win") && !r[1].equals("loss")) continue;
            int[] a = sigs.get(r[3]);
            if (a == null) { a = new int[2]; sigs.put(r[3], a); }
            if (r[1].equals("win")) a[0]++; else a[1]++;
        }
        for (Map.Entry<String, int[]> e : Stats.perModule(rows).entrySet()) {
            int ok = e.getValue()[0], n = e.getValue()[1];
            if (n < 20) continue;
            double acc = (ok + 5.0) / (n + 10.0);              // suavizado: evita conclusiones con pocos datos
            wf.put(e.getKey(), Quant.clamp(1 + (acc - 0.5) * 4, 0.3, 1.8));
        }
    }

    /** Intervalo de Wilson al 95 % (igual que memory.py de la PC). */
    static double[] wilson(int w, int n) {
        if (n <= 0) return new double[]{0, 1};
        double z = 1.96, p = (double) w / n, den = 1 + z * z / n, cen = p + z * z / (2.0 * n);
        double mar = z * Math.sqrt(p * (1 - p) / n + z * z / (4.0 * n * n));
        return new double[]{Math.max(0, (cen - mar) / den), Math.min(1, (cen + mar) / den)};
    }
    /** Bloqueada: 10+ pérdidas y el límite SUPERIOR de Wilson bajo el equilibrio (pierde con 95 % de confianza). */
    boolean blocked(String sig) { int[] a = sigs.get(sig); return a != null && a[1] >= 10 && wilson(a[0], a[0] + a[1])[1] < be; }
    /** Reforzada: 10+ aciertos y el límite INFERIOR de Wilson sobre el equilibrio (gana con 95 % de confianza). */
    boolean boosted(String sig) { int[] a = sigs.get(sig); return a != null && a[0] >= 10 && wilson(a[0], a[0] + a[1])[0] > be; }

    /**
     * Umbral por rachas (DynamicThreshold de la PC) con tu umbral como base:
     * cada pérdida seguida lo sube (tope: base + 10, máx. 88) y cada acierto lo baja 5 hasta la base.
     */
    static int dynamicThreshold(List<String> results, int base) {
        int thr = base, losses = 0;
        for (String r : results) {
            if (r.equals("win")) { losses = 0; thr = Math.max(base, thr - 5); }
            else if (r.equals("loss")) {
                losses++;
                if (losses == 1) thr = Math.max(base, Math.min(88, Math.max(thr, base + 6)));
                else if (losses == 2) thr = Math.max(base, Math.min(88, base + 10));
                else thr = Math.max(base, Math.min(Math.min(88, base + 10), base + losses * 4));
            }
        }
        return thr;
    }

    /** Decide la señal final a partir de la señal en bruto (calculada con umbral 1). */
    void apply(Signal s, int thr) {
        if (s.dir.equals("NONE")) return;
        String sig = s.sig();
        int a = Math.abs(s.score);
        boolean boost = boosted(sig);
        if (a < thr && !(boost && a >= thr - 10)) { s.dir = "NONE"; return; }
        if (boost && a < thr) s.note = "reforzada por historial";
        if (blocked(sig)) { s.shadow = true; s.note = "bloqueada por pérdidas (" + sigs.get(sig)[1] + ")"; }
    }
}

/**
 * Modelo de lectura de velas de tu bot de PC (OTC Broker Sync v4.3, strategy.py), portado 1:1.
 * Funciona con cualquier escala de precio: aquí recibe precios en píxeles (escáner) o reales (feed).
 */
final class PcModel {
    String signal = "WAIT", tentative = "WAIT", readReason = "", pattern = "";
    int conf, failed, applied;
    boolean ready;
    double adx = Double.NaN, rsi = Double.NaN, location, bodyRatio;
    final List<String> fails = new ArrayList<>();

    static double[] ema(double[] v, int span) {
        double a = 2.0 / (span + 1.0);
        double[] o = new double[v.length];
        o[0] = v[0];
        for (int i = 1; i < v.length; i++) o[i] = a * v[i] + (1 - a) * o[i - 1];
        return o;
    }

    static double rsi(double[] c, int p) {
        int n = c.length - 1;
        if (n < p) return Double.NaN;
        double g = 0, l = 0;
        for (int i = n - p; i < n; i++) { double d = c[i + 1] - c[i]; if (d > 0) g += d; else l -= d; }
        g /= p; l /= p;
        if (l == 0) return g > 0 ? 100.0 : 50.0;
        return 100.0 - 100.0 / (1.0 + g / l);
    }

    static double adx(double[] h, double[] lo, double[] c, int p) {
        if (c.length < p * 2 + 1) return Double.NaN;
        int m = c.length - 1;
        double[] tr = new double[m], pdm = new double[m], mdm = new double[m];
        for (int i = 0; i < m; i++) {
            double up = h[i + 1] - h[i], dn = -(lo[i + 1] - lo[i]);
            pdm[i] = (up > dn && up > 0) ? up : 0;
            mdm[i] = (dn > up && dn > 0) ? dn : 0;
            tr[i] = Math.max(h[i + 1] - lo[i + 1], Math.max(Math.abs(h[i + 1] - c[i]), Math.abs(lo[i + 1] - c[i])));
        }
        double[] ts = smooth(tr, p), ps = smooth(pdm, p), ms = smooth(mdm, p);
        List<Double> valid = new ArrayList<>();
        for (int i = 0; i < m; i++) {
            double pdi = 100.0 * ps[i] / ts[i], mdi = 100.0 * ms[i] / ts[i];
            double dx = 100.0 * Math.abs(pdi - mdi) / (pdi + mdi);
            if (!Double.isNaN(dx) && !Double.isInfinite(dx)) valid.add(dx);
        }
        if (valid.size() < p) return Double.NaN;
        double s = 0;
        for (int i = valid.size() - p; i < valid.size(); i++) s += valid.get(i);
        return s / p;
    }

    static double[] smooth(double[] v, int p) {
        double[] o = new double[v.length];
        Arrays.fill(o, Double.NaN);
        double s = 0;
        for (int i = 0; i < p; i++) s += v[i];
        o[p - 1] = s;
        for (int i = p; i < v.length; i++) o[i] = o[i - 1] - o[i - 1] / p + v[i];
        return o;
    }

    private boolean check(String name, boolean ok, boolean applies) {
        if (applies) { applied++; if (!ok) { failed++; fails.add(name); } }
        return ok || !applies;
    }

    /**
     * @param o,h,l,c velas cerradas (la última es la que acaba de cerrar)
     * @param tickBull,tickBear conteo de ticks alcistas/bajistas en los últimos ~10 s (o -1 si no hay)
     * @param liveAge,liveOpen,liveNow vela viva (liveAge < 0 si no aplica)
     */
    void analyze(double[] o0, double[] h0, double[] l0, double[] c0, double threshold,
                 int tickBull, int tickBear, double liveAge, double liveOpen, double liveNow, int minRows) {
        int N = c0.length;
        if (N < minRows) { readReason = "historial insuficiente " + N + "/" + minRows; return; }
        int st = Math.max(0, N - 80), n = N - st;
        double[] o = Arrays.copyOfRange(o0, st, N), h = Arrays.copyOfRange(h0, st, N),
                l = Arrays.copyOfRange(l0, st, N), c = Arrays.copyOfRange(c0, st, N);
        for (int i = 0; i < n; i++)
            if (h[i] < Math.max(o[i], c[i]) || l[i] > Math.min(o[i], c[i]) || h[i] < l[i]) { readReason = "OHLC imposible"; return; }
        ready = true;
        double[] e9 = ema(c, 9), e21 = ema(c, 21), e12 = ema(c, 12), e26 = ema(c, 26);
        double[] macd = new double[n];
        for (int i = 0; i < n; i++) macd[i] = e12[i] - e26[i];
        double[] sig = ema(macd, 9);
        double hist = macd[n - 1] - sig[n - 1];
        rsi = rsi(c, 14);
        double[] tr = new double[n - 1];
        for (int i = 0; i < n - 1; i++)
            tr[i] = Math.max(h[i + 1] - l[i + 1], Math.max(Math.abs(h[i + 1] - c[i]), Math.abs(l[i + 1] - c[i])));
        double atr = 0;
        if (tr.length >= 14) { for (int i = tr.length - 14; i < tr.length; i++) atr += tr[i]; atr /= 14; }
        adx = adx(h, l, c, 14);
        double rh = -Double.MAX_VALUE, rl = Double.MAX_VALUE;
        for (int i = Math.max(0, n - 21); i < n - 1; i++) { rh = Math.max(rh, h[i]); rl = Math.min(rl, l[i]); }
        double last = c[n - 1], body = c[n - 1] - o[n - 1];
        double rng = Math.max(h[n - 1] - l[n - 1], 1e-12);
        bodyRatio = Math.abs(body) / rng;
        double cl = (last - l[n - 1]) / rng;
        double uw = h[n - 1] - Math.max(o[n - 1], c[n - 1]), lw = Math.min(o[n - 1], c[n - 1]) - l[n - 1];
        double owr = body != 0 ? (body > 0 ? uw : lw) / rng : 1.0;
        double po = o[n - 2], pc = c[n - 2], ph = h[n - 2], pl = l[n - 2], pb = Math.abs(pc - po);

        if (bodyRatio <= 0.08) pattern = "DOJI";
        else if (h[n - 1] < ph && l[n - 1] > pl) pattern = "INSIDE_BAR";
        else if (body > 0 && pc < po && o[n - 1] <= pc && c[n - 1] >= po && Math.abs(body) > pb * 1.05) pattern = "BULLISH_ENGULFING";
        else if (body < 0 && pc > po && o[n - 1] >= pc && c[n - 1] <= po && Math.abs(body) > pb * 1.05) pattern = "BEARISH_ENGULFING";
        else if (lw >= Math.max(Math.abs(body) * 1.8, rng * 0.5) && uw <= rng * 0.22 && cl >= 0.60) pattern = "HAMMER_REJECTION";
        else if (uw >= Math.max(Math.abs(body) * 1.8, rng * 0.5) && lw <= rng * 0.22 && cl <= 0.40) pattern = "SHOOTING_STAR_REJECTION";
        else if (bodyRatio >= 0.22 && owr <= 0.40) pattern = "STRONG_BODY";
        else pattern = "NO_CLEAR_PATTERN";

        double rw = Math.max(rh - rl, 1e-12);
        double medRange = rng;
        if (n > 12) {
            double[] rr = new double[11];
            for (int k = 0; k < 11; k++) rr[k] = h[n - 12 + k] - l[n - 12 + k];
            medRange = Quant.median(rr);
        }
        double abs = Math.max(0.28, Math.min(0.50, 0.35 * (rng / Math.max(medRange, 1e-12))));
        double acs = rng > medRange * 0.7 ? 0.62 : 0.70;
        boolean lastBull = body > 0 && bodyRatio >= abs && cl >= acs && owr <= 0.28;
        boolean lastBear = body < 0 && bodyRatio >= abs && cl <= (1 - acs) && owr <= 0.28;
        double[] l5 = new double[5];
        int g5 = 0, r5 = 0;
        for (int k = 0; k < 5; k++) { l5[k] = c[n - 5 + k] - o[n - 5 + k]; if (l5[k] > 0) g5++; else if (l5[k] < 0) r5++; }
        boolean domBull = g5 >= 4 || (g5 >= 3 && l5[4] > 0 && l5[3] > 0);
        boolean domBear = r5 >= 4 || (r5 >= 3 && l5[4] < 0 && l5[3] < 0);
        int g3 = 0, r3 = 0;
        for (int k = 2; k < 5; k++) { if (l5[k] > 0) g3++; if (l5[k] < 0) r3++; }
        boolean seqBull = g3 >= 2 && l5[4] > 0, seqBear = r3 >= 2 && l5[4] < 0;
        boolean hammer = pattern.equals("HAMMER_REJECTION") && bodyRatio < 0.40;
        boolean shooting = pattern.equals("SHOOTING_STAR_REJECTION") && bodyRatio < 0.40;
        boolean eBull = pattern.equals("BULLISH_ENGULFING"), eBear = pattern.equals("BEARISH_ENGULFING");

        int vote = 0, strength = 0;
        readReason = "lectura neutra";
        if (domBull && (lastBull || seqBull || eBull)) { vote = 1; strength = 2; readReason = "continuación alcista " + g5 + "/5"; }
        else if (domBear && (lastBear || seqBear || eBear)) { vote = -1; strength = 2; readReason = "continuación bajista " + r5 + "/5"; }
        else if (hammer && !domBear) { vote = 1; strength = 1; readReason = "martillo claro"; }
        else if (shooting && !domBull) { vote = -1; strength = 1; readReason = "estrella fugaz clara"; }
        else if (eBull && g5 >= 2) { vote = 1; strength = 1; readReason = "envolvente alcista"; }
        else if (eBear && r5 >= 2) { vote = -1; strength = 1; readReason = "envolvente bajista"; }

        int cf = 35;
        if (strength >= 2) cf = 72; else if (strength >= 1) cf = 58;
        if (lastBull || lastBear) cf += 10;
        if (bodyRatio >= 0.40) cf += 8;
        if (bodyRatio >= 0.55) cf += 6;
        if (owr <= 0.25) cf += 7;
        if (owr <= 0.15) cf += 5;
        if (vote == 1 && cl >= 0.70) cf += 6;
        if (vote == -1 && cl <= 0.30) cf += 6;
        if (domBull && vote == 1) cf += 5;
        if (domBear && vote == -1) cf += 5;
        // contexto de 3 velas
        String seq = (l5[2] >= 0 ? "G" : "R") + (l5[3] >= 0 ? "G" : "R") + (l5[4] >= 0 ? "G" : "R");
        int bias3 = seq.equals("GGG") || seq.equals("RRG") ? 1 : seq.equals("RRR") || seq.equals("GGR") ? -1 : 0;
        if (bias3 == vote && vote != 0) cf += 4;
        else if (bias3 != 0 && bias3 != vote && vote != 0) cf -= 3;
        // racha del mismo color
        boolean green = c[n - 1] >= o[n - 1];
        int streak = 1;
        for (int i = n - 2; i >= 0; i--) { if ((c[i] >= o[i]) == green) streak++; else break; }
        if (streak >= 4) {
            int rb = green ? -1 : 1;
            if (vote != 0 && vote == rb) cf += 6;
            else if (vote != 0 && vote == -rb) cf -= 5;
        }
        conf = Math.max(0, Math.min(96, cf));
        location = (last - rl) / rw;
        double minReq = Math.max(70, threshold);
        boolean strong = strength >= 2;

        String d = "WAIT";
        if (conf < minReq) {}
        else if (vote == 1 && (location < 0.92 || (strong && location < 1.06))) d = "CALL";
        else if (vote == -1 && (location > 0.08 || (strong && location > -0.06))) d = "PUT";
        tentative = d;
        if (d.equals("WAIT")) return;

        boolean call = d.equals("CALL");
        double volRatio = atr > 0 ? rng / Math.max(atr, 1e-12) : 1.0;
        String vs = volRatio < 0.45 ? "baja" : volRatio > 1.8 ? "alta" : volRatio > 1.2 ? "elevada" : "normal";
        double imp3 = c[n - 1] - c[n - 4];
        double medTr = 0;
        if (tr.length >= 30) medTr = Quant.median(Arrays.copyOfRange(tr, tr.length - 30, tr.length));
        double avgBody = 0;
        for (int i = n - 6; i < n - 1; i++) avgBody += Math.abs(c[i] - o[i]);
        avgBody /= 5;
        double dH = (rh - last) / rw, dL = (last - rl) / rw;
        boolean adxOk = !Double.isNaN(adx);
        boolean pass = true;
        pass &= check("ADX disponible", adxOk, true);
        pass &= check("ADX≥14", adxOk && adx >= 14.0, !strong);
        pass &= check("cierre fuerte", bodyRatio >= 0.28 && (call ? cl >= 0.62 : cl <= 0.38) && owr <= 0.45, true);
        pass &= check("volatilidad baja", !vs.equals("baja"), !strong);
        pass &= check("volatilidad alta sin cuerpo", !(vs.equals("alta") && bodyRatio < 0.40), !strong);
        pass &= check("zona media del rango", !(location >= 0.40 && location <= 0.60), !strong);
        pass &= check("impulso 3 velas", call ? imp3 > 0 : imp3 < 0, !strong);
        pass &= check("vela pequeña vs ATR", rng >= atr * (strong ? 0.22 : 0.32), true);
        pass &= check("RSI agotado", !((call && !Double.isNaN(rsi) && rsi > 80) || (!call && !Double.isNaN(rsi) && rsi < 20)), !strong);
        pass &= check("doji/vela interior", !pattern.equals("DOJI") && !pattern.equals("INSIDE_BAR"), true);
        pass &= check("mecha de rechazo en contra", !((call && pattern.equals("SHOOTING_STAR_REJECTION")) || (!call && pattern.equals("HAMMER_REJECTION"))), true);
        pass &= check("volatilidad anómala", !(medTr > 0 && atr > medTr * 2.5), true);
        pass &= check("ATR válido", atr > 0, true);
        pass &= check("cuerpo < 75% media", !(avgBody > 0 && Math.abs(body) < avgBody * 0.75), !strong);
        pass &= check("cerca del extremo", call ? dH >= 0.12 : dL >= 0.12, !strong);
        int tt = tickBull + tickBear;
        if (tickBull >= 0 && tt >= 3) {
            double pct = (double) (call ? tickBull : tickBear) / tt;
            pass &= check("ticks no confirman", pct >= 0.52, !strong);
        }
        if (liveAge >= 10 && liveAge <= 35) {
            double mv = liveNow - liveOpen;
            pass &= check("vela viva en contra", call ? mv >= 0 : mv <= 0, !strong);
        }
        signal = pass ? d : "WAIT";
    }

    /** Firma compacta de condiciones (igual que signature() de la PC). */
    String signature(String dir) {
        double a = Double.isNaN(adx) ? 0 : adx, r = Double.isNaN(rsi) ? 50 : rsi;
        return dir + "|" + pattern + "|adx:" + (a < 20 ? "low" : a < 30 ? "mid" : "high")
                + "|rsi:" + (r < 40 ? "low" : r < 60 ? "mid" : "high")
                + "|loc:" + (location < 0.35 ? "low" : location < 0.65 ? "mid" : "high")
                + "|body:" + (bodyRatio < 0.3 ? "weak" : "ok");
    }
}
