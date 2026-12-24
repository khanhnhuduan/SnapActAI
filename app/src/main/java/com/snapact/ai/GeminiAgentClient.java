package com.snapact.ai;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.location.Location;
import android.net.Uri;
import android.util.Base64;

import androidx.exifinterface.media.ExifInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class GeminiAgentClient {
    private static final String BASE_URL = "[https://generativelanguage.googleapis.com/v1beta/models/](https://generativelanguage.googleapis.com/v1beta/models/)";
    private static final String PRIMARY_MODEL = "gemini-2.5-flash";
    private static final String FALLBACK_MODEL = "gemini-2.5-flash-lite";

    public static class ApiCallResult {
        public final boolean ok;
        public final int httpCode;
        public final String text;
        public final String errorMessage;

        public ApiCallResult(boolean ok, int httpCode, String text, String errorMessage) {
            this.ok = ok;
            this.httpCode = httpCode;
            this.text = text;
            this.errorMessage = errorMessage;
        }
    }

    public static String getActiveProxyUrl(Context ctx) {
        SharedPreferences p = AppStorage.prefs(ctx);
        String customProxy = p.getString("proxy_url", "").trim();
        if (!customProxy.isEmpty()) return customProxy;
        String builtIn = BuildConfig.DEFAULT_PROXY_URL != null ? BuildConfig.DEFAULT_PROXY_URL.trim() : "";
        return builtIn;
    }

    public static String getCustomApiKey(Context ctx) {
        return AppStorage.prefs(ctx).getString("gemini_api_key", "").replaceAll("\\s+", "");
    }

    public static boolean isAiReady(Context ctx) {
        return !getActiveProxyUrl(ctx).isEmpty() || !getCustomApiKey(ctx).isEmpty();
    }

    public static String getConnectionStatusLabel(Context ctx) {
        String proxy = getActiveProxyUrl(ctx);
        if (!proxy.isEmpty()) {
            return "Đã kết nối Máy chủ Proxy (Dùng ngay không cần nhập Key)";
        }
        if (!getCustomApiKey(ctx).isEmpty()) {
            return "Đang dùng API Key dự phòng";
        }
        return "Chưa gắn link Proxy — kiểm tra lại cấu hình";
    }

    public static JSONObject analyzeImageWithBase64(Context ctx, String base64Image) {
        try {
            if (!isAiReady(ctx)) {
                return errorJson("Ứng dụng chưa được gắn link Máy chủ Proxy. Hãy kiểm tra Secret SNAPACT_PROXY_URL trên GitHub.");
            }
            if (base64Image == null || base64Image.isEmpty()) {
                return errorJson("Không thể đọc được ảnh vừa chụp. Vui lòng thử lại.");
            }

            String nowStr = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date());
            Location loc = LocationHelper.getBestLastLocation(ctx);
            String gpsInfo = (loc != null)
                    ? String.format(Locale.US, "%.5f, %.5f", loc.getLatitude(), loc.getLongitude())
                    : "Không rõ GPS (mặc định Việt Nam)";

            String prompt = "Thời gian hiện tại: " + nowStr + ". Tọa độ GPS người dùng: " + gpsInfo + ".\n"
                    + "Bạn là SnapAct Visual Router Agent (đa năng). Phân tích nhanh ảnh chụp này và chọn ĐÚNG 1 intent chính phù hợp nhất:\n"
                    + "1) \"place\": quán ăn, quán cafe, địa điểm trên TikTok/Facebook/ảnh biển hiệu.\n"
                    + "2) \"shopping\": quần áo, váy, giày dép, túi xách, đồ công nghệ, đồ gia dụng cần tìm mua/xem giá.\n"
                    + "3) \"bill\": hóa đơn ăn uống, bill siêu thị, biên lai thanh toán có tổng tiền.\n"
                    + "4) \"food\": hình ảnh món ăn/đồ uống ngon (xem công thức nấu ăn, calo hoặc tìm quán bán).\n"
                    + "5) \"schedule\": thời khóa biểu, lịch học, lịch thi, poster sự kiện, tin nhắn hẹn giờ.\n"
                    + "6) \"person\": ảnh chụp con người, chân dung, selfie, ảnh nhóm bạn/gia đình cần phân loại album.\n"
                    + "7) \"howto\": bảng điều khiển thiết bị (máy giặt/điều hòa), nhãn thuốc/mỹ phẩm, màn hình lỗi máy tính/app cần hướng dẫn sử dụng.\n"
                    + "8) \"safety_doc\": tin nhắn nghi lừa đảo, hợp đồng, trang tài liệu/slide, đoạn chat khó xử, mật khẩu Wi-Fi/danh thiếp.\n\n"
                    + "Trả về JSON thuần đúng cấu trúc sau (không trả null cho chuỗi, total_amount là số nguyên VND, nếu không phải schedule thì để schedule_items là mảng rỗng []):\n"
                    + "{\n"
                    + "  \"intent\": \"place|shopping|bill|food|schedule|person|howto|safety_doc\",\n"
                    + "  \"title\": \"Tiêu đề ngắn gọn\",\n"
                    + "  \"summary\": \"Tóm tắt thông minh 2-3 dòng hữu ích bằng tiếng Việt\",\n"
                    + "  \"location\": \"Tên quán + địa chỉ chính xác nhất tìm thấy trong ảnh\",\n"
                    + "  \"search_keyword\": \"Từ khóa tìm kiếm tiếng Việt chuẩn nhất trên Shopee/Lazada\",\n"
                    + "  \"total_amount\": 0,\n"
                    + "  \"people_count\": 2,\n"
                    + "  \"album_category\": \"Chân dung cá nhân|Nhóm bạn & Gia đình|Món ăn|Địa điểm|Mua sắm|Tài liệu\",\n"
                    + "  \"date_start\": \"yyyy-MM-dd HH:mm\",\n"
                    + "  \"schedule_items\": [],\n"
                    + "  \"howto_steps\": \"Hướng dẫn/cảnh báo ngắn gọn từng bước nếu có\",\n"
                    + "  \"contact_name\": \"\", \"contact_phone\": \"\", \"contact_email\": \"\"\n"
                    + "}";

            ApiCallResult res = executeAiRequest(ctx, prompt, base64Image, true);
            if (!res.ok) {
                return errorJson(res.errorMessage);
            }

            String text = res.text;
            if (text.startsWith("```")) {
                text = text.replaceAll("^```[a-zA-Z]*\\s*", "").replaceAll("```\\s*$", "").trim();
            }
            int firstBrace = text.indexOf('{');
            int lastBrace = text.lastIndexOf('}');
            if (firstBrace >= 0 && lastBrace > firstBrace) {
                text = text.substring(firstBrace, lastBrace + 1);
            }

            JSONObject parsed = new JSONObject(text);
            parsed.put("total_amount", parseSafeLong(parsed.opt("total_amount"), 0L));
            int people = (int) parseSafeLong(parsed.opt("people_count"), 2L);
            parsed.put("people_count", people > 0 ? people : 2);

            String dateStart = AppStorage.safeString(parsed, "date_start", "");
            if (!dateStart.isEmpty()) {
                try {
                    SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
                    Date d = sdf.parse(dateStart);
                    if (d != null) parsed.put("start_millis", d.getTime());
                } catch (Exception ignored) {
                }
            }
            return parsed;
        } catch (Exception e) {
            return errorJson("Lỗi phân tích AI: " + e.getMessage());
        }
    }

    public static String runDeepUtilityWithBase64(Context ctx, String base64Image, String userTaskPrompt) {
        try {
            if (!isAiReady(ctx)) return "Chưa cấu hình Máy chủ Proxy hoặc API Key trong phần Cài đặt.";
            if (base64Image == null || base64Image.isEmpty()) return "Không có dữ liệu ảnh để phân tích sâu.";

            ApiCallResult res = executeAiRequest(ctx, userTaskPrompt, base64Image, false);
            return res.ok ? res.text : res.errorMessage;
        } catch (Exception e) {
            return "Lỗi xử lý tiện ích: " + e.getMessage();
        }
    }

    private static ApiCallResult executeAiRequest(Context ctx, String prompt, String base64Img, boolean forceJson) {
        String proxyUrl = getActiveProxyUrl(ctx);
        if (!proxyUrl.isEmpty()) {
            return callBackendProxy(proxyUrl, prompt, base64Img, forceJson);
        }
        String apiKey = getCustomApiKey(ctx);
        return callDirectGeminiWithFallback(apiKey, prompt, base64Img, forceJson);
    }

    private static ApiCallResult callBackendProxy(String proxyUrl, String prompt, String base64Img, boolean forceJson) {
        HttpURLConnection conn = null;
        try {
            JSONObject payload = new JSONObject()
                    .put("appToken", BuildConfig.APP_TOKEN)
                    .put("prompt", prompt)
                    .put("imageBase64", base64Img)
                    .put("forceJson", forceJson);

            URL url = new URL(proxyUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setDoOutput(true);
            conn.setConnectTimeout(18000);
            conn.setReadTimeout(35000);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            String responseBody;

            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String redirectUrl = conn.getHeaderField("Location");
                conn.disconnect();
                conn = null;
                if (redirectUrl == null || redirectUrl.isEmpty()) {
                    return new ApiCallResult(false, code, "", "Máy chủ Proxy chuyển hướng thiếu địa chỉ.");
                }
                if (redirectUrl.contains("accounts.google.com")) {
                    return new ApiCallResult(false, 401, "",
                            "Máy chủ Proxy chưa bật quyền truy cập 'Bất kỳ ai (Anyone)'. Hãy triển khai lại trên Google Apps Script.");
                }
                responseBody = fetchRedirectResponse(redirectUrl, 0);
            } else {
                responseBody = readAll(code == 200 ? conn.getInputStream() : conn.getErrorStream());
                if (code != 200) {
                    return new ApiCallResult(false, code, "", "Máy chủ Proxy báo lỗi (mã " + code + ").");
                }
            }

            if (responseBody == null || responseBody.trim().isEmpty()) {
                return new ApiCallResult(false, -1, "", "Máy chủ Proxy không trả về dữ liệu.");
            }

            String trimmed = responseBody.trim();
            if (trimmed.startsWith("<")) {
                return new ApiCallResult(false, 403, "",
                        "Link Proxy trả về trang HTML thay vì JSON. Kiểm tra lại quyền 'Anyone (Bất kỳ ai)' khi triển khai Web App.");
            }

            JSONObject json = new JSONObject(trimmed);
            if (!json.optBoolean("ok", false)) {
                String err = AppStorage.safeString(json, "error", "Máy chủ Proxy không xử lý được yêu cầu.");
                return new ApiCallResult(false, json.optInt("httpCode", 500), "", err);
            }

            String text = AppStorage.safeString(json, "text", "");
            if (text.isEmpty()) {
                return new ApiCallResult(false, 200, "", "AI trả về nội dung rỗng. Hãy thử lại.");
            }
            return new ApiCallResult(true, 200, text, "");
        } catch (Exception e) {
            return new ApiCallResult(false, -1, "", "Lỗi kết nối Máy chủ Proxy: " + e.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String fetchRedirectResponse(String targetUrl, int depth) throws Exception {
        if (depth > 4) return "";
        HttpURLConnection conn = null;
        try {
            URL url = new URL(targetUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(18000);
            conn.setReadTimeout(35000);

            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String next = conn.getHeaderField("Location");
                conn.disconnect();
                conn = null;
                if (next == null || next.isEmpty() || next.contains("accounts.google.com")) {
                    return "<html>auth_required</html>";
                }
                return fetchRedirectResponse(next, depth + 1);
            }
            return readAll(code == 200 ? conn.getInputStream() : conn.getErrorStream());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAll(InputStream stream) throws Exception {
        if (stream == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    private static ApiCallResult callDirectGeminiWithFallback(String apiKey, String prompt, String base64Img, boolean forceJson) {
        ApiCallResult first = callDirectGeminiApi(PRIMARY_MODEL, apiKey, prompt, base64Img, forceJson, true);
        if (first.ok) return first;
        if (first.httpCode == 400) {
            ApiCallResult retryPlain = callDirectGeminiApi(PRIMARY_MODEL, apiKey, prompt, base64Img, forceJson, false);
            if (retryPlain.ok) return retryPlain;
        }
        if (first.httpCode == 429 || first.httpCode == 503 || first.httpCode == 500 || first.httpCode == 404) {
            ApiCallResult fallback = callDirectGeminiApi(FALLBACK_MODEL, apiKey, prompt, base64Img, forceJson, false);
            if (fallback.ok) return fallback;
        }
        return first;
    }

    private static ApiCallResult callDirectGeminiApi(String model, String apiKey, String prompt,
                                                     String base64Img, boolean forceJson, boolean disableThinking) {
        HttpURLConnection conn = null;
        try {
            JSONObject textPart = new JSONObject().put("text", prompt);
            JSONObject inlineData = new JSONObject()
                    .put("mime_type", "image/jpeg")
                    .put("data", base64Img);
            JSONObject imgPart = new JSONObject().put("inline_data", inlineData);

            JSONObject content = new JSONObject()
                    .put("parts", new JSONArray().put(textPart).put(imgPart));
            JSONObject payload = new JSONObject()
                    .put("contents", new JSONArray().put(content));

            JSONObject genConfig = new JSONObject();
            if (disableThinking) {
                genConfig.put("thinkingConfig", new JSONObject().put("thinkingBudget", 0));
            }
            if (forceJson) {
                genConfig.put("responseMimeType", "application/json");
            }
            if (genConfig.length() > 0) {
                payload.put("generationConfig", genConfig);
            }

            URL url = new URL(BASE_URL + model + ":generateContent");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("x-goog-api-key", apiKey);
            conn.setDoOutput(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            String body = readAll(code == 200 ? conn.getInputStream() : conn.getErrorStream());

            if (code != 200) {
                String friendly = "Lỗi Gemini API (" + code + ").";
                if (code == 400 || code == 401 || code == 403) {
                    friendly = "API Key không hợp lệ hoặc chưa được cấp quyền (mã " + code + ").";
                } else if (code == 429) {
                    friendly = "API miễn phí đang quá tải lượt gọi trong phút (mã 429). Vui lòng thử lại sau 10 giây.";
                }
                return new ApiCallResult(false, code, "", friendly);
            }

            JSONObject root = new JSONObject(body);
            JSONArray candidates = root.optJSONArray("candidates");
            if (candidates == null || candidates.length() == 0) {
                return new ApiCallResult(false, 200, "", "AI không trả về nội dung cho ảnh này.");
            }

            JSONObject firstCandidate = candidates.optJSONObject(0);
            JSONObject contentObj = (firstCandidate != null) ? firstCandidate.optJSONObject("content") : null;
            JSONArray parts = (contentObj != null) ? contentObj.optJSONArray("parts") : null;
            if (parts == null || parts.length() == 0) {
                return new ApiCallResult(false, 200, "", "AI không thể xử lý ảnh này (có thể bị chặn bởi bộ lọc an toàn).");
            }

            StringBuilder answer = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                JSONObject p = parts.optJSONObject(i);
                if (p == null || p.optBoolean("thought", false)) continue;
                String t = p.optString("text", "");
                if (!t.isEmpty()) answer.append(t);
            }

            String finalText = answer.toString().trim();
            if (finalText.isEmpty()) {
                return new ApiCallResult(false, 200, "", "Phản hồi từ AI rỗng. Hãy thử chụp rõ nét hơn.");
            }
            return new ApiCallResult(true, 200, finalText, "");
        } catch (Exception e) {
            return new ApiCallResult(false, -1, "", "Lỗi kết nối mạng tới Gemini AI: " + e.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static JSONObject errorJson(String msg) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("intent", "error");
            obj.put("title", "Chưa thể phân tích ảnh");
            obj.put("summary", msg);
        } catch (Exception ignored) {
        }
        return obj;
    }

    private static long parseSafeLong(Object raw, long fallback) {
        if (raw == null || raw == JSONObject.NULL) return fallback;
        if (raw instanceof Number) return Math.round(((Number) raw).doubleValue());
        String s = raw.toString().trim().replaceAll("\\.0+$", "");
        String digits = s.replaceAll("[^0-9]", "");
        if (digits.isEmpty() || digits.length() > 15) return fallback;
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int readExifRotationDegrees(Context ctx, Uri uri) {
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) return 0;
            ExifInterface exif = new ExifInterface(is);
            int orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            switch (orientation) {
                case ExifInterface.ORIENTATION_ROTATE_90:
                    return 90;
                case ExifInterface.ORIENTATION_ROTATE_180:
                    return 180;
                case ExifInterface.ORIENTATION_ROTATE_270:
                    return 270;
                default:
                    return 0;
            }
        } catch (Exception e) {
            return 0;
        }
    }

    private static Bitmap rotateIfNeeded(Bitmap src, int degrees) {
        if (src == null || degrees == 0) return src;
        try {
            Matrix m = new Matrix();
            m.postRotate(degrees);
            Bitmap rotated = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
            if (rotated != src) {
                src.recycle();
            }
            return rotated;
        } catch (Exception e) {
            return src;
        }
    }

    public static Bitmap decodeThumbnail(Context ctx, Uri uri, int targetSizePx) {
        try {
            int degrees = readExifRotationDegrees(ctx, uri);

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                BitmapFactory.decodeStream(is, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

            int minDim = Math.min(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while ((minDim / (sample * 2)) >= targetSizePx) {
                sample *= 2;
            }

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;

            Bitmap raw;
            try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                raw = BitmapFactory.decodeStream(is, null, opts);
            }
            return rotateIfNeeded(raw, degrees);
        } catch (Exception e) {
            return null;
        }
    }

    public static String encodeResizedImage(Context ctx, Uri uri) {
        try {
            int degrees = readExifRotationDegrees(ctx, uri);

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                BitmapFactory.decodeStream(is, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            int sampleSize = 1;
            while ((maxDim / sampleSize) > 1280) {
                sampleSize *= 2;
            }

            BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
            decodeOpts.inSampleSize = sampleSize;
            decodeOpts.inPreferredConfig = Bitmap.Config.RGB_565;

            Bitmap bitmap;
            try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                bitmap = BitmapFactory.decodeStream(is, null, decodeOpts);
            }
            if (bitmap == null) return null;

            bitmap = rotateIfNeeded(bitmap, degrees);
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                bitmap.compress(Bitmap.CompressFormat.JPEG, 78, baos);
                return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
            } finally {
                bitmap.recycle();
            }
        } catch (Exception e) {
            return null;
        }
    }
}
