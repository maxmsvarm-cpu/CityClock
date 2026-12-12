package com.example.cityclock;

import android.app.Activity;
import android.app.ActivityManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.widget.ImageButton;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {
    private final List<City> cities = new ArrayList<>();
    // Each zone stores a server-derived instant paired with Android's monotonic clock.
    // This keeps the displayed clock moving smoothly even if the device wall clock changes.
    private final Map<String, TimeAnchor> anchors = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, String> timeByZone = new java.util.concurrent.ConcurrentHashMap<>();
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

        // Arrow head at the end of the arc
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(Color.WHITE);
        float tipX = size * 0.78f;
        float tipY = size * 0.34f;
        android.graphics.Path arrow = new android.graphics.Path();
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
        header.setPadding(dp(20), topInset, dp(16), dp(18));
        header.setBackgroundColor(Color.rgb(16, 24, 40));

        LinearLayout headerText = new LinearLayout(this);
        headerText.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("Время в США и Канаде", 22, Color.WHITE, true);
        headerText.addView(title);
        TextView subtitle = text("Города сгруппированы по местному времени", 13, Color.rgb(197, 207, 224), false);
        subtitle.setPadding(0, dp(5), 0, 0);
        headerText.addView(subtitle);
        header.addView(headerText, new LinearLayout.LayoutParams(0, -2, 1));

        refreshButton = new ImageButton(this);
        int btnSize = dp(42);
        LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(btnSize, btnSize);
        btnParams.leftMargin = dp(12);
        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setShape(GradientDrawable.OVAL);
        btnBg.setColor(Color.rgb(30, 41, 59));
        btnBg.setStroke(dp(1), Color.rgb(71, 85, 105));
        refreshButton.setBackground(btnBg);
        refreshButton.setImageBitmap(createRefreshIconBitmap(dp(24)));
        refreshButton.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        refreshButton.setContentDescription("Обновить сейчас");
        refreshButton.setOnClickListener(v -> loadTimes(true));
        header.addView(refreshButton, btnParams);

        root.addView(header);

        status = text("Загружаем актуальное время…", 13, Color.rgb(75, 85, 99), false);
        status.setPadding(dp(18), dp(12), dp(18), dp(8));
        root.addView(status);

        ScrollView scroll = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(4), dp(14), dp(28));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        setContentView(root);
    }

    private Long fetchEpochMillisForZone(String zone) throws Exception {
        String encoded = URLEncoder.encode(zone, StandardCharsets.UTF_8.name());
        String[] endpoints = {
            "https://timeapi.io/api/Time/current/zone?timeZone=" + encoded,
            "https://worldtimeapi.org/api/timezone/" + zone
        };
        Exception lastEx = null;
        for (String endpoint : endpoints) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(endpoint);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                conn.setRequestProperty("Accept", "application/json");
                int code = conn.getResponseCode();
                InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
                StringBuilder body = new StringBuilder();
                if (in != null) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                    String line;
                    while ((line = br.readLine()) != null) body.append(line);
                    br.close();
                }
                if (code < 200 || code >= 300) {
                    throw new IOException("HTTP " + code);
                }
                JSONObject json = new JSONObject(body.toString());
                String date = json.optString("date", "");
                String time = json.optString("time", "");
                if (!date.isEmpty() && time.length() >= 8) {
                    SimpleDateFormat parser = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
                    parser.setLenient(false);
                    parser.setTimeZone(TimeZone.getTimeZone(zone));
                    Date parsed = parser.parse(date + " " + time.substring(0, 8));
                    if (parsed != null) return parsed.getTime();
                }
                String dt = json.optString("dateTime", json.optString("datetime", ""));
                if (dt.length() >= 19) {
                    String clean = dt.substring(0, 19).replace('T', ' ');
                    SimpleDateFormat parser = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
                    parser.setLenient(false);
                    parser.setTimeZone(TimeZone.getTimeZone(zone));
                    Date parsed = parser.parse(clean);
                    if (parsed != null) return parsed.getTime();
                }
                throw new JSONException("Unexpected JSON format");
            } catch (Exception ex) {
                lastEx = ex;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw lastEx != null ? lastEx : new IOException("No response");
    }

    private void loadTimes(boolean force) {
        if (syncInProgress) return;
        if (!force && !anchors.isEmpty() && SystemClock.elapsedRealtime() - lastSync < RESYNC_MS) {
            updateDisplayedTimes(); render(); return;
        }
        syncInProgress = true;
        lastError = "";
        if (refreshButton != null) refreshButton.setEnabled(false);
        Set<String> zones = new LinkedHashSet<>();
        for (City c : cities) zones.add(c.zone);
        status.setText("Синхронизация точного времени с интернетом…");
        CountDownLatch latch = new CountDownLatch(zones.size());
        for (String zone : zones) network.execute(() -> {
            long requestStart = SystemClock.elapsedRealtime();
            try {
                Long epochMillis = fetchEpochMillisForZone(zone);
                if (epochMillis != null) {
                    long requestEnd = SystemClock.elapsedRealtime();
                    long midpoint = requestStart + (requestEnd - requestStart) / 2L;
                    anchors.put(zone, new TimeAnchor(epochMillis, midpoint));
                }
            } catch (Exception ex) {
                String msg = ex.getClass().getSimpleName();
                if (ex.getMessage() != null && !ex.getMessage().isEmpty()) {
                    msg += ": " + ex.getMessage();
                }
                lastError = msg;
            } finally {
                latch.countDown();
            }
        });
        network.execute(() -> {
            try { latch.await(25, TimeUnit.SECONDS); }
            catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            lastSync = SystemClock.elapsedRealtime();
            handler.post(() -> {
                syncInProgress = false;
                if (refreshButton != null) refreshButton.setEnabled(true);
                updateDisplayedTimes();
                if (anchors.isEmpty()) {
                    String err = lastError.isEmpty() ? "Проверьте интернет." : lastError;
                    status.setText("Не удалось получить время (" + err + ")");
                } else {
                    status.setText("Синхронизировано · часы обновляются каждую секунду");
                }
                render();
                startTicker();
            });
        });
    }

    private void render() {
        content.removeAllViews();
        for (String country : Arrays.asList("США", "Канада")) {
          List<City> countryCities = new ArrayList<>();
          for (City city : cities) if (city.country.equals(country)) countryCities.add(city);
          LinkedHashMap<String, List<City>> groups = CityGroups.group(countryCities, timeByZone);
          if (!groups.isEmpty()) {
            TextView sectionTitle = text(country.toUpperCase(new Locale("ru")), 15, Color.rgb(37,55,88), true);
            sectionTitle.setPadding(dp(5), dp(17), dp(5), dp(8)); content.addView(sectionTitle);
          }
          for (Map.Entry<String, List<City>> entry : groups.entrySet()) {
            LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.HORIZONTAL); card.setGravity(Gravity.CENTER_VERTICAL); card.setPadding(dp(16), dp(13), dp(16), dp(13)); card.setBackgroundColor(Color.WHITE);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2); cp.bottomMargin = dp(9); card.setElevation(dp(1));
            LinearLayout names = new LinearLayout(this); names.setOrientation(LinearLayout.VERTICAL);
            for (City city : entry.getValue()) { TextView name = text(city.name, 15, Color.rgb(31,41,55), false); name.setPadding(0, dp(2), 0, dp(2)); names.addView(name); }
            card.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
            TextView clock = text(entry.getKey(), 22, Color.rgb(29,78,216), true); clock.setGravity(Gravity.CENTER_VERTICAL | Gravity.RIGHT); card.addView(clock);
            content.addView(card, cp);
          }
        }
        if (timeByZone.isEmpty()) { TextView empty = text("Время пока недоступно.", 15, Color.DKGRAY, false); content.addView(empty); }
        TextView note = text("Время обновляется каждую секунду по последней синхронизации с сервером. При отсутствии сети часы продолжают идти автоматически.", 12, Color.GRAY, false); note.setPadding(dp(5), dp(10), dp(5), dp(15)); content.addView(note);
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView t = new TextView(this); t.setText(value); t.setTextSize(sp); t.setTextColor(color); if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD); return t;
    }
    private int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density + 0.5f); }
    @Override protected void onResume() {
        super.onResume();
        startTicker();
        if (anchors.isEmpty() || SystemClock.elapsedRealtime() - lastSync >= RESYNC_MS) loadTimes(true);
        handler.removeCallbacks(serverRefresh);
        handler.postDelayed(serverRefresh, RESYNC_MS);
    }

    @Override protected void onPause() {
        tickerRunning = false;
        handler.removeCallbacks(secondTicker);
        handler.removeCallbacks(serverRefresh);
        super.onPause();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(secondTicker);
        handler.removeCallbacks(serverRefresh);
        super.onDestroy();
        network.shutdownNow();
    }
}
