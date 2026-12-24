package com.snapact.ai;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class OverlayActionActivity extends AppCompatActivity {
    public static final String EXTRA_IMAGE_URI = "extra_image_uri";

    private View sheetContainer;
    private ImageView ivThumb, ivQrPreview;
    private TextView tvBadge, tvTitle, tvSummary, tvDeepResult, tvPerPersonResult, tvQrStatus;
    private ProgressBar progressBar;
    private LinearLayout contentContainer, billSplitBox, actionButtonsContainer;
    private EditText etBillTotal, etSplitPeople;
    private Button btnGenerateQrNow;

    private Uri imageUri;
    private volatile String cachedBase64Image = null;
    private String lastQrUrl = "";

    // Tách luồng AI (2 luồng để ảnh mới không phải chờ ảnh cũ) và luồng QR riêng biệt
    private final ExecutorService aiExecutor = Executors.newFixedThreadPool(2);
    private final ExecutorService qrExecutor = Executors.newSingleThreadExecutor();
    private final AtomicInteger analysisToken = new AtomicInteger(0);
    private final AtomicInteger qrToken = new AtomicInteger(0);
    private final AtomicInteger deepToken = new AtomicInteger(0);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_overlay_action);

        sheetContainer = findViewById(R.id.sheetContainer);
        ivThumb = findViewById(R.id.ivOverlayThumb);
        ivQrPreview = findViewById(R.id.ivVietQrPreview);
        tvBadge = findViewById(R.id.tvOverlayBadge);
        tvTitle = findViewById(R.id.tvOverlayTitle);
        tvSummary = findViewById(R.id.tvOverlaySummary);
        tvDeepResult = findViewById(R.id.tvDeepResult);
        tvPerPersonResult = findViewById(R.id.tvPerPersonResult);
        tvQrStatus = findViewById(R.id.tvQrStatus);
        progressBar = findViewById(R.id.progressOverlay);
        contentContainer = findViewById(R.id.overlayContentContainer);
        billSplitBox = findViewById(R.id.billSplitBox);
        actionButtonsContainer = findViewById(R.id.actionButtonsContainer);
        etBillTotal = findViewById(R.id.etBillTotal);
        etSplitPeople = findViewById(R.id.etSplitPeople);
        btnGenerateQrNow = findViewById(R.id.btnGenerateQrNow);

        findViewById(R.id.overlayRoot).setOnClickListener(v -> finish());
        findViewById(R.id.btnCloseOverlay).setOnClickListener(v -> finish());

        sheetContainer.setTranslationY(240f);
        sheetContainer.setAlpha(0f);
        sheetContainer.animate().translationY(0f).alpha(1f).setDuration(220).start();

        handleIncomingIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    private void handleIncomingIntent(Intent intent) {
        Uri incoming = (intent != null) ? intent.getData() : null;
        if (incoming == null && intent != null) {
            String uriStr = intent.getStringExtra(EXTRA_IMAGE_URI);
            if (uriStr != null && !uriStr.isEmpty()) {
                incoming = Uri.parse(uriStr);
            }
        }
        if (incoming == null) {
            finish();
            return;
        }
        imageUri = incoming;
        cachedBase64Image = null;
        lastQrUrl = "";

        final int token = analysisToken.incrementAndGet();
        deepToken.incrementAndGet();
        final Uri targetUri = imageUri;

        ivThumb.setImageDrawable(null);
        ivQrPreview.setImageDrawable(null);
        progressBar.setVisibility(View.VISIBLE);
        contentContainer.setVisibility(View.GONE);
        billSplitBox.setVisibility(View.GONE);
        tvDeepResult.setVisibility(View.GONE);
        tvQrStatus.setVisibility(View.GONE);
        ivQrPreview.setVisibility(View.GONE);
        actionButtonsContainer.removeAllViews();

        tvBadge.setText("Router Agent đang chạy...");
        tvTitle.setText("Đang nhận diện ngữ cảnh ảnh...");

        if (!aiExecutor.isShutdown()) {
            aiExecutor.execute(() -> {
                Bitmap thumb = GeminiAgentClient.decodeThumbnail(this, targetUri, AppStorage.dpToPx(this, 64));
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || token != analysisToken.get()) return;
                    if (thumb != null) ivThumb.setImageBitmap(thumb);
                });

                String b64 = GeminiAgentClient.encodeResizedImage(this, targetUri);
                if (token == analysisToken.get()) {
                    cachedBase64Image = b64;
                }
                JSONObject result = GeminiAgentClient.analyzeImageWithBase64(this, b64);

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || token != analysisToken.get()) return;
                    renderAgentResult(result);
                });
            });
        }
    }

    private void renderAgentResult(JSONObject data) {
        progressBar.setVisibility(View.GONE);
        contentContainer.setVisibility(View.VISIBLE);
        actionButtonsContainer.removeAllViews();

        String intentType = AppStorage.safeString(data, "intent", "error");
        String title = AppStorage.safeString(data, "title", "Kết quả SnapAct AI");
        String summary = AppStorage.safeString(data, "summary", "");
        String location = AppStorage.safeString(data, "location", title);
        String keyword = AppStorage.safeString(data, "search_keyword", title);

        tvTitle.setText(title);
        tvSummary.setText(summary);
        AppStorage.appendLog(this, "[" + intentType.toUpperCase(Locale.US) + "] " + title);

        if ("error".equals(intentType)) {
            tvBadge.setText("Cần kiểm tra");
            addActionButton("⚙️ Mở Cài đặt kiểm tra Gemini API Key", "#7C3AED", v -> {
                startActivity(new Intent(this, MainActivity.class));
                finish();
            });
            return;
        }

        switch (intentType) {
            case "place":
                tvBadge.setText("📍 Quán ăn & Địa điểm");
                addActionButton("📍 Xem chính xác vị trí trên Google Maps", "#16A34A",
                        v -> safeOpen(ActionIntentBuilder.openGoogleMapsSearch(location)));
                addActionButton("🧭 Chỉ đường chi tiết từ vị trí hiện tại (GPS)", "#0284C7",
                        v -> safeOpen(ActionIntentBuilder.openGoogleMapsDirections(this, location)));
                addActionButton("🍳 Hỏi AI công thức món nổi bật tại quán", "#9333EA",
                        v -> invokeDeepUtility("Món ăn",
                                "Dựa trên ảnh này, hãy gợi ý công thức nấu món ăn nổi bật nhất trong ảnh thật chi tiết (nguyên liệu + từng bước ngắn gọn)."));
                addActionButton("🗂️ Lưu quán vào Album Địa điểm", "#334155", v -> {
                    AppStorage.addAlbumEntry(this, "Địa điểm", title, location + " — " + summary, imageUri.toString());
                    markButtonSaved(v, "✅ Đã lưu vào Album Địa điểm");
                });
                break;

            case "shopping":
                tvBadge.setText("👗 Mua sắm & So sánh giá");
                addActionButton("🧡 Tìm & So sánh giá trên Shopee", "#EA580C",
                        v -> safeOpen(ActionIntentBuilder.openShopeeSearch(keyword)));
                addActionButton("💙 Tìm trên Lazada", "#2563EB",
                        v -> safeOpen(ActionIntentBuilder.openLazadaSearch(keyword)));
                addActionButton("🖤 Tìm trên TikTok Shop", "#1E293B",
                        v -> safeOpen(ActionIntentBuilder.openTikTokShopSearch(keyword)));
                addActionButton("🔍 Tra giá Google Shopping", "#0D9488",
                        v -> safeOpen(ActionIntentBuilder.openGoogleShopping(keyword)));
                addActionButton("🗂️ Lưu vào Album Mua sắm", "#334155", v -> {
                    AppStorage.addAlbumEntry(this, "Mua sắm", title, "Từ khóa: " + keyword + " — " + summary, imageUri.toString());
                    markButtonSaved(v, "✅ Đã lưu vào Album Mua sắm");
                });
                break;

            case "bill":
                tvBadge.setText("🧾 Chia Bill & VietQR / MoMo");
                long scannedTotal = data.optLong("total_amount", 0L);
                int defaultPeople = Math.max(1, data.optInt("people_count", 2));
                billSplitBox.setVisibility(View.VISIBLE);
                etBillTotal.setText(scannedTotal > 0 ? String.valueOf(scannedTotal) : "");
                etSplitPeople.setText(String.valueOf(defaultPeople));

                Runnable updateSplit = () -> {
                    hideKeyboard(etSplitPeople);
                    long currentTotal = readBillTotal();
                    int people = 1;
                    try {
                        people = Math.max(1, Integer.parseInt(etSplitPeople.getText().toString().trim()));
                    } catch (Exception ignored) {
                    }
                    long perPerson = (currentTotal > 0) ? (long) Math.ceil((double) currentTotal / people) : 0L;
                    tvPerPersonResult.setText("Mỗi người đóng: " + String.format(Locale.US, "%,dđ", perPerson) + " (" + people + " người)");
                    lastQrUrl = ActionIntentBuilder.buildVietQrUrl(this, perPerson, title);
                    loadQrBitmap(lastQrUrl);
                };

                btnGenerateQrNow.setOnClickListener(v -> updateSplit.run());
                etSplitPeople.setOnEditorActionListener((v, actionId, event) -> {
                    if (actionId == EditorInfo.IME_ACTION_DONE) {
                        updateSplit.run();
                        return true;
                    }
                    return false;
                });
                updateSplit.run();

                addActionButton("📱 Mở ảnh mã VietQR (Quét bằng MoMo / Ngân hàng)", "#9333EA", v -> {
                    if (!lastQrUrl.isEmpty()) safeOpen(new Intent(Intent.ACTION_VIEW, Uri.parse(lastQrUrl)));
                });
                addActionButton("💰 Lưu vào Sổ chi tiêu tự động", "#16A34A", v -> {
                    long amt = readBillTotal();
                    if (amt <= 0) {
                        Toast.makeText(this, "Hãy nhập tổng tiền lớn hơn 0 trước khi lưu!", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    AppStorage.addExpense(this, amt, title);
                    markButtonSaved(v, "✅ Đã cộng " + String.format(Locale.US, "%,dđ", amt) + " vào Sổ chi tiêu");
                });
                break;

            case "food":
                tvBadge.setText("🍳 Tiện ích Món ăn");
                addActionButton("👩‍🍳 Công thức nấu ăn được yêu thích nhất", "#9333EA",
                        v -> invokeDeepUtility("Món ăn",
                                "Hãy phân tích món ăn trong ảnh và cung cấp công thức nấu ăn chuẩn vị, được yêu thích nhất gồm: 1) Nguyên liệu & định lượng cho 2-3 người, 2) Các bước chế biến ngắn gọn dễ làm, 3) Bí quyết giúp món ngon chuẩn tiệm."));
                addActionButton("📍 Tìm quán bán món này gần bạn (GPS)", "#16A34A",
                        v -> safeOpen(ActionIntentBuilder.openGoogleMapsSearch(title + " gần đây")));
                addActionButton("🔥 Ước tính Calo & Thành phần dinh dưỡng", "#D97706",
                        v -> invokeDeepUtility("Món ăn",
                                "Ước tính chi tiết lượng Calo, chất đạm, tinh bột, chất béo của phần ăn trong ảnh và đưa ra lời khuyên ăn uống lành mạnh trong 5 dòng."));
                addActionButton("🗂️ Lưu vào Album Món ăn", "#334155", v -> {
                    AppStorage.addAlbumEntry(this, "Món ăn", title, summary, imageUri.toString());
                    markButtonSaved(v, "✅ Đã lưu vào Album Món ăn");
                });
                break;

            case "schedule":
                tvBadge.setText("📅 Thời khóa biểu & Lịch hẹn");
                JSONArray validItems = filterValidScheduleItems(data.optJSONArray("schedule_items"));
                if (validItems.length() > 0) {
                    StringBuilder sb = new StringBuilder("📋 Thời khóa biểu AI vừa trích xuất:\n");
                    for (int i = 0; i < validItems.length(); i++) {
                        JSONObject it = validItems.optJSONObject(i);
                        if (it == null) continue;
                        sb.append("• ")
                                .append(AppStorage.safeString(it, "day", "Lịch"))
                                .append(" | ").append(AppStorage.safeString(it, "time", ""))
                                .append(" — ").append(AppStorage.safeString(it, "subject", title));
                        String room = AppStorage.safeString(it, "room", "");
                        if (!room.isEmpty()) sb.append(" (").append(room).append(")");
                        sb.append("\n");
                    }
                    tvDeepResult.setText(sb.toString().trim());
                    tvDeepResult.setVisibility(View.VISIBLE);
                }

                addActionButton("🗓️ Lưu vào Thời khóa biểu trong SnapAct", "#9333EA", v -> {
                    JSONArray toSave = (validItems.length() > 0) ? validItems : buildSingleScheduleItem(title, location, data);
                    AppStorage.addScheduleItems(this, toSave);
                    markButtonSaved(v, "✅ Đã lưu vào tab Thời khóa biểu");
                });
                addActionButton("➕ Đồng bộ vào Google Calendar / Lịch điện thoại", "#16A34A", v -> {
                    long startMs = data.optLong("start_millis", 0L);
                    safeOpen(ActionIntentBuilder.openCalendarInsert(title, location, summary, startMs));
                });
                if (!location.isEmpty()) {
                    addActionButton("🧭 Chỉ đường tới địa điểm hẹn", "#0284C7",
                            v -> safeOpen(ActionIntentBuilder.openGoogleMapsDirections(this, location)));
                }
                break;

            case "person":
                String albumCat = AppStorage.safeString(data, "album_category", "Chân dung cá nhân");
                tvBadge.setText("🗂️ Phân loại Ảnh Thông minh");
                tvDeepResult.setText("Nhãn AI đề xuất: " + albumCat + "\nBối cảnh: " + summary);
                tvDeepResult.setVisibility(View.VISIBLE);

                addActionButton("🗂️ Phân loại & Lưu vào Album \"" + albumCat + "\"", "#9333EA", v -> {
                    AppStorage.addAlbumEntry(this, albumCat, title, summary, imageUri.toString());
                    markButtonSaved(v, "✅ Đã lưu vào Album " + albumCat);
                });
                addActionButton("👗 Tìm đồ / trang phục trong ảnh trên Shopee", "#EA580C",
                        v -> safeOpen(ActionIntentBuilder.openShopeeSearch(keyword)));
                break;

            case "howto":
                tvBadge.setText("🛠️ Hướng dẫn sử dụng (How-To AI)");
                String steps = AppStorage.safeString(data, "howto_steps", "");
                if (!steps.isEmpty()) {
                    tvDeepResult.setText(steps);
                    tvDeepResult.setVisibility(View.VISIBLE);
                }
                addActionButton("📖 Xem hướng dẫn chi tiết từng bước", "#9333EA",
                        v -> invokeDeepUtility("Tài liệu",
                                "Hãy giải thích thật rõ ràng, đánh số từng bước hướng dẫn sử dụng hoặc cách khắc phục lỗi xuất hiện trong ảnh này bằng tiếng Việt dễ hiểu nhất."));
                addActionButton("📋 Sao chép hướng dẫn", "#0284C7", v -> copyToClipboard(
                        tvDeepResult.getVisibility() == View.VISIBLE ? tvDeepResult.getText().toString() : summary));
                addActionButton("🗂️ Lưu hướng dẫn vào Kho", "#334155", v -> {
                    AppStorage.addAlbumEntry(this, "Tài liệu", title,
                            steps.isEmpty() ? summary : steps, imageUri.toString());
                    markButtonSaved(v, "✅ Đã lưu vào Kho tài liệu");
                });
                break;

            default: // safety_doc
                tvBadge.setText("🛡️ Tài liệu, Chống lừa đảo & Giao tiếp");
                String docDetail = AppStorage.safeString(data, "howto_steps", "");
                if (!docDetail.isEmpty()) {
                    tvDeepResult.setText(docDetail);
                    tvDeepResult.setVisibility(View.VISIBLE);
                }
                addActionButton("🛡️ Kiểm tra dấu hiệu lừa đảo / Điều khoản bẫy", "#DC2626",
                        v -> invokeDeepUtility("Tài liệu",
                                "Kiểm tra kỹ ảnh này có dấu hiệu lừa đảo, đường link giả mạo hoặc điều khoản bất lợi/phí ẩn nào không. Chỉ rõ mức độ rủi ro (An toàn / Cảnh báo / Nguy hiểm) và lý do."));
                addActionButton("💬 Gợi ý 3 câu trả lời tin nhắn khéo léo", "#9333EA",
                        v -> invokeDeepUtility("Tài liệu",
                                "Đọc nội dung trong ảnh và viết sẵn 3 câu trả lời tiếng Việt ngắn gọn theo 3 sắc thái: 1) Lịch sự chuyên nghiệp, 2) Khéo léo từ chối, 3) Thân thiện ngắn gọn."));
                addActionButton("📝 Dịch sang tiếng Việt & Tóm tắt 3 ý chính", "#0284C7",
                        v -> invokeDeepUtility("Tài liệu",
                                "Dịch toàn bộ nội dung quan trọng trong ảnh sang tiếng Việt tự nhiên và tóm tắt thành đúng 3 gạch đầu dòng ngắn gọn nhất."));

                String cName = AppStorage.safeString(data, "contact_name", "");
                String cPhone = AppStorage.safeString(data, "contact_phone", "");
                String cEmail = AppStorage.safeString(data, "contact_email", "");
                if (!cPhone.isEmpty() || !cEmail.isEmpty()) {
                    addActionButton("👤 Lưu nhanh vào Danh bạ (" + (cName.isEmpty() ? cPhone : cName) + ")", "#16A34A",
                            v -> safeOpen(ActionIntentBuilder.openAddContact(cName, cPhone, cEmail)));
                }
                addActionButton("📋 Sao chép kết quả", "#334155", v -> copyToClipboard(
                        tvDeepResult.getVisibility() == View.VISIBLE ? tvDeepResult.getText().toString() : summary));
                break;
        }
    }

    private long readBillTotal() {
        String raw = etBillTotal.getText().toString().replaceAll("[^0-9]", "");
        if (raw.isEmpty() || raw.length() > 14) return 0L;
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private JSONArray filterValidScheduleItems(JSONArray raw) {
        JSONArray clean = new JSONArray();
        if (raw == null) return clean;
        for (int i = 0; i < raw.length(); i++) {
            JSONObject obj = raw.optJSONObject(i);
            if (obj != null && !AppStorage.safeString(obj, "subject", "").isEmpty()) {
                clean.put(obj);
            }
        }
        return clean;
    }

    private JSONArray buildSingleScheduleItem(String title, String location, JSONObject data) {
        JSONArray arr = new JSONArray();
        try {
            JSONObject obj = new JSONObject();
            obj.put("day", AppStorage.safeString(data, "date_start", "Sắp tới"));
            obj.put("time", "Nhắc lịch");
            obj.put("subject", title);
            obj.put("room", location);
            obj.put("start_millis", data.optLong("start_millis", 0L));
            arr.put(obj);
        } catch (Exception ignored) {
        }
        return arr;
    }

    private void markButtonSaved(View v, String savedLabel) {
        if (v instanceof Button) {
            ((Button) v).setText(savedLabel);
            v.setEnabled(false);
            v.setAlpha(0.75f);
        }
        Toast.makeText(this, savedLabel, Toast.LENGTH_SHORT).show();
    }

    private void invokeDeepUtility(String saveCategory, String prompt) {
        final int token = analysisToken.get();
        final int dToken = deepToken.incrementAndGet();
        final Uri targetUri = imageUri;
        tvDeepResult.setVisibility(View.VISIBLE);
        tvDeepResult.setText("⏳ Specialist Agent đang tìm kiếm & tổng hợp chi tiết...");

        if (!aiExecutor.isShutdown()) {
            aiExecutor.execute(() -> {
                String b64 = cachedBase64Image;
                if (b64 == null || b64.isEmpty()) {
                    b64 = GeminiAgentClient.encodeResizedImage(this, targetUri);
                    if (token == analysisToken.get()) cachedBase64Image = b64;
                }
                String answer = GeminiAgentClient.runDeepUtilityWithBase64(this, b64, prompt);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || token != analysisToken.get() || dToken != deepToken.get()) return;
                    tvDeepResult.setText(answer);
                    AppStorage.addAlbumEntry(this, saveCategory, tvTitle.getText().toString(), answer, targetUri.toString());
                });
            });
        }
    }

    private void loadQrBitmap(String qrUrl) {
        final int reqId = qrToken.incrementAndGet();
        tvQrStatus.setText("⏳ Đang tạo mã VietQR...");
        tvQrStatus.setVisibility(View.VISIBLE);

        if (!qrExecutor.isShutdown()) {
            qrExecutor.execute(() -> {
                HttpURLConnection conn = null;
                try {
                    URL u = new URL(qrUrl);
                    conn = (HttpURLConnection) u.openConnection();
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(12000);
                    int httpCode = conn.getResponseCode();
                    if (httpCode != 200) {
                        runOnUiThread(() -> {
                            if (!isFinishing() && !isDestroyed() && reqId == qrToken.get()) {
                                tvQrStatus.setText("Không tạo được mã QR (kiểm tra lại Ngân hàng / Số tài khoản trong Cài đặt).");
                            }
                        });
                        return;
                    }
                    try (InputStream is = conn.getInputStream()) {
                        Bitmap bmp = BitmapFactory.decodeStream(is);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed() || reqId != qrToken.get()) return;
                            if (bmp != null) {
                                ivQrPreview.setImageBitmap(bmp);
                                ivQrPreview.setVisibility(View.VISIBLE);
                                tvQrStatus.setVisibility(View.GONE);
                            } else {
                                tvQrStatus.setText("Không tải được ảnh QR. Chạm nút bên dưới để mở trên trình duyệt.");
                            }
                        });
                    }
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed() && reqId == qrToken.get()) {
                            tvQrStatus.setText("Không tải được mã QR (kiểm tra mạng).");
                        }
                    });
                } finally {
                    if (conn != null) conn.disconnect();
                }
            });
        }
    }

    private void addActionButton(String label, String hexColor, View.OnClickListener listener) {
        MaterialButton btn = new MaterialButton(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(13.5f);
        btn.setCornerRadius(AppStorage.dpToPx(this, 12));
        btn.setInsetTop(0);
        btn.setInsetBottom(0);
        btn.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor(hexColor)));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = AppStorage.dpToPx(this, 8);
        btn.setLayoutParams(lp);
        int padH = AppStorage.dpToPx(this, 14);
        int padV = AppStorage.dpToPx(this, 12);
        btn.setPadding(padH, padV, padH, padV);
        btn.setOnClickListener(listener);
        actionButtonsContainer.addView(btn);
    }

    private void hideKeyboard(View view) {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null && view != null) {
            imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    private void safeOpen(Intent intent) {
        try {
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Không tìm thấy ứng dụng hỗ trợ liên kết này.", Toast.LENGTH_SHORT).show();
        }
    }

    private void copyToClipboard(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("SnapAct AI", text));
            Toast.makeText(this, "Đã sao chép vào bộ nhớ tạm!", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onDestroy() {
        aiExecutor.shutdownNow();
        qrExecutor.shutdownNow();
        // Gỡ tham chiếu ảnh an toàn, để hệ điều hành tự thu hồi RAM mà không gây lỗi recycled bitmap
        if (ivThumb != null) ivThumb.setImageDrawable(null);
        if (ivQrPreview != null) ivQrPreview.setImageDrawable(null);
        super.onDestroy();
    }
}
