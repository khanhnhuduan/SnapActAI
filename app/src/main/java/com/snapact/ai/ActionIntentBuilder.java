package com.snapact.ai;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.location.Location;
import android.net.Uri;
import android.provider.CalendarContract;
import android.provider.ContactsContract;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

public class ActionIntentBuilder {

    public static String encode(String s) {
        if (s == null) return "";
        try {
            return URLEncoder.encode(s, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Exception e) {
            return "";
        }
    }

    public static Intent openGoogleMapsSearch(String query) {
        return new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.google.com/maps/search/?api=1&query=" + encode(query)));
    }

    public static Intent openGoogleMapsDirections(Context ctx, String destination) {
        Location loc = LocationHelper.getBestLastLocation(ctx);
        String url;
        // Chỉ truyền tọa độ origin khi vị trí GPS còn mới (< 15 phút); nếu không để Google Maps tự lấy GPS trực tiếp
        if (LocationHelper.isFresh(loc, 15 * 60_000L)) {
            url = "https://www.google.com/maps/dir/?api=1&origin="
                    + loc.getLatitude() + "," + loc.getLongitude()
                    + "&destination=" + encode(destination)
                    + "&travelmode=driving";
        } else {
            url = "https://www.google.com/maps/dir/?api=1&destination="
                    + encode(destination)
                    + "&travelmode=driving";
        }
        return new Intent(Intent.ACTION_VIEW, Uri.parse(url));
    }

    public static Intent openShopeeSearch(String keyword) {
        return new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://shopee.vn/search?keyword=" + encode(keyword)));
    }

    public static Intent openLazadaSearch(String keyword) {
        return new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.lazada.vn/catalog/?q=" + encode(keyword)));
    }

    public static Intent openTikTokShopSearch(String keyword) {
        return new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.tiktok.com/search?q=" + encode(keyword + " shop")));
    }

    public static Intent openGoogleShopping(String keyword) {
        return new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.google.com/search?tbm=shop&q=" + encode(keyword)));
    }

    public static String buildVietQrUrl(Context ctx, long amount, String title) {
        SharedPreferences p = AppStorage.prefs(ctx);
        String bank = p.getString("bank_id", "MB");
        String acc = p.getString("account_no", "").replaceAll("\\s+", "");
        String accName = p.getString("account_name", "LE DANG KHANH NHU").trim();
        if (acc.isEmpty()) acc = "0123456789";

        String note = "Chia bill " + (title == null ? "" : title);
        if (note.length() > 45) note = note.substring(0, 45);

        StringBuilder sb = new StringBuilder("https://img.vietqr.io/image/")
                .append(bank).append("-").append(acc).append("-compact2.png?addInfo=")
                .append(encode(note))
                .append("&accountName=").append(encode(accName));
        if (amount > 0) {
            sb.append("&amount=").append(amount);
        }
        return sb.toString();
    }

    public static Intent openCalendarInsert(String title, String location, String description, long startMillis) {
        Intent intent = new Intent(Intent.ACTION_INSERT)
                .setData(CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, title)
                .putExtra(CalendarContract.Events.EVENT_LOCATION, location)
                .putExtra(CalendarContract.Events.DESCRIPTION, description);
        if (startMillis > 0) {
            intent.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis);
            intent.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startMillis + 3600_000L);
        }
        return intent;
    }

    public static Intent openAddContact(String name, String phone, String email) {
        Intent intent = new Intent(Intent.ACTION_INSERT);
        intent.setType(ContactsContract.Contacts.CONTENT_TYPE);
        if (name != null && !name.isEmpty()) intent.putExtra(ContactsContract.Intents.Insert.NAME, name);
        if (phone != null && !phone.isEmpty()) intent.putExtra(ContactsContract.Intents.Insert.PHONE, phone);
        if (email != null && !email.isEmpty()) intent.putExtra(ContactsContract.Intents.Insert.EMAIL, email);
        return intent;
    }
}
