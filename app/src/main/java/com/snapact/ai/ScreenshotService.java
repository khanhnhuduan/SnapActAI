package com.snapact.ai;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentUris;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.PixelFormat;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ScreenshotService extends Service {
    public static volatile boolean isRunning = false;
    public static final String ACTION_SHOW_DEMO_BUBBLE = "com.snapact.ai.SHOW_DEMO_BUBBLE";

    private static final String BG_CHANNEL_ID = "snapact_bg_v2";
    private static final String FALLBACK_CHANNEL_ID = "snapact_fallback_v2";

    private ContentObserver screenshotObserver;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private WindowManager windowManager;
    private View floatingBubbleView;
    private SharedPreferences prefs;
    private int pendingRetries = 0;

    private final Runnable checkRunnable = () -> {
        if (!executor.isShutdown()) {
            executor.execute(this::checkLatestScreenshot);
        }
    };

    private final Runnable autoHideBubbleRunnable = this::removeFloatingBubble;

    @Override
    public void onCreate() {
        super.onCreate();
        isRunning = true;
        prefs = AppStorage.prefs(this);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        createChannels();

        Intent openApp = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 0, openApp, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new NotificationCompat.Builder(this, BG_CHANNEL_ID)
                .setContentTitle("SnapAct AI đang canh chụp màn hình")
                .setContentText("Chụp màn hình ở bất kỳ app nào để hiện nút tròn màu tím")
                .setSmallIcon(R.drawable.ic_sparkle)
                .setContentIntent(openPi)
                .setOngoing(true)
                .build();

        startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        startWatchingScreenshots();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_SHOW_DEMO_BUBBLE.equals(intent.getAction())) {
            if (!executor.isShutdown()) {
                executor.execute(() -> {
                    Uri latest = findMostRecentImageUri();
                    mainHandler.post(() -> showPurpleFloatingBubble(latest));
                });
            }
        }
        return START_STICKY;
    }

    private void startWatchingScreenshots() {
        screenshotObserver = new ContentObserver(mainHandler) {
            @Override
            public void onChange(boolean selfChange, Uri uri) {
                super.onChange(selfChange, uri);
                pendingRetries = 0;
                mainHandler.removeCallbacks(checkRunnable);
                mainHandler.postDelayed(checkRunnable, 1000);
            }
        };

        getContentResolver().registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                screenshotObserver
        );
    }

    private synchronized void checkLatestScreenshot() {
        String[] projection = {
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.IS_PENDING,
                MediaStore.Images.Media.DATE_ADDED
        };

        try (Cursor cursor = getContentResolver().query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                MediaStore.Images.Media.DATE_ADDED + " DESC")) {

            if (cursor != null && cursor.moveToFirst()) {
                long id = cursor.getLong(0);
                String name = cursor.getString(1) != null ? cursor.getString(1).toLowerCase(Locale.ROOT) : "";
                String path = cursor.getString(2) != null ? cursor.getString(2).toLowerCase(Locale.ROOT) : "";
                int isPending = cursor.getInt(3);
                long dateAdded = cursor.getLong(4);
                long nowSec = System.currentTimeMillis() / 1000L;

                long lastId = prefs.getLong("last_screenshot_id", -1L);
                boolean isScreenshot = name.contains("screenshot")
                        || path.contains("screenshot")
                        || name.contains("screen_")
                        || name.contains("chụp màn hình")
                        || path.contains("chụp màn hình");
                boolean isFresh = Math.abs(nowSec - dateAdded) <= 45;

                if (isPending == 1 && isScreenshot && isFresh && pendingRetries < 3) {
                    pendingRetries++;
                    mainHandler.removeCallbacks(checkRunnable);
                    mainHandler.postDelayed(checkRunnable, 900);
                    return;
                }

                if (isPending == 0 && id != lastId && isScreenshot && isFresh) {
                    pendingRetries = 0;
                    prefs.edit().putLong("last_screenshot_id", id).apply();
                    Uri imageUri = ContentUris.withAppendedId(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
                    AppStorage.appendLog(this, "Phát hiện ảnh chụp màn hình -> Hiện nút tròn màu tím.");
                    mainHandler.post(() -> showPurpleFloatingBubble(imageUri));
                }
            }
        } catch (Exception e) {
            AppStorage.appendLog(this, "Lỗi theo dõi ảnh chụp: " + e.getMessage());
        }
    }

    private Uri findMostRecentImageUri() {
        String[] projection = { MediaStore.Images.Media._ID };
        try (Cursor c = getContentResolver().query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection, null, null, MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            if (c != null && c.moveToFirst()) {
                return ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void showPurpleFloatingBubble(Uri screenshotUri) {
        removeFloatingBubble();

        if (!Settings.canDrawOverlays(this)) {
            showFallbackNotification(screenshotUri);
            return;
        }

        try {
            ContextThemeWrapper themedCtx = new ContextThemeWrapper(this, R.style.Theme_SnapAct);
            floatingBubbleView = LayoutInflater.from(themedCtx).inflate(R.layout.layout_floating_bubble, null);

            DisplayMetrics dm = getResources().getDisplayMetrics();
            final int screenW = dm.widthPixels;
            final int screenH = dm.heightPixels;
            final int bubbleSizePx = AppStorage.dpToPx(this, 74);
            final int minY = AppStorage.dpToPx(this, 24);
            final int maxY = Math.max(minY, screenH - bubbleSizePx - AppStorage.dpToPx(this, 48));

            final WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT);

            params.gravity = Gravity.TOP | Gravity.RIGHT;
            params.x = AppStorage.dpToPx(this, 12);
            params.y = AppStorage.dpToPx(this, 180);

            View animWrapper = floatingBubbleView.findViewById(R.id.bubbleAnimWrapper);
            View bubbleCircle = floatingBubbleView.findViewById(R.id.bubbleCircle);
            View closeBtn = floatingBubbleView.findViewById(R.id.btnCloseBubble);

            closeBtn.setOnClickListener(v -> removeFloatingBubble());

            bubbleCircle.setOnTouchListener(new View.OnTouchListener() {
                private int initialX, initialY;
                private float initialTouchX, initialTouchY;
                private boolean moved;
                private final int touchSlop = AppStorage.dpToPx(ScreenshotService.this, 8);

                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    switch (event.getAction()) {
                        case MotionEvent.ACTION_DOWN:
                            initialX = params.x;
                            initialY = params.y;
                            initialTouchX = event.getRawX();
                            initialTouchY = event.getRawY();
                            moved = false;
                            mainHandler.removeCallbacks(autoHideBubbleRunnable);
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            int dx = (int) (initialTouchX - event.getRawX());
                            int dy = (int) (event.getRawY() - initialTouchY);
                            if (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop) moved = true;
                            params.x = Math.max(0, Math.min(screenW - bubbleSizePx, initialX + dx));
                            params.y = Math.max(minY, Math.min(maxY, initialY + dy));
                            if (floatingBubbleView != null && windowManager != null) {
                                windowManager.updateViewLayout(floatingBubbleView, params);
                            }
                            return true;
                        case MotionEvent.ACTION_UP:
                            if (!moved) {
                                v.performClick();
                                removeFloatingBubble();
                                launchOverlayAction(screenshotUri);
                            } else {
                                scheduleAutoHideBubble();
                            }
                            return true;
                        case MotionEvent.ACTION_CANCEL:
                            scheduleAutoHideBubble();
                            return true;
                    }
                    return false;
                }
            });

            windowManager.addView(floatingBubbleView, params);
            // Hiệu ứng bật nút trên child wrapper (tránh lỗi clip trên root WindowManager)
            animWrapper.setScaleX(0.4f);
            animWrapper.setScaleY(0.4f);
            animWrapper.setAlpha(0f);
            animWrapper.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220).start();

            scheduleAutoHideBubble();
        } catch (Exception e) {
            AppStorage.appendLog(this, "Không thể vẽ nút nổi: " + e.getMessage());
            showFallbackNotification(screenshotUri);
        }
    }

    private void scheduleAutoHideBubble() {
        mainHandler.removeCallbacks(autoHideBubbleRunnable);
        mainHandler.postDelayed(autoHideBubbleRunnable, 9000);
    }

    private void launchOverlayAction(Uri screenshotUri) {
        if (screenshotUri == null) {
            Toast.makeText(this, "Chưa có ảnh nào trong thư viện để phân tích!", Toast.LENGTH_SHORT).show();
            Intent openMain = new Intent(this, MainActivity.class);
            openMain.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(openMain);
            return;
        }
        Intent intent = new Intent(this, OverlayActionActivity.class);
        intent.setData(screenshotUri);
        intent.putExtra(OverlayActionActivity.EXTRA_IMAGE_URI, screenshotUri.toString());
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(intent);
    }

    private void showFallbackNotification(Uri screenshotUri) {
        if (screenshotUri == null) return;
        Intent intent = new Intent(this, OverlayActionActivity.class);
        intent.setData(screenshotUri);
        intent.putExtra(OverlayActionActivity.EXTRA_IMAGE_URI, screenshotUri.toString());
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_GRANT_READ_URI_PERMISSION);

        PendingIntent pi = PendingIntent.getActivity(
                this, (int) (System.currentTimeMillis() % 100000), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;

        Notification noti = new NotificationCompat.Builder(this, FALLBACK_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_sparkle)
                .setContentTitle("Chạm để phân tích ảnh vừa chụp bằng SnapAct AI")
                .setContentText("Bật quyền 'Hiển thị trên ứng dụng khác' để dùng nút tròn màu tím trực tiếp.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();
        nm.notify(205, noti);
    }

    private void removeFloatingBubble() {
        mainHandler.removeCallbacks(autoHideBubbleRunnable);
        if (floatingBubbleView != null && windowManager != null) {
            try {
                windowManager.removeView(floatingBubbleView);
            } catch (Exception ignored) {
            }
            floatingBubbleView = null;
        }
    }

    private void createChannels() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(
                BG_CHANNEL_ID, "SnapAct Chạy Ngầm", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(
                FALLBACK_CHANNEL_ID, "SnapAct Tiện Ích", NotificationManager.IMPORTANCE_HIGH));
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        mainHandler.removeCallbacks(checkRunnable);
        removeFloatingBubble();
        if (screenshotObserver != null) {
            getContentResolver().unregisterContentObserver(screenshotObserver);
        }
        executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
