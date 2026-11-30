package com.confluencia.pro;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Historial compartido (mismo formato que usa el escáner). */
final class Journal {
    private Journal() {}

    static synchronized int add(SharedPreferences prefs, Signal s, String mode, String res, String src) {
        try {
            JSONArray arr = new JSONArray(prefs.getString("rows", "[]"));
            JSONObject o = new JSONObject();
            o.put("t", System.currentTimeMillis());
            o.put("mode", mode);
            o.put("dir", s.dir);
            o.put("score", s.score);
            o.put("key", s.key);
            o.put("sig", s.sig());
            o.put("res", res);
            o.put("shadow", s.shadow);
            o.put("votes", s.votes());
            o.put("src", src);
            arr.put(o);
            if (arr.length() > 3000) {
                JSONArray b = new JSONArray();
                for (int i = arr.length() - 3000; i < arr.length(); i++) b.put(arr.get(i));
                arr = b;
            }
            prefs.edit().putString("rows", arr.toString()).apply();
            return arr.length() - 1;
        } catch (Exception e) { return -1; }
    }

    static synchronized void fix(SharedPreferences prefs, int idx, String res) {
        try {
            JSONArray arr = new JSONArray(prefs.getString("rows", "[]"));
            if (idx < 0 || idx >= arr.length()) return;
            JSONObject o = arr.getJSONObject(idx);
            o.put("res", res);
            o.put("fixed", true);
            prefs.edit().putString("rows", arr.toString()).apply();
        } catch (Exception ignored) {}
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
