package com.confluencia.pro;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * Modo FEED EXACTO: Pocket Option (web) dentro de la app. Igual que la extensión de tu bot de PC,
 * solo ESCUCHA el flujo de precios que la página ya recibe: no envía nada al bróker y no lee contraseñas.
 */
public class FeedActivity extends Activity {

    static final String START_URL = "https://pocketoption.com/es/cabinet/demo-quick-high-low/";
    static final List<String> ORIGINS = Arrays.asList(
            "https://pocketoption.com", "https://*.pocketoption.com", "https://po.trade", "https://*.po.trade",
            "https://po.cash", "https://*.po.cash", "https://pocketoption.net", "https://*.pocketoption.net",
            "https://pocketoption.org", "https://*.pocketoption.org", "https://pocket-option.com",
            "https://*.pocket-option.com", "https://po2.trade", "https://*.po2.trade",
            "https://po.market", "https://*.po.market", "https://pocketoption.co", "https://*.pocketoption.co");

    /** El mismo "hook" de solo lectura de tu extensión (hook.js), enviando a la app en vez de a 127.0.0.1. */
    static final String HOOK = "(()=>{'use strict';if(window.__cpHook)return;window.__cpHook=true;"
            + "const N=window.WebSocket;if(typeof N!=='function')return;"
            + "const INT=/stream|history|candle|period/i;const MAX=4000000;const dec=new TextDecoder('utf-8');"
            + "const HEAD=/^4([25])(\\d*)-?(?:\\/[^,[]*,)?\\d*\\[\"([^\"\\\\]{1,64})\"/;"
            + "const out=(k,ev,d)=>{try{if(window.OTCBridge)window.OTCBridge.push(k,ev,d,Date.now());}catch(e){}};"
            + "const txt=(buf)=>{let u=new Uint8Array(buf);let i=0;while(i<u.length&&i<4&&u[i]<0x20)i++;if(i)u=u.subarray(i);return dec.decode(u);};"
            + "function attach(ws){const pend=[];ws.addEventListener('message',(ev)=>{try{const d=ev.data;"
            + "if(typeof d==='string'){const m=HEAD.exec(d);if(!m)return;const name=m[3];"
            + "if(m[1]==='5'){const n=Math.max(1,parseInt(m[2]||'1',10)||1);for(let k=0;k<n;k++)pend.push(name);if(pend.length>50)pend.splice(0,pend.length-50);return;}"
            + "if(INT.test(name)&&d.length<=MAX)out('t','',d);return;}"
            + "const name=pend.length?pend.shift():'?';if(name!=='?'&&!INT.test(name))return;"
            + "const send=(b)=>{if(b.byteLength>MAX)return;out('b',name,txt(b));};"
            + "if(d instanceof ArrayBuffer)send(d);else if(ArrayBuffer.isView(d))send(d.buffer.slice(d.byteOffset,d.byteOffset+d.byteLength));"
            + "else if(d&&typeof d.arrayBuffer==='function')d.arrayBuffer().then(send).catch(()=>{});}catch(e){}});}"
            + "function W(u,p){const ws=arguments.length>1?new N(u,p):new N(u);try{attach(ws);}catch(e){}return ws;}"
            + "W.prototype=N.prototype;for(const k of ['CONNECTING','OPEN','CLOSING','CLOSED']){try{Object.defineProperty(W,k,{value:N[k]});}catch(e){}}"
            + "Object.setPrototypeOf(W,N);window.WebSocket=W;})();";

    private final Handler h = new Handler(Looper.getMainLooper());
    private HandlerThread worker;
    private Handler wh;
    private SharedPreferences prefs;
    private WebView web;
    private final FeedBook book = new FeedBook();
    private final List<PaperTrade> open = new ArrayList<>();
    private final List<Signal> openSig = new ArrayList<>();
    private final List<String> openMode = new ArrayList<>();
    private final List<String> results = new ArrayList<>();

    private TextView tvAsset, tvSignal, tvSub, tvCount, tvDetail;
    private Button btAuto, bt5s, btFix, btMore, btHide;
    private LinearLayout panel;
    private boolean auto = true, detail = false;
    private volatile double offset = 0;          // hora del celular − hora del servidor (s)
    private volatile long signalAtLocal = 0;     // momento en que salió la última señal 1M (ms del celular)
    private volatile String signalTxt = "";
    private volatile long lastId = -1; private volatile String lastRes = "";
    private ToneGenerator tone;

    // ---------------------------------------------------------------- ajustes

    int baseThr() { return prefs.getInt("thr", 70); }
    double payout() { return prefs.getInt("payout", 85) / 100.0; }
    double delayS() { return prefs.getInt("delay", 1000) / 1000.0; }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView tv(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button chip(String s) {
        Button b = new Button(this);
        b.setText(s); b.setTextSize(11); b.setAllCaps(false); b.setTextColor(Ui.C_TEXT);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0);
        b.setPadding(dp(8), dp(2), dp(8), dp(2));
        b.setBackground(round(Ui.C_CARD, 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(28));
        lp.leftMargin = dp(4);
        b.setLayoutParams(lp);
        return b;
    }

    private GradientDrawable round(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(r));
        return g;
    }

    // ---------------------------------------------------------------- creación

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("c", 0);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        try { tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80); } catch (Exception ignored) {}
        worker = new HandlerThread("feed");
        worker.start();
        wh = new Handler(worker.getLooper());
        book.listener = (asset, closed) -> onCandleClose(asset, closed);

        FrameLayout root = new FrameLayout(this);
        web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setUserAgentString(ws.getUserAgentString().replace("; wv", ""));
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Bridge(), "OTCBridge");
        boolean early = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT);
        if (early) WebViewCompat.addDocumentStartJavaScript(web, HOOK, new HashSet<>(ORIGINS));
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView v, String url, android.graphics.Bitmap f) {
                v.evaluateJavascript(HOOK, null);       // respaldo (el hook no se instala dos veces)
            }
            @Override public void onPageFinished(WebView v, String url) {
                v.evaluateJavascript(HOOK, null);
            }
        });
        web.setWebChromeClient(new WebChromeClient());
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));

        buildPanel(root);
        setContentView(root);
        web.loadUrl(prefs.getString("feed_url", START_URL));
        h.post(tick);
    }

    @Override protected void onPause() { super.onPause(); CookieManager.getInstance().flush(); }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        try { if (web != null) { prefs.edit().putString("feed_url", web.getUrl() == null ? START_URL : web.getUrl()).apply(); web.destroy(); } } catch (Exception ignored) {}
        if (wh != null) wh.post(this::flushOpen);       // v4.2: las operaciones abiertas quedan en el historial
        if (worker != null) worker.quitSafely();
        if (tone != null) tone.release();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    /** Recibe los mensajes del hook (hilo del puente JS) y los procesa en el hilo de trabajo. */
    class Bridge {
        @JavascriptInterface
        public void push(final String kind, final String ev, final String data, final double rxMs) {
            if (data == null) return;
            wh.post(() -> process(kind, ev, data, rxMs / 1000.0));
        }
    }

    private volatile int frames = 0;

    private void process(String kind, String ev, String data, double rx) {
        frames++;
        FeedParser p = new FeedParser();
        p.feed(kind, ev, data);
        if (p.ticks.isEmpty() && p.candles.isEmpty()) return;
        book.ingest(p, rx);
        // reloj: diferencia entre el celular y el servidor del bróker (se actualiza con cada tick en vivo)
        for (Tick t : p.ticks) if (!t.hist) offset = System.currentTimeMillis() / 1000.0 - t.t;
        // operaciones PAPER abiertas
        for (Tick t : p.ticks) {
            if (t.hist) continue;
            for (int i = open.size() - 1; i >= 0; i--) {
                PaperTrade pt = open.get(i);
                if (!pt.asset.equals(t.asset)) {
                    // v4.2: cambiaste de par y ya no llegan precios de esta operación. Pasado su vencimiento
                    // (+10 s de margen) se guarda como "sin datos" en vez de quedarse abierta para siempre.
                    if (t.t > pt.entryDue + pt.duration + 10) {
                        pt.result = "inv";
                        Signal s = openSig.get(i);
                        String md = openMode.get(i);
                        open.remove(i); openSig.remove(i); openMode.remove(i);
                        finish(s, md, pt, "cambio de par");
                    }
                    continue;
                }
                if (pt.onTick(t.t, t.p)) {
                    Signal s = openSig.get(i);
                    String md = openMode.get(i);
                    open.remove(i); openSig.remove(i); openMode.remove(i);
                    finish(s, md, pt, null);
                }
            }
        }
    }

    // ---------------------------------------------------------------- decisión 1M (al cerrar cada vela)

    private void onCandleClose(String asset, FCandle closed) {
        if (!auto || !asset.equals(book.active)) return;
        double lateness = book.lastLiveT - (closed.start + 60);
        if (lateness > 5) return;                                   // el cierre llegó tarde: no se emite señal
        List<FCandle> win = book.contiguous(asset, closed.start, 80);
        if (win.size() < 31) {
            ui(asset, "CALENTANDO", Ui.C_DIM, "velas listas " + win.size() + "/31 · pon el gráfico en M1 o cambia de par y vuelve", null);
            return;
        }
        double sc = FeedBook.scale(win);
        List<Candle> cs = new ArrayList<>();
        for (int i = 0; i < win.size(); i++) cs.add(FeedBook.toCandle(win.get(i), i, sc));
        List<Candle> cl = new ArrayList<>(cs.subList(0, cs.size() - 1));
        Candle cur = cs.get(cs.size() - 1);
        List<Sample> path = new ArrayList<>();
        for (double[] tk : book.recentTicks(asset))
            if (tk[0] >= closed.start && tk[0] < closed.start + 60) path.add(new Sample((long) (tk[0] * 1000), tk[1] * sc));
        Signal s = decide(cl, cur, path, Engine.MODE_1M, "1M");
        show(asset, s, "1M");
        if (s.dir.equals("NONE")) return;
        double entryDue = book.lastLiveT + delayS();
        open.add(new PaperTrade(asset, s.dir, entryDue, 60)); openSig.add(s); openMode.add("1M");
        if (!s.shadow) { signalAtLocal = System.currentTimeMillis(); signalTxt = s.dir; alert(); }
    }

    /** Señal de 5 segundos a demanda con los ticks exactos. */
    private void run5s() {
        String asset = book.active;
        if (asset == null) { ui("—", "SIN DATOS", Ui.C_DIM, "Abre un gráfico en Pocket Option", null); return; }
        FCandle cur = book.current(asset);
        if (cur == null) return;
        List<FCandle> win = book.contiguous(asset, cur.start - 60, 80);
        List<double[]> rt = book.recentTicks(asset);
        List<double[]> last = new ArrayList<>();
        for (double[] tk : rt) if (book.lastLiveT - tk[0] <= 15) last.add(tk);
        if (win.size() < 6 || last.size() < 8) { ui(asset, "ESPERA", Ui.C_DIM, "faltan ticks (" + last.size() + "/8) o velas", null); return; }
        List<FCandle> all = new ArrayList<>(win);
        all.add(cur);
        double sc = FeedBook.scale(all);
        List<Candle> cs = new ArrayList<>();
        for (int i = 0; i < win.size(); i++) cs.add(FeedBook.toCandle(win.get(i), i, sc));
        Candle c0 = FeedBook.toCandle(cur, win.size(), sc);
        List<Sample> path = new ArrayList<>();
        for (double[] tk : last) path.add(new Sample((long) (tk[0] * 1000), tk[1] * sc));
        Signal s = decide(cs, c0, path, Engine.MODE_5S, "5S");
        show(asset, s, "5S");
        if (s.dir.equals("NONE")) return;
        open.add(new PaperTrade(asset, s.dir, book.lastLiveT + delayS(), 5)); openSig.add(s); openMode.add("5S");
        if (!s.shadow) alert();
    }

    private Signal decide(List<Candle> closed, Candle cur, List<Sample> path, int m, String md) {
        Learner L = Journal.learner(prefs, md, Stats.breakEven(payout()), results);
        int thr = Learner.dynamicThreshold(results, baseThr());
        Engine.pcThreshold = thr;
        Signal s = Engine.run(closed, cur, path, m, 1, L.wf);
        s.thrUsed = thr;
        L.apply(s, thr);
        return s;
    }

    /** v4.2: datos extra de cada operación para estudiar patrones (par, precios, hora, umbral, firma del modelo PC). */
    private static JSONObject extra(Signal s, PaperTrade pt, String note) {
        JSONObject x = new JSONObject();
        try {
            x.put("asset", pt.asset);
            if (pt.entryT > 0) { x.put("entryT", pt.entryT); x.put("entryP", pt.entryP); }
            if (pt.lastT > 0) { x.put("exitT", pt.lastT); x.put("exitP", pt.lastP); }
            x.put("thr", s.thrUsed);
            if (s.pc != null && s.pc.ready) {
                x.put("pcsig", s.pc.signature(s.dir));
                x.put("pcconf", s.pc.conf);
            }
            if (!s.note.isEmpty()) x.put("lnote", s.note);
            if (note != null) x.put("note", note);
        } catch (Exception ignored) {}
        return x;
    }

    /** Al cerrar la pantalla: las operaciones que seguían abiertas se guardan como "sin datos". */
    private void flushOpen() {
        for (int i = 0; i < open.size(); i++) {
            PaperTrade pt = open.get(i);
            Journal.add(prefs, openSig.get(i), openMode.get(i), "inv", "feed", extra(openSig.get(i), pt, "app cerrada"));
        }
        open.clear(); openSig.clear(); openMode.clear();
    }

    private void finish(Signal s, String md, PaperTrade pt, String note) {
        long id = Journal.add(prefs, s, md, pt.result, "feed", extra(s, pt, note));
        if (s.shadow) {
            ui(null, null, 0, null, "aprendido en silencio: la señal bloqueada habría sido " + pt.result);
            return;
        }
        if (note != null) {
            ui(null, null, 0, null, "la operación anterior quedó sin datos (" + note + ")");
            return;
        }
        lastId = id; lastRes = pt.result;
        String sub = String.format(Locale.US, "%s · entrada %.5f → salida %.5f", md, pt.entryP, pt.lastP);
        h.post(() -> { showFinal(pt.result, sub); refreshCount(); });
        vib(80);
    }

    // ---------------------------------------------------------------- interfaz

    private void buildPanel(FrameLayout root) {
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(10), dp(6), dp(10), dp(6));
        panel.setBackground(round(0xE6101522, 12));
        LinearLayout r1 = new LinearLayout(this);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        tvAsset = tv("FEED EXACTO · esperando datos…", 11, Ui.C_TEXT, true);
        r1.addView(tvAsset, new LinearLayout.LayoutParams(0, -2, 1));
        btAuto = chip("1M auto ✓"); bt5s = chip("5S"); btFix = chip("✎"); btMore = chip("▾"); btHide = chip("—");
        btAuto.setBackground(round(Ui.C_ACC, 8));
        btAuto.setOnClickListener(v -> {
            auto = !auto;
            btAuto.setText(auto ? "1M auto ✓" : "1M auto ✕");
            btAuto.setBackground(round(auto ? Ui.C_ACC : Ui.C_CARD, 8));
        });
        bt5s.setOnClickListener(v -> wh.post(this::run5s));
        btFix.setOnClickListener(v -> correctLast());
        btMore.setOnClickListener(v -> { detail = !detail; tvDetail.setVisibility(detail ? View.VISIBLE : View.GONE); });
        btHide.setOnClickListener(v -> {
            boolean vis = tvSignal.getVisibility() == View.VISIBLE;
            int st = vis ? View.GONE : View.VISIBLE;
            tvSignal.setVisibility(st); tvSub.setVisibility(st); tvCount.setVisibility(st);
            if (vis) tvDetail.setVisibility(View.GONE);
            btHide.setText(vis ? "+" : "—");
        });
        r1.addView(btAuto); r1.addView(bt5s); r1.addView(btFix); r1.addView(btMore); r1.addView(btHide);
        panel.addView(r1);
        tvSignal = tv("Entra a tu cuenta y abre un gráfico OTC", 18, Ui.C_TEXT, true);
        tvSignal.setGravity(Gravity.CENTER);   // v4.2: ya no corrige al tocarla (un toque sin querer dañaba el aprendizaje); usa ✎
        panel.addView(tvSignal);
        tvSub = tv("Las señales 1M salen solas al cerrar cada vela", 11, Ui.C_DIM, false);
        tvSub.setGravity(Gravity.CENTER);
        panel.addView(tvSub);
        tvCount = tv("", 10, Ui.C_DIM, false);
        tvCount.setGravity(Gravity.CENTER);
        panel.addView(tvCount);
        tvDetail = tv("", 10, Ui.C_TEXT, false);
        tvDetail.setTypeface(Typeface.MONOSPACE);
        tvDetail.setVisibility(View.GONE);
        panel.addView(tvDetail);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        lp.setMargins(dp(6), dp(6), dp(6), dp(64));
        root.addView(panel, lp);
        refreshCount();
    }

    /** Refresco cada 250 ms: estado del feed y cuenta atrás de la ventana de entrada. */
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            String a = book.active;
            if (a != null) {
                double serverNow = System.currentTimeMillis() / 1000.0 - offset;
                int sec = (int) (serverNow % 60);
                double silent = System.currentTimeMillis() / 1000.0 - book.lastRx;
                tvAsset.setText(String.format(Locale.US, "%s · %s · vela %02ds%s", a.replace("_otc", " OTC").replace("_", "/"),
                        fmt(book.lastLiveP), sec, silent > 20 ? " · ⚠ sin precios" : ""));
            } else {
                tvAsset.setText(frames == 0 ? "FEED EXACTO · esperando datos… (abre un gráfico)"
                        : "FEED EXACTO · " + frames + " mensajes, esperando precios en vivo…");
            }
            if (a != null) {
                long dt = System.currentTimeMillis() - signalAtLocal;
                if (signalAtLocal > 0 && dt < 10000) {
                    tvSub.setText("¡ENTRA YA! " + signalTxt + " · exp 1 min · quedan " + (10 - dt / 1000) + " s para entrar");
                } else if (signalAtLocal > 0 && dt < 11000) {
                    tvSub.setText("Ventana cerrada: si no entraste, no entres tarde");
                }
            }
            h.postDelayed(this, 250);
        }
    };

    static String fmt(double p) {
        if (p == 0) return "—";
        return p >= 100 ? String.format(Locale.US, "%.3f", p) : String.format(Locale.US, "%.5f", p);
    }

    private void ui(String asset, String big, int color, String sub, String status) {
        h.post(() -> {
            if (big != null) { tvSignal.setText(big); tvSignal.setTextColor(color); }
            if (sub != null) tvSub.setText(sub);
            if (status != null) tvCount.setText(status);
        });
    }

    private void show(String asset, Signal s, String md) {
        StringBuilder d = new StringBuilder();
        for (Mod m : s.mods) {
            String bar;
            if (m.weight <= 0) bar = m.veto ? "FILTRO" : "  ok  ";
            else {
                int n = (int) Math.round(Math.abs(m.vote) * 4);
                StringBuilder b = new StringBuilder(m.vote >= 0 ? "▲" : "▼");
                for (int j = 0; j < 4; j++) b.append(j < n ? '■' : '·');
                bar = b.toString();
            }
            d.append(String.format(Locale.US, "%-10s %s %s\n", m.name, bar, m.text));
        }
        final String det = d.toString();
        h.post(() -> {
            tvDetail.setText(det);
            boolean up = s.dir.equals("CALL");
            if (s.dir.equals("NONE")) {
                tvSignal.setText("NO ENTRES"); tvSignal.setTextColor(Ui.C_DIM);
                tvSub.setText(s.veto.isEmpty() ? "sin ventaja (fuerza " + s.score + ", umbral " + s.thrUsed + ")" : s.veto);
            } else if (s.shadow) {
                tvSignal.setText("NO ENTRES"); tvSignal.setTextColor(Ui.C_DIM);
                tvSub.setText((up ? "▲ " : "▼ ") + s.note + " · la verifico en silencio");
            } else {
                tvSignal.setText((up ? "▲ CALL " : "▼ PUT ") + md);
                tvSignal.setTextColor(up ? Ui.C_UP : Ui.C_DN);
                tvSub.setText("fuerza " + Math.abs(s.score) + " · " + s.key
                        + (s.pc != null && !s.pc.signal.equals("WAIT") ? " · modelo PC ✓" : "")
                        + (s.note.isEmpty() ? "" : " · " + s.note)
                        + (md.equals("5S") ? " · ¡ENTRA YA!" : ""));
            }
        });
    }

    private void showFinal(String res, String sub) {
        String txt; int col;
        switch (res) {
            case "win": txt = "✔ ACIERTO"; col = Ui.C_UP; break;
            case "loss": txt = "✘ FALLO"; col = Ui.C_DN; break;
            case "draw": txt = "= EMPATE"; col = Ui.C_DIM; break;
            default: txt = "? SIN DATOS"; col = Ui.C_DIM;
        }
        tvSignal.setText(txt); tvSignal.setTextColor(col);
        if (sub != null) tvSub.setText(sub);
    }

    /** v4.2: corrección explícita con el botón ✎: eliges el resultado real de la última operación. */
    private void correctLast() {
        final long id = lastId;
        if (id < 0) { tvSub.setText("Aún no hay una operación terminada para corregir"); return; }
        final String[] codes = {"win", "loss", "draw"};
        final String[] names = {"✔ Acierto", "✘ Fallo", "= Empate"};
        String now = lastRes.equals("win") ? "acierto" : lastRes.equals("loss") ? "fallo" : lastRes.equals("draw") ? "empate" : "sin datos";
        new AlertDialog.Builder(this)
                .setTitle("Corregir la última operación (la app marcó: " + now + ")")
                .setItems(names, (d, w) -> {
                    if (!Journal.fix(prefs, id, codes[w])) { tvSub.setText("No se encontró la operación en el historial"); return; }
                    if (id == lastId) lastRes = codes[w];
                    showFinal(codes[w], "corregido a mano ✓");
                    refreshCount();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void refreshCount() {
        StringBuilder sb = new StringBuilder();
        for (String md : new String[]{"1M", "5S"}) {
            Stats st = Journal.stats(prefs, md);
            if (st.win + st.loss + st.draw == 0) continue;
            if (sb.length() > 0) sb.append("   ");
            sb.append(String.format(Locale.US, "%s ✔%d ✘%d =%d %.1f%% %s", md, st.win, st.loss, st.draw, st.rate() * 100, st.verdict(payout())));
        }
        sb.append(String.format(Locale.US, "\nequilibrio %.1f%% · ✎ corrige la última operación", Stats.breakEven(payout()) * 100));
        tvCount.setText(sb);
    }

    private void alert() {
        vib(250);
        try { if (tone != null) tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 300); } catch (Exception ignored) {}
    }

    private void vib(long ms) {
        try { ((Vibrator) getSystemService(VIBRATOR_SERVICE)).vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)); }
        catch (Exception ignored) {}
    }
}
