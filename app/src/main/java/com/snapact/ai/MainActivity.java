package com.snapact.ai;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private static final int REQ_BASIC_PERMS = 2001;
    private static final String STATE_CAMERA_URI = "state_camera_uri";
    private static final String STATE_TAB_ID = "state_tab_id";

    private static final String[] BANK_CODES = {"MB", "VCB", "TCB", "ACB", "BIDV", "ICB", "TPB", "VPB", "STB", "VIB", "OCB"};
    private static final String[] BANK_LABELS = {
            "MB - MB Bank", "VCB - Vietcombank", "TCB - Techcombank", "ACB - Á Châu",
            "BIDV - BIDV", "ICB - VietinBank", "TPB - TPBank", "VPB - VPBank",
            "STB - Sacombank", "VIB - VIB", "OCB - OCB"
    };
    private static final String[] ALBUM_FILTERS = {
            "Tất cả", "Chân dung cá nhân", "Nhóm bạn & Gia đình", "Món ăn",
            "Địa điểm", "Mua sắm", "Hóa đơn & Chi tiêu", "Tài liệu"
    };

    private View tabHome, tabSchedule, tabAlbum, tabSettings;
    private TextView tvTopBadge, tvServiceStatus, tvPermSummary, tvTotalExpense, tvLogs;
    private Button btnToggleService;
    private LinearLayout scheduleListContainer, albumListContainer;
    private EditText etApiKey, etAccountNo, etAccountName;
    private Spinner spinnerBank, spinnerAlbumFilter;
    private BottomNavigationView bottomNav;

    private SharedPreferences prefs;
    private Uri pendingCameraUri;
    private int currentTabId = R.id.nav_home;
    private int permRequestCount = 0;
    private final ExecutorService bgCleanupExecutor = Executors.newSingleThreadExecutor();

    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener =
            (sharedPreferences, key) -> {
                if ("agent_logs".equals(key) && currentTabId == R.id.nav_settings) {
                    runOnUiThread(this::refreshSettingsLogs);
                }
            };

    private final ActivityResultLauncher<String> pickGalleryLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) openOverlayWithUri(uri);
            });

    private final ActivityResultLauncher<Uri> takePictureLauncher =
            registerForActivityResult(new ActivityResultContracts.TakePicture(), success -> {
                if (Boolean.TRUE.equals(success) && pendingCameraUri != null) {
                    openOverlayWithUri(pendingCameraUri);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = AppStorage.prefs(this);

        if (savedInstanceState != null) {
            String savedUri = savedInstanceState.getString(STATE_CAMERA_URI, "");
            if (!savedUri.isEmpty()) pendingCameraUri = Uri.parse(savedUri);
            currentTabId = savedInstanceState.getInt(STATE_TAB_ID, R.id.nav_home);
        }

        tabHome = findViewById(R.id.tabHome);
        tabSchedule = findViewById(R.id.tabSchedule);
        tabAlbum = findViewById(R.id.tabAlbum);
        tabSettings = findViewById(R.id.tabSettings);
        bottomNav = findViewById(R.id.bottomNav);

        tvTopBadge = findViewById(R.id.tvTopBadge);
        tvServiceStatus = findViewById(R.id.tvServiceStatus);
        tvPermSummary = findViewById(R.id.tvPermSummary);
        tvTotalExpense = findViewById(R.id.tvTotalExpense);
        tvLogs = findViewById(R.id.tvLogs);
        btnToggleService = findViewById(R.id.btnToggleService);
        scheduleListContainer = findViewById(R.id.scheduleListContainer);
        albumListContainer = findViewById(R.id.albumListContainer);

        etApiKey = findViewById(R.id.etApiKey);
        etAccountNo = findViewById(R.id.etAccountNo);
        etAccountName = findViewById(R.id.etAccountName);
        spinnerBank = findViewById(R.id.spinnerBank);
        spinnerAlbumFilter = findViewById(R.id.spinnerAlbumFilter);

        setupDarkSpinner(spinnerBank, BANK_LABELS);
        setupDarkSpinner(spinnerAlbumFilter, ALBUM_FILTERS);
        spinnerAlbumFilter.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (currentTabId == R.id.nav_album) {
                    renderAlbumTab();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        loadSettings();
        setupButtons();
        bottomNav.setSelectedItemId(currentTabId);
        setupBottomNav();
        switchTab(currentTabId);

        cleanupOldCameraCache();

        if (!prefs.getBoolean("onboarding_perms_asked", false)) {
            prefs.edit().putBoolean("onboarding_perms_asked", true).apply();
            requestAllBasicPermissions();
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (pendingCameraUri != null) {
            outState.putString(STATE_CAMERA_URI, pendingCameraUri.toString());
        }
        outState.putInt(STATE_TAB_ID, currentTabId);
    }

    @Override
    protected void onResume() {
        super.onResume();
        prefs.registerOnSharedPreferenceChangeListener(prefsListener);
        refreshCurrentTab();
    }

    @Override
    protected void onPause() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        bgCleanupExecutor.shutdownNow();
        super.onDestroy();
    }

    private void cleanupOldCameraCache() {
        if (bgCleanupExecutor.isShutdown()) return;
        bgCleanupExecutor.execute(() -> {
            try {
                File dir = new File(getCacheDir(), "camera");
                File[] files = dir.listFiles();
                if (files == null) return;
                long cutoff = System.currentTimeMillis() - 24L * 3600L * 1000L;
                for (File f : files) {
                    if (f.lastModified() < cutoff) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
            } catch (Exception ignored) {
            }
        });
    }

    private void setupButtons() {
        btnToggleService.setOnClickListener(v -> {
            saveSettings();
            if (ScreenshotService.isRunning) {
                stopService(new Intent(this, ScreenshotService.class));
                AppStorage.appendLog(this, "Người dùng tắt nút tím chạy ngầm.");
                btnToggleService.postDelayed(this::refreshHomeTab, 250);
            } else {
                if (!hasImagePermission()) {
                    Toast.makeText(this, "Vui lòng chọn 'Cho phép tất cả' cho quyền Ảnh để bắt ảnh chụp màn hình!", Toast.LENGTH_LONG).show();
                    requestAllBasicPermissions();
                    return;
                }
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "Hãy bật quyền 'Hiển thị trên ứng dụng khác' để hiện nút tròn màu tím!", Toast.LENGTH_LONG).show();
                    openOverlayPermissionSettings();
                    return;
                }
                ContextCompat.startForegroundService(this, new Intent(this, ScreenshotService.class));
                AppStorage.appendLog(this, "Đã bật Nút tròn màu tím chạy ngầm.");
                Toast.makeText(this, "Đã bật! Hãy chụp ảnh màn hình ở bất kỳ app nào.", Toast.LENGTH_SHORT).show();
                btnToggleService.postDelayed(this::refreshHomeTab, 300);
            }
        });

        findViewById(R.id.btnSnapCamera).setOnClickListener(v -> launchCameraSnap());
        findViewById(R.id.btnPickGallery).setOnClickListener(v -> pickGalleryLauncher.launch("image/*"));

        findViewById(R.id.btnPreviewBubble).setOnClickListener(v -> {
            if (!hasImagePermission()) {
                Toast.makeText(this, "Cấp quyền Ảnh trước để nút tím đọc được ảnh chụp gần nhất!", Toast.LENGTH_LONG).show();
                requestAllBasicPermissions();
                return;
            }
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Cần bật quyền Overlay trước để hiện nút tròn màu tím!", Toast.LENGTH_LONG).show();
                openOverlayPermissionSettings();
                return;
            }
            Intent demo = new Intent(this, ScreenshotService.class);
            demo.setAction(ScreenshotService.ACTION_SHOW_DEMO_BUBBLE);
            ContextCompat.startForegroundService(this, demo);
            Toast.makeText(this, "Nút tròn màu tím vừa xuất hiện ở cạnh phải màn hình!", Toast.LENGTH_SHORT).show();
            btnToggleService.postDelayed(this::refreshHomeTab, 300);
        });

        findViewById(R.id.btnGrantAllPerms).setOnClickListener(v -> requestAllBasicPermissions());
        findViewById(R.id.btnGrantOverlay).setOnClickListener(v -> openOverlayPermissionSettings());

        findViewById(R.id.btnSaveConfig).setOnClickListener(v -> {
            saveSettings();
            Toast.makeText(this, "Đã lưu cấu hình thành công!", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btnClearLogs).setOnClickListener(v -> {
            prefs.edit().remove("agent_logs").apply();
            refreshSettingsLogs();
        });

        findViewById(R.id.btnClearSchedule).setOnClickListener(v -> {
            AppStorage.clearSchedule(this);
            renderScheduleTab();
            Toast.makeText(this, "Đã xóa toàn bộ thời khóa biểu.", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btnClearAlbum).setOnClickListener(v -> {
            AppStorage.clearAlbum(this);
            renderAlbumTab();
            Toast.makeText(this, "Đã dọn sạch kho ảnh lưu trữ.", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btnResetExpense).setOnClickListener(v -> {
            AppStorage.resetExpense(this);
            renderAlbumTab();
            Toast.makeText(this, "Đã đặt lại sổ chi tiêu về 0đ.", Toast.LENGTH_SHORT).show();
        });
    }

    private void setupBottomNav() {
        bottomNav.setOnItemSelectedListener(item -> {
            switchTab(item.getItemId());
            return true;
        });
    }

    private void switchTab(int tabId) {
        currentTabId = tabId;
        tabHome.setVisibility(tabId == R.id.nav_home ? View.VISIBLE : View.GONE);
        tabSchedule.setVisibility(tabId == R.id.nav_schedule ? View.VISIBLE : View.GONE);
        tabAlbum.setVisibility(tabId == R.id.nav_album ? View.VISIBLE : View.GONE);
        tabSettings.setVisibility(tabId == R.id.nav_settings ? View.VISIBLE : View.GONE);
        refreshCurrentTab();
    }

    private void refreshCurrentTab() {
        updateHeaderStatus();
        if (currentTabId == R.id.nav_home) {
            refreshHomeTab();
        } else if (currentTabId == R.id.nav_schedule) {
            renderScheduleTab();
        } else if (currentTabId == R.id.nav_album) {
            renderAlbumTab();
        } else if (currentTabId == R.id.nav_settings) {
            refreshSettingsLogs();
        }
    }

    private void updateHeaderStatus() {
        if (ScreenshotService.isRunning) {
            tvTopBadge.setText("Đang bật");
            tvTopBadge.setTextColor(Color.parseColor("#4ADE80"));
        } else {
            tvTopBadge.setText("Đang tắt");
            tvTopBadge.setTextColor(Color.parseColor("#CBD5E1"));
        }
    }

    private void refreshHomeTab() {
        updateHeaderStatus();
        if (ScreenshotService.isRunning) {
            tvServiceStatus.setText("Nút tròn màu tím: ĐANG HOẠT ĐỘNG");
            btnToggleService.setText("TẮT NÚT TÍM CHẠY NGẦM");
            btnToggleService.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#DC2626")));
        } else {
            tvServiceStatus.setText("Nút tròn màu tím: Đang tắt");
            btnToggleService.setText("BẬT NÚT TÍM CHẠY NGẦM");
            btnToggleService.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#9333EA")));
        }

        boolean pOverlay = Settings.canDrawOverlays(this);
        boolean pImg = hasImagePermission();
        boolean pCam = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
        boolean pLoc = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean pCal = ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED;
        boolean aiReady = GeminiAgentClient.isAiReady(this);
        String aiLabel = GeminiAgentClient.getConnectionStatusLabel(this);
        
        tvPermSummary.setText(
            (aiReady ? "✅" : "⚠️") + " Máy chủ AI: " + aiLabel + "\n"
                        + (pOverlay ? "✅" : "⚠️") + " Hiển thị trên app khác (Nút tròn màu tím)\n"
                        + (pImg ? "✅" : "⚠️") + " Ảnh & Thư viện (Bắt ảnh chụp màn hình)\n"
                        + (pCam ? "✅" : "⚠️") + " Camera (Quét hóa đơn, món ăn, thiết bị)\n"
                        + (pLoc ? "✅" : "⚠️") + " Vị trí GPS (Tìm quán & Chỉ đường chi tiết)\n"
                        + (pCal ? "✅" : "⚠️") + " Lịch (Đồng bộ thời khóa biểu & lịch hẹn)"
        );
    }

    private void refreshSettingsLogs() {
        String logs = prefs.getString("agent_logs", "");
        tvLogs.setText(logs.isEmpty() ? "Chưa có hoạt động nào." : logs);
    }

    private void launchCameraSnap() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            requestAllBasicPermissions();
            Toast.makeText(this, "Vui lòng cấp quyền Camera để chụp trực tiếp!", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            File dir = new File(getCacheDir(), "camera");
            if (!dir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            }
            File photo = new File(dir, "snap_" + System.currentTimeMillis() + ".jpg");
            pendingCameraUri = FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", photo);
            takePictureLauncher.launch(pendingCameraUri);
        } catch (Exception e) {
            Toast.makeText(this, "Không mở được Camera: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void openOverlayWithUri(Uri uri) {
        Intent intent = new Intent(this, OverlayActionActivity.class);
        intent.setData(uri);
        intent.putExtra(OverlayActionActivity.EXTRA_IMAGE_URI, uri.toString());
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(intent);
    }

    private void openOverlayPermissionSettings() {
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        startActivity(intent);
    }

    private void openAppDetailSettings() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName()));
        startActivity(intent);
    }

    private boolean hasImagePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestAllBasicPermissions() {
        List<String> needed = new ArrayList<>();
        String[] perms = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                ? new String[]{
                        Manifest.permission.READ_MEDIA_IMAGES,
                        Manifest.permission.POST_NOTIFICATIONS,
                        Manifest.permission.CAMERA,
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.READ_CALENDAR,
                        Manifest.permission.WRITE_CALENDAR
                }
                : new String[]{
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.CAMERA,
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.READ_CALENDAR,
                        Manifest.permission.WRITE_CALENDAR
                };

        for (String p : perms) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                needed.add(p);
            }
        }
        if (!needed.isEmpty()) {
            permRequestCount++;
            if (permRequestCount > 2) {
                new AlertDialog.Builder(this)
                        .setTitle("Mở Cài đặt cấp quyền")
                        .setMessage("Một số quyền đã bị từ chối trước đó. Bạn có muốn mở trang Cài đặt ứng dụng để bật thủ công không?")
                        .setPositiveButton("Mở Cài đặt", (d, w) -> openAppDetailSettings())
                        .setNegativeButton("Để sau", null)
                        .show();
                return;
            }
            ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), REQ_BASIC_PERMS);
        } else {
            Toast.makeText(this, "Tất cả quyền cơ bản đã được cấp!", Toast.LENGTH_SHORT).show();
            refreshHomeTab();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshHomeTab();
    }

    private void renderScheduleTab() {
        scheduleListContainer.removeAllViews();
        JSONArray items = AppStorage.getScheduleItems(this);
        if (items.length() == 0) {
            TextView empty = new TextView(this);
            empty.setText("Chưa có lịch nào. Hãy chụp màn hình thời khóa biểu hoặc tin nhắn lịch hẹn rồi bấm nút tròn màu tím!");
            empty.setTextColor(Color.parseColor("#94A3B8"));
            int p = AppStorage.dpToPx(this, 10);
            empty.setPadding(p, p * 2, p, p * 2);
            scheduleListContainer.addView(empty);
            return;
        }

        int padH = AppStorage.dpToPx(this, 14);
        int padV = AppStorage.dpToPx(this, 12);

        for (int i = 0; i < items.length(); i++) {
            final int itemIndex = i;
            JSONObject obj = items.optJSONObject(i);
            if (obj == null) continue;

            String day = AppStorage.safeString(obj, "day", "Lịch hẹn");
            String time = AppStorage.safeString(obj, "time", "");
            String subject = AppStorage.safeString(obj, "subject", "Sự kiện");
            String room = AppStorage.safeString(obj, "room", "");
            long startMs = obj.optLong("start_millis", 0L);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.bg_card);
            card.setPadding(padH, padV, padH, padV);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = AppStorage.dpToPx(this, 10);
            card.setLayoutParams(lp);

            TextView tvHead = new TextView(this);
            tvHead.setText("🕒 " + day + (time.isEmpty() ? "" : " • " + time));
            tvHead.setTextColor(Color.parseColor("#C084FC"));
            tvHead.setTextSize(12.5f);

            TextView tvSub = new TextView(this);
            tvSub.setText(subject);
            tvSub.setTextColor(Color.WHITE);
            tvSub.setTextSize(15.5f);
            tvSub.setPadding(0, AppStorage.dpToPx(this, 4), 0, AppStorage.dpToPx(this, 3));

            TextView tvRoom = new TextView(this);
            tvRoom.setText(room.isEmpty() ? "Chạm nút bên dưới để đồng bộ Google Calendar" : "📍 " + room);
            tvRoom.setTextColor(Color.parseColor("#94A3B8"));
            tvRoom.setTextSize(12.5f);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = AppStorage.dpToPx(this, 8);
            row.setLayoutParams(rowLp);

            MaterialButton btnSync = new MaterialButton(this);
            btnSync.setText("➕ Thêm vào Lịch");
            btnSync.setAllCaps(false);
            btnSync.setTextSize(12f);
            btnSync.setTextColor(Color.WHITE);
            btnSync.setCornerRadius(AppStorage.dpToPx(this, 10));
            btnSync.setInsetTop(0);
            btnSync.setInsetBottom(0);
            btnSync.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#7C3AED")));
            LinearLayout.LayoutParams syncLp = new LinearLayout.LayoutParams(
                    0, AppStorage.dpToPx(this, 38), 1f);
            syncLp.setMarginEnd(AppStorage.dpToPx(this, 8));
            btnSync.setLayoutParams(syncLp);
            btnSync.setOnClickListener(v -> {
                try {
                    startActivity(ActionIntentBuilder.openCalendarInsert(subject, room, day + " " + time, startMs));
                } catch (Exception e) {
                    Toast.makeText(this, "Không tìm thấy ứng dụng Lịch.", Toast.LENGTH_SHORT).show();
                }
            });

            MaterialButton btnDel = new MaterialButton(this);
            btnDel.setText("Xóa");
            btnDel.setAllCaps(false);
            btnDel.setTextSize(12f);
            btnDel.setTextColor(Color.parseColor("#FCA5A5"));
            btnDel.setCornerRadius(AppStorage.dpToPx(this, 10));
            btnDel.setInsetTop(0);
            btnDel.setInsetBottom(0);
            btnDel.setMinWidth(0);
            btnDel.setMinimumWidth(0);
            btnDel.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#1E293B")));
            btnDel.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, AppStorage.dpToPx(this, 38)));
            btnDel.setOnClickListener(v -> {
                AppStorage.removeScheduleItemAt(this, itemIndex);
                renderScheduleTab();
            });

            row.addView(btnSync);
            row.addView(btnDel);

            card.addView(tvHead);
            card.addView(tvSub);
            card.addView(tvRoom);
            card.addView(row);
            scheduleListContainer.addView(card);
        }
    }

    private void renderAlbumTab() {
        tvTotalExpense.setText(String.format(Locale.US, "%,dđ", AppStorage.getTotalExpense(this)));
        albumListContainer.removeAllViews();

        String filter = spinnerAlbumFilter.getSelectedItem() != null
                ? spinnerAlbumFilter.getSelectedItem().toString() : "Tất cả";
        JSONArray entries = AppStorage.getAlbumEntries(this);
        int shown = 0;

        int padH = AppStorage.dpToPx(this, 14);
        int padV = AppStorage.dpToPx(this, 12);

        for (int i = 0; i < entries.length(); i++) {
            final int entryIndex = i;
            JSONObject obj = entries.optJSONObject(i);
            if (obj == null) continue;

            String cat = AppStorage.safeString(obj, "category", "Tài liệu");
            if (!"Tất cả".equals(filter) && !cat.equalsIgnoreCase(filter)) continue;
            shown++;

            String title = AppStorage.safeString(obj, "title", "Mục đã lưu");
            String detail = AppStorage.safeString(obj, "detail", "");
            String time = AppStorage.safeString(obj, "time", "");

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.bg_card);
            card.setPadding(padH, padV, padH, padV);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = AppStorage.dpToPx(this, 10);
            card.setLayoutParams(lp);

            TextView tvCat = new TextView(this);
            tvCat.setText("🏷️ " + cat + " • " + time);
            tvCat.setTextColor(Color.parseColor("#38BDF8"));
            tvCat.setTextSize(12f);

            TextView tvT = new TextView(this);
            tvT.setText(title);
            tvT.setTextColor(Color.WHITE);
            tvT.setTextSize(15f);
            tvT.setPadding(0, AppStorage.dpToPx(this, 4), 0, AppStorage.dpToPx(this, 4));

            TextView tvD = new TextView(this);
            tvD.setText(detail);
            tvD.setMaxLines(4);
            tvD.setEllipsize(TextUtils.TruncateAt.END);
            tvD.setTextColor(Color.parseColor("#CBD5E1"));
            tvD.setTextSize(12.8f);

            card.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(detail)
                    .setPositiveButton("Sao chép", (d, w) -> {
                        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("SnapAct AI", detail));
                            Toast.makeText(this, "Đã sao chép nội dung!", Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNeutralButton("Xóa mục này", (d, w) -> {
                        AppStorage.removeAlbumEntryAt(this, entryIndex);
                        renderAlbumTab();
                    })
                    .setNegativeButton("Đóng", null)
                    .show());

            card.addView(tvCat);
            card.addView(tvT);
            card.addView(tvD);
            albumListContainer.addView(card);
        }

        if (shown == 0) {
            TextView empty = new TextView(this);
            empty.setText("Chưa có mục nào trong phân mục này.");
            empty.setTextColor(Color.parseColor("#94A3B8"));
            int p = AppStorage.dpToPx(this, 10);
            empty.setPadding(p, p * 2, p, p * 2);
            albumListContainer.addView(empty);
        }
    }

    private void loadSettings() {
        etApiKey.setText(prefs.getString("gemini_api_key", ""));
        etAccountNo.setText(prefs.getString("account_no", ""));
        etAccountName.setText(prefs.getString("account_name", "LE DANG KHANH NHU"));
        String bank = prefs.getString("bank_id", "MB");
        int idx = Arrays.asList(BANK_CODES).indexOf(bank);
        if (idx >= 0) spinnerBank.setSelection(idx);
    }

    private void saveSettings() {
        int pos = spinnerBank.getSelectedItemPosition();
        String bankCode = (pos >= 0 && pos < BANK_CODES.length) ? BANK_CODES[pos] : "MB";
        prefs.edit()
                .putString("gemini_api_key", etApiKey.getText().toString().replaceAll("\\s+", ""))
                .putString("bank_id", bankCode)
                .putString("account_no", etAccountNo.getText().toString().replaceAll("\\s+", ""))
                .putString("account_name", etAccountName.getText().toString().trim().toUpperCase(Locale.US))
                .apply();
    }

    private void setupDarkSpinner(Spinner spinner, String[] items) {
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_dropdown_item, items) {
            @NonNull
            @Override
            public View getView(int position, View convertView, @NonNull ViewGroup parent) {
                TextView tv = (TextView) super.getView(position, convertView, parent);
                tv.setTextColor(Color.parseColor("#F8FAFC"));
                tv.setTextSize(14f);
                return tv;
            }

            @Override
            public View getDropDownView(int position, View convertView, @NonNull ViewGroup parent) {
                TextView tv = (TextView) super.getDropDownView(position, convertView, parent);
                tv.setTextColor(Color.parseColor("#F8FAFC"));
                tv.setBackgroundColor(Color.parseColor("#162033"));
                int pad = AppStorage.dpToPx(MainActivity.this, 12);
                tv.setPadding(pad, pad, pad, pad);
                return tv;
            }
        };
        spinner.setAdapter(adapter);
    }
}
