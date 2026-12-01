package com.confluencia.pro;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {

        private SharedPreferences prefs;
    private TextView tvStats;
    private EditText etPayout, etThr, etDelay;

    private static final String[][] MOD_NAMES = {
            {"pcv", "Modelo PC"}, {"ewm", "EWMA"}, {"mtf", "MTF"}, {"pac", "PACF"}, {"imp", "Impulso"}};

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView tv(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button btn(String s, int color) {
        Button b = new Button(this);
        b.setText(s); b.setAllCaps(false); b.setTextColor(0xFFFFFFFF);
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(10));
        b.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(46));
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private EditText field(LinearLayout parent, String label, int value) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(tv(label, 13, Ui.C_TEXT, false), new LinearLayout.LayoutParams(0, -2, 1));
        EditText e = new EditText(this);
        e.setText(String.valueOf(value));
        e.setTextColor(Ui.C_TEXT);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
        e.setGravity(Gravity.CENTER);
        r.addView(e, new LinearLayout.LayoutParams(dp(90), -2));
        parent.addView(r);
        return e;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("c", 0);
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF0B0F1A);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(22), dp(18), dp(30));
        sv.addView(root);

        root.addView(tv("CONFLUENCIA PRO", 24, Ui.C_TEXT, true));
        root.addView(tv("Feed exacto de Pocket Option · señales M1", 13, Ui.C_DIM, false));
        root.addView(tv("\n1) Pulsa \"Abrir Pocket Option con FEED EXACTO\".\n2) Entra con tu cuenta y abre EUR/USD OTC.\n"
                + "3) Pon el gráfico en velas de 1 minuto (M1) para que cargue el historial enseguida.\n"
                + "4) Las señales 1M salen solas al cerrar cada vela (umbral desde 70). Tienes 10 s para entrar.\n"
                + "5) Si un resultado sale mal, pulsa ✎ en el panel para corregirlo.\n"
                + "6) Exporta el historial de vez en cuando: si reinstalas la app, lo recuperas con \"Importar\".\n\n"
                + "Solo analiza; no opera por ti. Úsalo primero en cuenta DEMO.", 13, Ui.C_TEXT, false));
        Button bFeed = btn("Abrir Pocket Option con FEED EXACTO", 0xFF00838F);
        bFeed.setOnClickListener(v -> startActivity(new Intent(this, FeedActivity.class)));
        root.addView(bFeed);

        root.addView(tv("\nAJUSTES", 14, Ui.C_ACC, true));
        etPayout = field(root, "Pago del broker (%)", prefs.getInt("payout", 85));
        etThr = field(root, "Umbral de señal (0-100)", prefs.getInt("thr", 70));
        etDelay = field(root, "Tu demora al entrar (ms)", prefs.getInt("delay", 1000));
        root.addView(tv("La hora la toma sola del servidor del bróker.", 11, Ui.C_DIM, false));
        Button bSave = btn("Guardar ajustes", 0xFF2A3350);
        bSave.setOnClickListener(v -> {
            prefs.edit().putInt("payout", num(etPayout, 85, 10, 100)).putInt("thr", num(etThr, 70, 5, 95))
                    .putInt("delay", num(etDelay, 1000, 0, 4000)).apply();
            Toast.makeText(this, "Guardado", Toast.LENGTH_SHORT).show();
            refresh();
        });
        root.addView(bSave);

        root.addView(tv("\nHISTORIAL (medido por la propia app)", 14, Ui.C_ACC, true));
        tvStats = tv("", 13, Ui.C_TEXT, false);
        tvStats.setTypeface(Typeface.MONOSPACE);
        root.addView(tvStats);

        Button bExp = btn("Exportar historial (CSV)", 0xFF2A3350);
        bExp.setOnClickListener(v -> exportCsv());
        root.addView(bExp);
        Button bImp = btn("Importar historial (CSV)", 0xFF2A3350);
        bImp.setOnClickListener(v -> importCsv());
        root.addView(bImp);
        Button bDel = btn("Borrar historial", 0xFF3A2238);
        bDel.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setMessage("¿Borrar todo el historial?")
                .setPositiveButton("Borrar", (d, w) -> { prefs.edit().putString("rows", "[]").apply(); refresh(); })
                .setNegativeButton("No", null).show());
        root.addView(bDel);

        setContentView(sv);
    }

    private int num(EditText e, int def, int min, int max) {
        try { return Math.max(min, Math.min(max, Integer.parseInt(e.getText().toString().trim()))); }
        catch (Exception ex) { return def; }
    }

    @Override protected void onResume() { super.onResume(); refresh(); }

    private void refresh() {
        double payout = prefs.getInt("payout", 85) / 100.0;
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US, "Equilibrio (break-even): %.1f%%\n", Stats.breakEven(payout) * 100));
        try {
            JSONArray arr = new JSONArray(prefs.getString("rows", "[]"));
            if (arr.length() == 0) { tvStats.setText(sb.append("\nsin datos aún")); return; }
            for (String md : new String[]{"1M", "5S"}) {
                Stats st = new Stats();
                Map<String, Stats> byKey = new LinkedHashMap<>();
                Map<String, Stats> byAsset = new LinkedHashMap<>();
                List<String[]> rows = new ArrayList<>();
                int fixed = 0;
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    if (!md.equals(o.optString("mode"))) continue;
                    rows.add(new String[]{o.optString("votes"), o.optString("res"), o.optString("dir"), o.optString("sig")});
                    if (o.optBoolean("shadow")) continue;          // las señales sombra no cuentan en tu acierto
                    if (o.optBoolean("fixed")) fixed++;
                    String res = o.optString("res");
                    st.add(res);
                    Stats k = byKey.get(o.optString("key"));
                    if (k == null) { k = new Stats(); byKey.put(o.optString("key"), k); }
                    k.add(res);
                    if (o.has("asset")) {
                        Stats a = byAsset.get(o.optString("asset"));
                        if (a == null) { a = new Stats(); byAsset.put(o.optString("asset"), a); }
                        a.add(res);
                    }
                }
                if (rows.isEmpty()) continue;
                sb.append(String.format(Locale.US, "\n── MODO %s ──\nTOTAL %d  ✔%d ✘%d =%d ?%d\nAcierto %.1f%% → %s\n",
                        md, st.n, st.win, st.loss, st.draw, st.inv, st.rate() * 100, st.verdict(payout)));
                if (fixed > 0) sb.append(" (").append(fixed).append(" corregidas a mano)\n");
                sb.append("\nPor razón principal:\n");
                for (Map.Entry<String, Stats> e : byKey.entrySet()) {
                    Stats k = e.getValue();
                    sb.append(String.format(Locale.US, " %-18s %3d  %5.1f%%  %s\n", cut(e.getKey()), k.win + k.loss, k.rate() * 100, k.verdict(payout)));
                }
                if (!byAsset.isEmpty()) {
                    sb.append("\nPor par:\n");
                    for (Map.Entry<String, Stats> e : byAsset.entrySet()) {
                        Stats k = e.getValue();
                        sb.append(String.format(Locale.US, " %-18s %3d  %5.1f%%  %s\n", cut(e.getKey()), k.win + k.loss, k.rate() * 100, k.verdict(payout)));
                    }
                }
                sb.append("\nAcierto de cada módulo cuando votó:\n");
                Map<String, int[]> pm = Stats.perModule(rows);
                for (String[] mn : MOD_NAMES) {
                    int[] a = pm.get(mn[0]);
                    if (a == null) continue;
                    sb.append(String.format(Locale.US, " %-10s %3d  %5.1f%%\n", mn[1], a[1], 100.0 * a[0] / a[1]));
                }
                Learner L = new Learner(rows, Stats.breakEven(payout));
                List<String> seqRes = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    if (md.equals(o.optString("mode")) && !o.optBoolean("shadow")) seqRes.add(o.optString("res"));
                }
                int dyn = Learner.dynamicThreshold(seqRes, prefs.getInt("thr", 70));
                double[] ci = Learner.wilson(st.win, st.win + st.loss);
                sb.append(String.format(Locale.US, "Rango real del acierto (95%%): %.1f%% – %.1f%%\nUmbral actual por rachas: %d\n",
                        ci[0] * 100, ci[1] * 100, dyn));
                sb.append("\nAPRENDIZAJE\nPeso de cada módulo (1.00 = normal):\n");
                if (L.wf.isEmpty()) sb.append(" aún aprendiendo (hacen falta 20 votos por módulo)\n");
                for (String[] mn : MOD_NAMES) {
                    Double w = L.wf.get(mn[0]);
                    if (w != null) sb.append(String.format(Locale.US, " %-10s x%.2f %s\n", mn[1], w, w > 1.05 ? "▲" : w < 0.95 ? "▼" : ""));
                }
                int nb = 0, ng = 0;
                StringBuilder bl = new StringBuilder(), bo = new StringBuilder();
                for (Map.Entry<String, int[]> e : L.sigs.entrySet()) {
                    int[] a = e.getValue();
                    String line = String.format(Locale.US, " %s  ✔%d ✘%d\n", e.getKey(), a[0], a[1]);
                    if (L.blocked(e.getKey())) { bl.append(line); nb++; }
                    else if (L.boosted(e.getKey())) { bo.append(line); ng++; }
                }
                sb.append("\nSeñales BLOQUEADAS (").append(nb).append("):\n").append(nb == 0 ? " ninguna\n" : bl);
                sb.append("Señales REFORZADAS (").append(ng).append("):\n").append(ng == 0 ? " ninguna\n" : bo);
            }
        } catch (Exception e) { sb.append("\nerror leyendo historial"); }
        sb.append("\nCon menos de 100 operaciones el % no es fiable.");
        tvStats.setText(sb);
    }

    private static String cut(String s) { return s.length() > 18 ? s.substring(0, 18) : s; }

    // ---------------------------------------------------------------- exportar / importar (v4.2)
    // Antes el CSV se mandaba como texto por "Compartir" y con un historial grande la app se cerraba.
    // Ahora se guarda como archivo donde tú elijas (Descargas, Drive...). Y se puede volver a cargar.

    private static final int REQ_EXPORT = 41, REQ_IMPORT = 42;
    private static final String[] COLS = {"fecha", "modo", "par", "direccion", "fuerza", "umbral", "razon", "firma",
            "firma_pc", "conf_pc", "resultado", "sombra", "corregida", "entrada_hora", "entrada_precio",
            "salida_precio", "nota", "votos", "t_ms", "entrada_t", "salida_t"};

    private static String q(String s) {
        if (s == null) return "";
        if (s.indexOf(',') < 0 && s.indexOf('"') < 0 && s.indexOf('\n') < 0) return s;
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    private static String num(JSONObject o, String k) {
        if (!o.has(k)) return "";
        double v = o.optDouble(k, Double.NaN);
        return Double.isNaN(v) ? "" : String.format(Locale.US, "%.6f", v);
    }

    private String buildCsv(int[] count) {
        StringBuilder sb = new StringBuilder(String.join(",", COLS)).append('\n');
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        try {
            JSONArray arr = new JSONArray(prefs.getString("rows", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String entH = o.has("entryT") ? f.format(new Date((long) (o.optDouble("entryT") * 1000))) : "";
                String[] v = {f.format(new Date(o.optLong("t"))), o.optString("mode"), o.optString("asset"),
                        o.optString("dir"), String.valueOf(o.optInt("score")), o.has("thr") ? String.valueOf(o.optInt("thr")) : "",
                        o.optString("key"), o.optString("sig"), o.optString("pcsig"),
                        o.has("pcconf") ? String.valueOf(o.optInt("pcconf")) : "", o.optString("res"),
                        String.valueOf(o.optBoolean("shadow")), String.valueOf(o.optBoolean("fixed")), entH,
                        num(o, "entryP"), num(o, "exitP"), o.optString("note"), o.optString("votes"),
                        String.valueOf(o.optLong("t")), num(o, "entryT"), num(o, "exitT")};
                for (int k = 0; k < v.length; k++) { if (k > 0) sb.append(','); sb.append(q(v[k])); }
                sb.append('\n');
                count[0]++;
            }
        } catch (Exception ignored) {}
        return sb.toString();
    }

    private void exportCsv() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("text/csv");
        i.putExtra(Intent.EXTRA_TITLE, "confluencia_historial_"
                + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date()) + ".csv");
        try { startActivityForResult(i, REQ_EXPORT); }
        catch (Exception e) { Toast.makeText(this, "No se pudo abrir el selector de archivos", Toast.LENGTH_LONG).show(); }
    }

    private void importCsv() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try { startActivityForResult(i, REQ_IMPORT); }
        catch (Exception e) { Toast.makeText(this, "No se pudo abrir el selector de archivos", Toast.LENGTH_LONG).show(); }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        if (req == REQ_EXPORT) {
            int[] n = {0};
            String csv = buildCsv(n);
            try (OutputStream os = getContentResolver().openOutputStream(data.getData())) {
                os.write(csv.getBytes(StandardCharsets.UTF_8));
                Toast.makeText(this, "Historial guardado: " + n[0] + " operaciones", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "No se pudo guardar el archivo", Toast.LENGTH_LONG).show();
            }
        } else if (req == REQ_IMPORT) {
            try (InputStream is = getContentResolver().openInputStream(data.getData())) {
                List<JSONObject> rows = parseCsv(readAll(is));
                if (rows.isEmpty()) { Toast.makeText(this, "El archivo no tiene operaciones válidas", Toast.LENGTH_LONG).show(); return; }
                int added = Journal.importRows(prefs, rows);
                Toast.makeText(this, added < 0 ? "No se pudo importar" : "Importadas " + added + " operaciones (" + (rows.size() - added) + " ya estaban)", Toast.LENGTH_LONG).show();
                refresh();
            } catch (Exception e) {
                Toast.makeText(this, "No se pudo leer el archivo", Toast.LENGTH_LONG).show();
            }
        }
    }

    private static String readAll(InputStream is) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int r;
        while ((r = is.read(buf)) > 0) bo.write(buf, 0, r);
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Separa un CSV respetando comillas. */
    private static List<List<String>> splitCsv(String s) {
        List<List<String>> out = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQ = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inQ) {
                if (c == '"') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '"') { cell.append('"'); i++; }
                    else inQ = false;
                } else cell.append(c);
            } else if (c == '"') inQ = true;
            else if (c == ',') { row.add(cell.toString()); cell.setLength(0); }
            else if (c == '\n') { row.add(cell.toString()); cell.setLength(0); out.add(row); row = new ArrayList<>(); }
            else if (c != '\r' && c != '﻿') cell.append(c);
        }
        if (cell.length() > 0 || !row.isEmpty()) { row.add(cell.toString()); out.add(row); }
        return out;
    }

    /** Lee el CSV de esta versión o el de la versión anterior (v4.1) y lo pasa al formato del historial. */
    static List<JSONObject> parseCsv(String s) {
        List<JSONObject> rows = new ArrayList<>();
        List<List<String>> t = splitCsv(s);
        if (t.isEmpty()) return rows;
        Map<String, Integer> ix = new LinkedHashMap<>();
        for (int k = 0; k < t.get(0).size(); k++) ix.put(t.get(0).get(k).trim(), k);
        if (!ix.containsKey("modo") || !ix.containsKey("resultado") || !ix.containsKey("firma")) return rows;
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        for (int r = 1; r < t.size(); r++) {
            List<String> L = t.get(r);
            try {
                String mode = get(L, ix, "modo"), res = get(L, ix, "resultado");
                if (mode.isEmpty() || res.isEmpty()) continue;
                JSONObject o = new JSONObject();
                String tms = get(L, ix, "t_ms");
                long tt = !tms.isEmpty() ? Long.parseLong(tms) : f.parse(get(L, ix, "fecha")).getTime();
                o.put("t", tt);
                o.put("mode", mode);
                o.put("dir", get(L, ix, "direccion"));
                o.put("score", parseIntOr(get(L, ix, "fuerza"), 0));
                o.put("key", get(L, ix, "razon"));
                o.put("sig", get(L, ix, "firma"));
                o.put("res", res);
                o.put("shadow", "true".equals(get(L, ix, "sombra")));
                if ("true".equals(get(L, ix, "corregida"))) o.put("fixed", true);
                o.put("votes", get(L, ix, "votos"));
                o.put("src", "importado");
                putStr(o, "asset", get(L, ix, "par"));
                putStr(o, "pcsig", get(L, ix, "firma_pc"));
                putStr(o, "note", get(L, ix, "nota"));
                putNum(o, "thr", get(L, ix, "umbral"));
                putNum(o, "pcconf", get(L, ix, "conf_pc"));
                putNum(o, "entryP", get(L, ix, "entrada_precio"));
                putNum(o, "exitP", get(L, ix, "salida_precio"));
                putNum(o, "entryT", get(L, ix, "entrada_t"));
                putNum(o, "exitT", get(L, ix, "salida_t"));
                rows.add(o);
            } catch (Exception ignored) { /* fila rota: se salta */ }
        }
        return rows;
    }

    private static String get(List<String> L, Map<String, Integer> ix, String k) {
        Integer i = ix.get(k);
        return i == null || i >= L.size() ? "" : L.get(i).trim();
    }
    private static int parseIntOr(String s, int d) { try { return Integer.parseInt(s); } catch (Exception e) { return d; } }
    private static void putStr(JSONObject o, String k, String v) throws Exception { if (!v.isEmpty()) o.put(k, v); }
    private static void putNum(JSONObject o, String k, String v) throws Exception {
        if (v.isEmpty()) return;
        try { o.put(k, Double.parseDouble(v)); } catch (NumberFormatException ignored) {}
    }
}
