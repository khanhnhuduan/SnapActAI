package com.snapact.ai;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class AppStorage {
    public static final String PREFS = "snapact_v2_prefs";

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String safeString(JSONObject obj, String key, String fallback) {
        if (obj == null || obj.isNull(key)) return fallback;
        String val = obj.optString(key, fallback).trim();
        return (val.isEmpty() || "null".equalsIgnoreCase(val)) ? fallback : val;
    }

    public static int dpToPx(Context ctx, int dp) {
        float density = ctx.getResources().getDisplayMetrics().density;
        return Math.round(dp * density);
    }

    public static synchronized void appendLog(Context ctx, String message) {
        SharedPreferences p = prefs(ctx);
        String time = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String old = p.getString("agent_logs", "");
        String updated = "[" + time + "] " + message + "\n" + old;
        if (updated.length() > 4000) {
            updated = updated.substring(0, 4000);
        }
        p.edit().putString("agent_logs", updated).apply();
    }

    public static synchronized void addScheduleItems(Context ctx, JSONArray items) {
        if (items == null || items.length() == 0) return;
        SharedPreferences p = prefs(ctx);
        try {
            JSONArray existing = new JSONArray(p.getString("schedule_items", "[]"));
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item != null && !safeString(item, "subject", "").isEmpty()) {
                    existing.put(item);
                }
            }
            p.edit().putString("schedule_items", existing.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static JSONArray getScheduleItems(Context ctx) {
        try {
            return new JSONArray(prefs(ctx).getString("schedule_items", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    public static synchronized void removeScheduleItemAt(Context ctx, int index) {
        SharedPreferences p = prefs(ctx);
        try {
            JSONArray existing = new JSONArray(p.getString("schedule_items", "[]"));
            JSONArray next = new JSONArray();
            for (int i = 0; i < existing.length(); i++) {
                if (i != index) next.put(existing.get(i));
            }
            p.edit().putString("schedule_items", next.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static void clearSchedule(Context ctx) {
        prefs(ctx).edit().putString("schedule_items", "[]").apply();
    }

    public static synchronized void addAlbumEntry(Context ctx, String category, String title, String detail, String imageUri) {
        SharedPreferences p = prefs(ctx);
        try {
            JSONArray arr = new JSONArray(p.getString("album_entries", "[]"));
            JSONObject obj = new JSONObject();
            obj.put("category", category);
            obj.put("title", title);
            obj.put("detail", detail);
            obj.put("uri", imageUri == null ? "" : imageUri);
            obj.put("time", new SimpleDateFormat("dd/MM HH:mm", Locale.US).format(new Date()));

            JSONArray next = new JSONArray();
            next.put(obj);
            for (int i = 0; i < Math.min(arr.length(), 49); i++) {
                next.put(arr.get(i));
            }
            p.edit().putString("album_entries", next.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static synchronized void removeAlbumEntryAt(Context ctx, int index) {
        SharedPreferences p = prefs(ctx);
        try {
            JSONArray arr = new JSONArray(p.getString("album_entries", "[]"));
            JSONArray next = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                if (i != index) next.put(arr.get(i));
            }
            p.edit().putString("album_entries", next.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static JSONArray getAlbumEntries(Context ctx) {
        try {
            return new JSONArray(prefs(ctx).getString("album_entries", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    public static void clearAlbum(Context ctx) {
        prefs(ctx).edit().putString("album_entries", "[]").apply();
    }

    public static synchronized void addExpense(Context ctx, long amount, String title) {
        if (amount <= 0) return;
        SharedPreferences p = prefs(ctx);
        long current = p.getLong("total_expense", 0L);
        p.edit().putLong("total_expense", current + amount).apply();
        addAlbumEntry(ctx, "Hóa đơn & Chi tiêu", title,
                "Đã ghi chi tiêu: " + String.format(Locale.US, "%,dđ", amount), "");
    }

    public static long getTotalExpense(Context ctx) {
        return prefs(ctx).getLong("total_expense", 0L);
    }

    public static void resetExpense(Context ctx) {
        prefs(ctx).edit().putLong("total_expense", 0L).apply();
    }
}
