package com.confluencia.pro;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Historial compartido (mismo formato que usa el escáner). */
final class Journal {
    private Journal() {}

    static final int MAX_ROWS = 3000;
    private static long lastId = 0;

    /**
     * Guarda una operación terminada y devuelve su id (o -1 si falla).
     * v4.2: cada fila lleva un id único, así la corrección a mano siempre toca la fila correcta
     * aunque el historial ya haya llegado al tope y se borren las más viejas.
     * extra: datos para estudiar patrones (par, precios, hora, umbral, firma del modelo PC...). Puede ser null.
     */
    static synchronized long add(SharedPreferences prefs, Signal s, String mode, String res, String src, JSONObject extra) {
        try {
            JSONArray arr = new JSONArray(prefs.getString("rows", "[]"));
            long now = System.currentTimeMillis();
            long id = Math.max(now, lastId + 1);
            lastId = id;
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("t", now);
            o.put("mode", mode);
            o.put("dir", s.dir);
            o.put("score", s.score);
            o.put("key", s.key);
            o.put("sig", s.sig());
            o.put("res", res);
            o.put("shadow", s.shadow);
            o.put("votes", s.votes());
            o.put("src", src);
            if (extra != null) {
                JSONArray names = extra.names();
                if (names != null)
                    for (int i = 0; i < names.length(); i++) o.put(names.getString(i), extra.get(names.getString(i)));
            }
            arr.put(o);
            prefs.edit().putString("rows", trim(arr).toString()).apply();
            return id;
        } catch (Exception e) { return -1; }
    }

    private static JSONArray trim(JSONArray arr) throws Exception {
        if (arr.length() <= MAX_ROWS) return arr;
        JSONArray b = new JSONArray();
        for (int i = arr.length() - MAX_ROWS; i < arr.length(); i++) b.put(arr.get(i));
        return b;
    }

    /** Corrige a mano el resultado de la fila con ese id. */
    static synchronized boolean fix(SharedPreferences prefs, long id, String res) {
        try {
            JSONArray arr = new JSONArray(prefs.getString("rows", "[]"));
            for (int i = arr.length() - 1; i >= 0; i--) {
                JSONObject o = arr.getJSONObject(i);
                if (o.optLong("id", -1) != id) continue;
                o.put("res", res);
                o.put("fixed", true);
                prefs.edit().putString("rows", arr.toString()).apply();
                return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    /** Clave para no importar dos veces la misma fila (al segundo, porque el CSV guarda la hora sin milisegundos). */
    private static String dupKey(JSONObject o) {
        return (o.optLong("t") / 1000) + "|" + o.optString("mode") + "|" + o.optString("sig") + "|" + o.optString("res");
    }

    /** Agrega filas importadas de un CSV, sin duplicar, y deja todo ordenado por fecha. Devuelve cuántas entraron. */
    static synchronized int importRows(SharedPreferences prefs, List<JSONObject> rows) {
        try {
            JSONArray arr = new JSONArray(prefs.getString("rows", "[]"));
            List<JSONObject> all = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < arr.length(); i++) { JSONObject o = arr.getJSONObject(i); all.add(o); seen.add(dupKey(o)); }
            int added = 0;
            for (JSONObject o : rows) {
                if (!seen.add(dupKey(o))) continue;
                if (!o.has("id")) { lastId = Math.max(lastId + 1, o.optLong("t")); o.put("id", lastId); }
                all.add(o);
                added++;
            }
            Collections.sort(all, (a, b) -> Long.compare(a.optLong("t"), b.optLong("t")));
            JSONArray out = new JSONArray();
            for (JSONObject o : all) out.put(o);
            prefs.edit().putString("rows", trim(out).toString()).apply();
            return added;
        } catch (Exception e) { return -1; }
    }

    /** Aprendizaje del modo; deja en results la secuencia de resultados reales (sin sombra). */
    static Learner learner(SharedPreferences prefs, String mode, double be, List<String> results) {
        List<String[]> rows = new ArrayList<>();
        results.clear();
        try {
            JSONArray arr = new JSONArray(prefs.getString("rows", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (!mode.equals(o.optString("mode"))) continue;
                rows.add(new String[]{o.optString("votes"), o.optString("res"), o.optString("dir"), o.optString("sig")});
                if (!o.optBoolean("shadow")) results.add(o.optString("res"));
            }
        } catch (Exception ignored) {}
        return new Learner(rows, be);
    }

    static Stats stats(SharedPreferences prefs, String mode) {
        Stats st = new Stats();
        try {
            JSONArray arr = new JSONArray(prefs.getString("rows", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (mode.equals(o.optString("mode")) && !o.optBoolean("shadow")) st.add(o.optString("res"));
            }
        } catch (Exception ignored) {}
        return st;
    }
}
