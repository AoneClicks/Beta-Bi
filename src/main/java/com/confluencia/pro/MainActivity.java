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
                + "5) Si un resultado sale mal, tócalo en el panel para corregirlo.\n\n"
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

    private void exportCsv() {
        StringBuilder sb = new StringBuilder("fecha,modo,direccion,fuerza,razon,firma,resultado,sombra,corregida,votos\n");
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        try {
            JSONArray arr = new JSONArray(prefs.getString("rows", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                sb.append(f.format(new Date(o.optLong("t")))).append(',').append(o.optString("mode")).append(',')
                        .append(o.optString("dir")).append(',').append(o.optInt("score")).append(',')
                        .append(o.optString("key")).append(',').append(o.optString("sig")).append(',')
                        .append(o.optString("res")).append(',').append(o.optBoolean("shadow")).append(',')
                        .append(o.optBoolean("fixed")).append(",\"")
                        .append(o.optString("votes")).append("\"\n");
            }
        } catch (Exception ignored) {}
        Intent s = new Intent(Intent.ACTION_SEND);
        s.setType("text/plain");
        s.putExtra(Intent.EXTRA_SUBJECT, "confluencia_historial.csv");
        s.putExtra(Intent.EXTRA_TEXT, sb.toString());
        startActivity(Intent.createChooser(s, "Exportar historial"));
    }
}
