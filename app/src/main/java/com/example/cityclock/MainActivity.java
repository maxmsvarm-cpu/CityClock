package com.example.cityclock;

import android.app.Activity;
import android.app.ActivityManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {
    private final List<City> cities = new ArrayList<>();
    // Each zone stores a server-derived instant paired with Android's monotonic clock.
    // This keeps the displayed clock moving smoothly even if the device wall clock changes.
    private final Map<String, TimeAnchor> anchors = new ConcurrentHashMap<>();
    private final Map<String, String> timeByZone = new ConcurrentHashMap<>();
    private final ExecutorService network = Executors.newFixedThreadPool(8);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout content;
    private TextView status;
    private ImageButton refreshButton;
    private long lastSync;
    private static final long RESYNC_MS = 6L * 60L * 60L * 1000L;
    private boolean tickerRunning = false;
    private volatile boolean syncInProgress = false;
    private volatile String lastError = "";

    private static final class TimeAnchor {
        final long serverEpochMillis;
        final long elapsedRealtimeMillis;
        TimeAnchor(long serverEpochMillis, long elapsedRealtimeMillis) {
            this.serverEpochMillis = serverEpochMillis;
            this.elapsedRealtimeMillis = elapsedRealtimeMillis;
        }
    }

    // Recalculate every second locally; no network request is made every second.
    private final Runnable secondTicker = new Runnable() {
        @Override public void run() {
            updateDisplayedTimes();
            render();
            handler.postDelayed(this, 1000L);
        }
    };

    private final Runnable serverRefresh = new Runnable() {
        @Override public void run() {
            loadTimes(true);
            handler.postDelayed(this, RESYNC_MS);
        }
    };

    private void startTicker() {
        if (!tickerRunning) {
            tickerRunning = true;
            handler.removeCallbacks(secondTicker);
            handler.post(secondTicker);
        }
    }

    private void updateDisplayedTimes() {
        long nowElapsed = SystemClock.elapsedRealtime();
        for (Map.Entry<String, TimeAnchor> entry : anchors.entrySet()) {
            TimeAnchor anchor = entry.getValue();
            long instant = anchor.serverEpochMillis + (nowElapsed - anchor.elapsedRealtimeMillis);
            SimpleDateFormat format = new SimpleDateFormat("HH:mm:ss", Locale.US);
            format.setTimeZone(TimeZone.getTimeZone(entry.getKey()));
            timeByZone.put(entry.getKey(), format.format(new Date(instant)));
        }
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        applyCustomAppIcon();
        seedCities();
        buildUi();
        loadTimes(false);
    }

    private void applyCustomAppIcon() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Bitmap icon = createClockBitmap(192);
            setTaskDescription(new ActivityManager.TaskDescription("Время в США и Канаде", icon, Color.rgb(16, 24, 40)));
        }
    }

    private Bitmap createClockBitmap(int size) {
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);

        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(Color.rgb(16, 24, 40));
        canvas.drawRoundRect(0, 0, size, size, size * 0.22f, size * 0.22f, bg);

        float cx = size / 2f;
        float cy = size / 2f;
        float radius = size * 0.33f;

        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(size * 0.055f);
        ring.setColor(Color.rgb(96, 165, 250));
        canvas.drawCircle(cx, cy, radius, ring);

        Paint hand = new Paint(Paint.ANTI_ALIAS_FLAG);
        hand.setStyle(Paint.Style.STROKE);
        hand.setStrokeCap(Paint.Cap.ROUND);
        hand.setColor(Color.WHITE);
        hand.setStrokeWidth(size * 0.055f);
        canvas.drawLine(cx, cy, cx, cy - radius * 0.62f, hand);
        canvas.drawLine(cx, cy, cx + radius * 0.48f, cy + radius * 0.15f, hand);

        Paint center = new Paint(Paint.ANTI_ALIAS_FLAG);
        center.setColor(Color.rgb(96, 165, 250));
        canvas.drawCircle(cx, cy, size * 0.045f, center);

        return bmp;
    }

    private Bitmap createRefreshIconBitmap(int size) {
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(size * 0.10f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(Color.WHITE);

        float pad = size * 0.20f;
        canvas.drawArc(pad, pad, size - pad, size - pad, 35f, 285f, false, paint);

        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(Color.WHITE);
        float tipX = size * 0.78f;
        float tipY = size * 0.34f;
        Path arrow = new Path();
        arrow.moveTo(tipX, tipY);
        arrow.lineTo(tipX - size * 0.18f, tipY - size * 0.05f);
        arrow.lineTo(tipX - size * 0.05f, tipY + size * 0.16f);
        arrow.close();
        canvas.drawPath(arrow, fill);

        return bmp;
    }

    private int getStatusBarHeight() {
        int result = 0;
        int resourceId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (resourceId > 0) {
            result = getResources().getDimensionPixelSize(resourceId);
        }
        return Math.max(result, dp(24));
    }

    private void seedCities() {
        // USA
        add("Нью-Йорк", "США", "America/New_York"); add("Вашингтон", "США", "America/New_York");
        add("Бостон", "США", "America/New_York"); add("Филадельфия", "США", "America/New_York");
        add("Детройт", "США", "America/Detroit"); add("Майами", "США", "America/New_York");
        add("Атланта", "США", "America/New_York"); add("Даллас", "США", "America/Chicago");
        add("Чикаго", "США", "America/Chicago"); add("Мемфис", "США", "America/Chicago");
        add("Хьюстон", "США", "America/Chicago"); add("Новый Орлеан", "США", "America/Chicago");
        add("Денвер", "США", "America/Denver"); add("Финикс", "США", "America/Phoenix");
        add("Лос-Анджелес", "США", "America/Los_Angeles"); add("Сан-Франциско", "США", "America/Los_Angeles");
        add("Сиэтл", "США", "America/Los_Angeles"); add("Лас-Вегас", "США", "America/Los_Angeles");
        add("Анкоридж", "США", "America/Anchorage"); add("Гонолулу", "США", "Pacific/Honolulu");
        // Canada
        add("Торонто", "Канада", "America/Toronto"); add("Оттава", "Канада", "America/Toronto");
        add("Монреаль", "Канада", "America/Toronto"); add("Квебек", "Канада", "America/Toronto");
        add("Виннипег", "Канада", "America/Winnipeg"); add("Реджайна", "Канада", "America/Regina");
        add("Калгари", "Канада", "America/Edmonton"); add("Эдмонтон", "Канада", "America/Edmonton");
        add("Ванкувер", "Канада", "America/Vancouver"); add("Виктория", "Канада", "America/Vancouver");
        add("Галифакс", "Канада", "America/Halifax"); add("Сент-Джонс", "Канада", "America/St_Johns");
    }
    private void add(String n, String c, String z) { cities.add(new City(n, c, z)); }

    private void buildUi() {
        getWindow().getDecorView().setSystemUiVisibility(0);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(246, 248, 252));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int topInset = getStatusBarHeight() + dp(12);
        header.setPadding(dp(20), topInset, dp(16), dp
