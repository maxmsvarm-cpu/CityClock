package com.example.cityclock;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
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
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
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
    private static final String PREFS_NAME = "cityclock_prefs";
    private static final String KEY_SELECTED_COUNTRIES = "selected_countries";
    private static final long RESYNC_MS = 6L * 60L * 60L * 1000L;

    private static final int COLOR_HEADER_DESC = Color.parseColor("#bde0ff");
    private static final int COLOR_COUNTRY_TIME = Color.parseColor("#00ffff");
    private static final int COLOR_CITY = Color.parseColor("#ffffff");

    private static final class CityEntry {
        final String name;
        final String country;
        final String zone;

        CityEntry(String name, String country, String zone) {
            this.name = name;
            this.country = country;
            this.zone = zone;
        }
    }

    private static final class TimeAnchor {
        final long serverEpochMillis;
        final long elapsedRealtimeMillis;

        TimeAnchor(long serverEpochMillis, long elapsedRealtimeMillis) {
            this.serverEpochMillis = serverEpochMillis;
            this.elapsedRealtimeMillis = elapsedRealtimeMillis;
        }
    }

    private final List<CountryCatalogItem> catalog = new ArrayList<>();
    private final Set<String> selectedCountries = new LinkedHashSet<>();
    private final Map<String, TimeAnchor> anchors = new ConcurrentHashMap<>();
    private final Map<String, String> timeByZone = new ConcurrentHashMap<>();
    private final ExecutorService network = Executors.newFixedThreadPool(8);
    private final Handler handler = new Handler(Looper.getMainLooper());

    private LinearLayout content;
    private TextView status;
    private ImageButton refreshButton;
    private long lastSync;
    private boolean tickerRunning = false;
    private volatile boolean syncInProgress = false;
    private volatile String lastError = "";

    private static final class CountryCatalogItem {
        final String country;
        final List<CityEntry> cities;

        CountryCatalogItem(String country, List<CityEntry> cities) {
            this.country = country;
            this.cities = cities;
        }
    }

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
        seedCountriesCatalog();
        loadSavedCountries();
        buildUi();
        loadTimes(false);
    }

    private void seedCountriesCatalog() {
        catalog.clear();
        // USA
        addCountry("США", Arrays.asList(
            c("Нью-Йорк", "США", "America/New_York"),
            c("Вашингтон", "США", "America/New_York"),
            c("Бостон", "США", "America/New_York"),
            c("Филадельфия", "США", "America/New_York"),
            c("Детройт", "США", "America/Detroit"),
            c("Майами", "США", "America/New_York"),
            c("Атланта", "США", "America/New_York"),
            c("Даллас", "США", "America/Chicago"),
            c("Чикаго", "США", "America/Chicago"),
            c("Мемфис", "США", "America/Chicago"),
            c("Хьюстон", "США", "America/Chicago"),
            c("Новый Орлеан", "США", "America/Chicago"),
            c("Денвер", "США", "America/Denver"),
            c("Финикс", "США", "America/Phoenix"),
            c("Лос-Анджелес", "США", "America/Los_Angeles"),
            c("Сан-Франциско", "США", "America/Los_Angeles"),
            c("Сиэтл", "США", "America/Los_Angeles"),
            c("Лас-Вегас", "США", "America/Los_Angeles"),
            c("Анкоридж", "США", "America/Anchorage"),
            c("Гонолулу", "США", "Pacific/Honolulu")
        ));
        // Canada
        addCountry("Канада", Arrays.asList(
            c("Торонто", "Канада", "America/Toronto"),
            c("Оттава", "Канада", "America/Toronto"),
            c("Монреаль", "Канада", "America/Toronto"),
            c("Квебек", "Канада", "America/Toronto"),
            c("Виннипег", "Канада", "America/Winnipeg"),
            c("Реджайна", "Канада", "America/Regina"),
            c("Калгари", "Канада", "America/Edmonton"),
            c("Эдмонтон", "Канада", "America/Edmonton"),
            c("Ванкувер", "Канада", "America/Vancouver"),
            c("Виктория", "Канада", "America/Vancouver"),
            c("Галифакс", "Канада", "America/Halifax"),
            c("Сент-Джонс", "Канада", "America/St_Johns")
        ));
        // Other countries
        addCountry("Армения", Arrays.asList(
            c("Ереван", "Армения", "Asia/Yerevan"),
            c("Гюмри", "Армения", "Asia/Yerevan")
        ));
        addCountry("Россия", Arrays.asList(
            c("Калининград", "Россия", "Europe/Kaliningrad"),
            c("Москва", "Россия", "Europe/Moscow"),
            c("Санкт-Петербург", "Россия", "Europe/Moscow"),
            c("Самара", "Россия", "Europe/Samara"),
            c("Екатеринбург", "Россия", "Asia/Yekaterinburg"),
            c("Новосибирск", "Россия", "Asia/Novosibirsk"),
            c("Иркутск", "Россия", "Asia/Irkutsk"),
            c("Владивосток", "Россия", "Asia/Vladivostok")
        ));
        addCountry("Великобритания", Arrays.asList(
            c("Лондон", "Великобритания", "Europe/London"),
            c("Манчестер", "Великобритания", "Europe/London"),
            c("Эдинбург", "Великобритания", "Europe/London")
        ));
        addCountry("Германия", Arrays.asList(
            c("Берлин", "Германия", "Europe/Berlin"),
            c("Мюнхен", "Германия", "Europe/Berlin"),
            c("Франкфурт", "Германия", "Europe/Berlin")
        ));
        addCountry("Франция", Arrays.asList(
            c("Париж", "Франция", "Europe/Paris"),
            c("Лион", "Франция", "Europe/Paris")
        ));
        addCountry("Испания", Arrays.asList(
            c("Мадрид", "Испания", "Europe/Madrid"),
            c("Барселона", "Испания", "Europe/Madrid")
        ));
        addCountry("Италия", Arrays.asList(
            c("Рим", "Италия", "Europe/Rome"),
            c("Милан", "Италия", "Europe/Rome")
        ));
        addCountry("Польша", Arrays.asList(
            c("Варшава", "Польша", "Europe/Warsaw"),
            c("Краков", "Польша", "Europe/Warsaw")
        ));
        addCountry("Турция", Arrays.asList(
            c("Стамбул", "Турция", "Europe/Istanbul"),
            c("Анкара", "Турция", "Europe/Istanbul")
        ));
        addCountry("ОАЭ", Arrays.asList(
            c("Дубай", "ОАЭ", "Asia/Dubai"),
            c("Абу-Даби", "ОАЭ", "Asia/Dubai")
        ));
        addCountry("Грузия", Arrays.asList(
            c("Тбилиси", "Грузия", "Asia/Tbilisi"),
            c("Батуми", "Грузия", "Asia/Tbilisi")
        ));
        addCountry("Казахстан", Arrays.asList(
            c("Алматы", "Казахстан", "Asia/Almaty"),
            c("Астана", "Казахстан", "Asia/Almaty")
        ));
        addCountry("Израиль", Arrays.asList(
            c("Тель-Авив", "Израиль", "Asia/Jerusalem"),
            c("Иерусалим", "Израиль", "Asia/Jerusalem")
        ));
        addCountry("Индия", Arrays.asList(
            c("Нью-Дели", "Индия", "Asia/Kolkata"),
            c("Мумбаи", "Индия", "Asia/Kolkata")
        ));
        addCountry("Китай", Arrays.asList(
            c("Пекин", "Китай", "Asia/Shanghai"),
            c("Шанхай", "Китай", "Asia/Shanghai"),
            c("Гонконг", "Китай", "Asia/Hong_Kong")
        ));
        addCountry("Япония", Arrays.asList(
            c("Токио", "Япония", "Asia/Tokyo"),
            c("Осака", "Япония", "Asia/Tokyo")
        ));
        addCountry("Южная Корея", Arrays.asList(
            c("Сеул", "Южная Корея", "Asia/Seoul")
        ));
        addCountry("Таиланд", Arrays.asList(
            c("Бангкок", "Таиланд", "Asia/Bangkok")
        ));
        addCountry("Австралия", Arrays.asList(
            c("Сидней", "Австралия", "Australia/Sydney"),
            c("Мельбурн", "Австралия", "Australia/Melbourne"),
            c("Перт", "Австралия", "Australia/Perth")
        ));
        addCountry("Новая Зеландия", Arrays.asList(
            c("Окленд", "Новая Зеландия", "Pacific/Auckland")
        ));
        addCountry("Бразилия", Arrays.asList(
            c("Сан-Паулу", "Бразилия", "America/Sao_Paulo"),
            c("Рио-де-Жанейро", "Бразилия", "America/Sao_Paulo")
        ));
        addCountry("Аргентина", Arrays.asList(
            c("Буэнос-Айрес", "Аргентина", "America/Argentina/Buenos_Aires")
        ));
        addCountry("Мексика", Arrays.asList(
            c("Мехико", "Мексика", "America/Mexico_City"),
            c("Канкун", "Мексика", "America/Cancun")
        ));
        addCountry("Египет", Arrays.asList(
            c("Каир", "Египет", "Africa/Cairo")
        ));
        addCountry("ЮАР", Arrays.asList(
            c("Йоханнесбург", "ЮАР", "Africa/Johannesburg"),
            c("Кейптаун", "ЮАР", "Africa/Johannesburg")
        ));
    }

    private static CityEntry c(String name, String country, String zone) {
        return new CityEntry(name, country, zone);
    }

    private void addCountry(String country, List<CityEntry> cities) {
        catalog.add(new CountryCatalogItem(country, cities));
    }

    private void loadSavedCountries() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        Set<String> saved = prefs.getStringSet(KEY_SELECTED_COUNTRIES, null);
        selectedCountries.clear();
        if (saved == null) {
            selectedCountries.add("США");
            selectedCountries.add("Канада");
        } else {
            Set<String> valid = new HashSet<>();
            for (CountryCatalogItem item : catalog) valid.add(item.country);
            for (String s : saved) {
                if (valid.contains(s)) selectedCountries.add(s);
            }
        }
    }

    private void saveSelectedCountries() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        prefs.edit().putStringSet(KEY_SELECTED_COUNTRIES, new HashSet<>(selectedCountries)).apply();
    }

    private List<CityEntry> getActiveCities() {
        List<CityEntry> result = new ArrayList<>();
        for (CountryCatalogItem item : catalog) {
            if (selectedCountries.contains(item.country)) {
                result.addAll(item.cities);
            }
        }
        return result;
    }

    private void showCountriesDialog() {
        final Set<String> draft = new LinkedHashSet<>(selectedCountries);

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Выбор стран");

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(16), dp(10), dp(16), dp(6));

        EditText search = new EditText(this);
        search.setHint("Поиск страны…");
        search.setSingleLine(true);
        container.addView(search);

        ScrollView listScroll = new ScrollView(this);
        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dp(8), 0, dp(8));
        listScroll.addView(listBox);

        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(-1, dp(340));
        container.addView(listScroll, scrollLp);

        Runnable rebuildRows = new Runnable() {
            @Override public void run() {
                listBox.removeAllViews();
                String query = search.getText().toString().trim().toLowerCase(new Locale("ru"));
                for (CountryCatalogItem item : catalog) {
                    if (!query.isEmpty() && !item.country.toLowerCase(new Locale("ru")).contains(query)) {
                        continue;
                    }
                    final String countryName = item.country;
                    final boolean checked = draft.contains(countryName);

                    LinearLayout row = new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(8), dp(10), dp(8), dp(10));
                    row.setBackgroundColor(checked ? Color.rgb(239, 246, 255) : Color.TRANSPARENT);

                    TextView label = text(countryName, 16, Color.rgb(17, 24, 39), checked);
                    row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));

                    TextView mark = text(checked ? "✓" : "+", 18,
                        checked ? Color.rgb(29, 78, 216) : Color.rgb(107, 114, 128), true);
                    row.addView(mark);

                    row.setOnClickListener(v -> {
                        if (draft.contains(countryName)) draft.remove(countryName);
                        else draft.add(countryName);
                        this.run();
                    });
                    listBox.addView(row);
                }
            }
        };

        rebuildRows.run();
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                rebuildRows.run();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        builder.setView(container);
        builder.setNegativeButton("Отмена", null);
        builder.setPositiveButton("Готово", (dialog, which) -> {
            selectedCountries.clear();
            selectedCountries.addAll(draft);
            saveSelectedCountries();
            updateDisplayedTimes();
            render();
            loadTimes(false);
        });
        builder.show();
    }

    private void applyCustomAppIcon() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Bitmap icon = createClockBitmap(192);
            setTaskDescription(new ActivityManager.TaskDescription("Мировое время", icon, Color.rgb(16, 24, 40)));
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

    private Bitmap createAddCountryIconBitmap(int size) {
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(size * 0.11f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(Color.WHITE);

        float mid = size / 2f;
        float pad = size * 0.24f;
        canvas.drawLine(mid, pad, mid, size - pad, paint);
        canvas.drawLine(pad, mid, size - pad, mid, paint);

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

    private Drawable createCardBackground() {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setCornerRadius(dp(12));
        gd.setColor(Color.argb(195, 13, 19, 31));
        gd.setStroke(dp(1), Color.argb(65, 189, 224, 255));
        return gd;
    }

    private void buildUi() {
        getWindow().getDecorView().setSystemUiVisibility(0);

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.rgb(10, 14, 22));

        ImageView bgImage = new ImageView(this);
        bgImage.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        bgImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        try {
            bgImage.setImageResource(R.drawable.fon_wrld);
        } catch (Exception ignored) {
            // Fallback if fon_wrld is not yet in drawable
        }
        frame.addView(bgImage);

        LinearLayout root = new LinearLayout(this);
        root.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int topInset = getStatusBarHeight() + dp(12);
        header.setPadding(dp(20), topInset, dp(16), dp(18));
        header.setBackgroundColor(Color.argb(215, 12, 18, 30));

        LinearLayout headerText = new LinearLayout(this);
        headerText.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("Мировое время", 22, COLOR_HEADER_DESC, true);
        headerText.addView(title);
        TextView subtitle = text("Города выбранных стран по местному времени", 13, COLOR_HEADER_DESC, false);
        subtitle.setPadding(0, dp(5), 0, 0);
        headerText.addView(subtitle);
        header.addView(headerText, new LinearLayout.LayoutParams(0, -2, 1));

        ImageButton addCountryButton = createHeaderCircleButton(createAddCountryIconBitmap(dp(22)), "Добавить страну", dp(8));
        addCountryButton.setOnClickListener(v -> showCountriesDialog());
        header.addView(addCountryButton);

        refreshButton = createHeaderCircleButton(createRefreshIconBitmap(dp(24)), "Обновить сейчас", dp(8));
        refreshButton.setOnClickListener(v -> loadTimes(true));
        header.addView(refreshButton);

        root.addView(header);

        status = text("", 13, COLOR_HEADER_DESC, false);
        status.setPadding(dp(18), dp(8), dp(18), dp(4));
        root.addView(status);

        ScrollView scroll = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(4), dp(14), dp(28));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        frame.addView(root);
        setContentView(frame);
    }

    private ImageButton createHeaderCircleButton(Bitmap icon, String desc, int leftMargin) {
        ImageButton btn = new ImageButton(this);
        int btnSize = dp(42);
        LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(btnSize, btnSize);
        btnParams.leftMargin = leftMargin;
        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setShape(GradientDrawable.OVAL);
        btnBg.setColor(Color.rgb(24, 34, 52));
        btnBg.setStroke(dp(1), Color.argb(120, 189, 224, 255));
        btn.setBackground(btnBg);
        btn.setImageBitmap(icon);
        btn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btn.setContentDescription(desc);
        btn.setLayoutParams(btnParams);
        return btn;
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
        List<CityEntry> activeCities = getActiveCities();
        Set<String> zones = new LinkedHashSet<>();
        for (CityEntry c : activeCities) zones.add(c.zone);

        boolean hasAllZones = !zones.isEmpty() && anchors.keySet().containsAll(zones);
        if (!force && hasAllZones && SystemClock.elapsedRealtime() - lastSync < RESYNC_MS) {
            updateDisplayedTimes();
            render();
            return;
        }
        if (zones.isEmpty()) {
            render();
            return;
        }

        syncInProgress = true;
        lastError = "";
        if (refreshButton != null) refreshButton.setEnabled(false);
        status.setText("Синхронизация…");

        CountDownLatch latch = new CountDownLatch(zones.size());
        for (String zone : zones) {
            network.execute(() -> {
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
        }

        network.execute(() -> {
            try {
                latch.await(25, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            lastSync = SystemClock.elapsedRealtime();
            handler.post(() -> {
                syncInProgress = false;
                if (refreshButton != null) refreshButton.setEnabled(true);
                updateDisplayedTimes();
                if (anchors.isEmpty()) {
                    String err = lastError.isEmpty() ? "Проверьте интернет." : lastError;
                    status.setText("Не удалось получить время (" + err + ")");
                } else {
                    status.setText("");
                }
                render();
                startTicker();
            });
        });
    }

    private LinkedHashMap<String, List<CityEntry>> groupCitiesByTime(List<CityEntry> countryCities) {
        Map<String, List<CityEntry>> byTime = new LinkedHashMap<>();
        for (CityEntry city : countryCities) {
            String formatted = timeByZone.get(city.zone);
            if (formatted == null) continue;
            byTime.computeIfAbsent(formatted, k -> new ArrayList<>()).add(city);
        }
        List<String> sortedTimes = new ArrayList<>(byTime.keySet());
        Collections.sort(sortedTimes, Comparator.naturalOrder());
        LinkedHashMap<String, List<CityEntry>> result = new LinkedHashMap<>();
        for (String t : sortedTimes) {
            result.put(t, byTime.get(t));
        }
        return result;
    }

    private void render() {
        content.removeAllViews();

        if (selectedCountries.isEmpty()) {
            TextView emptyCountries = text("Страны не выбраны. Нажмите «+» вверху, чтобы добавить страну.", 15, COLOR_HEADER_DESC, false);
            emptyCountries.setPadding(dp(6), dp(16), dp(6), dp(12));
            content.addView(emptyCountries);

            Button pickBtn = new Button(this);
            pickBtn.setText("Выбрать страны");
            pickBtn.setTextColor(COLOR_COUNTRY_TIME);
            pickBtn.setBackgroundColor(Color.argb(210, 16, 24, 40));
            pickBtn.setOnClickListener(v -> showCountriesDialog());
            content.addView(pickBtn);
            return;
        }

        for (CountryCatalogItem item : catalog) {
            if (!selectedCountries.contains(item.country)) continue;
            LinkedHashMap<String, List<CityEntry>> groups = groupCitiesByTime(item.cities);
            if (!groups.isEmpty()) {
                TextView sectionTitle = text(item.country.toUpperCase(new Locale("ru")), 15, COLOR_COUNTRY_TIME, true);
                sectionTitle.setPadding(dp(5), dp(17), dp(5), dp(8));
                content.addView(sectionTitle);
            }
            for (Map.Entry<String, List<CityEntry>> entry : groups.entrySet()) {
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setPadding(dp(16), dp(13), dp(16), dp(13));
                card.setBackground(createCardBackground());
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
                cp.bottomMargin = dp(9);
                card.setElevation(dp(1));

                LinearLayout names = new LinearLayout(this);
                names.setOrientation(LinearLayout.VERTICAL);
                for (CityEntry city : entry.getValue()) {
                    TextView name = text(city.name, 15, COLOR_CITY, false);
                    name.setPadding(0, dp(2), 0, dp(2));
                    names.addView(name);
                }
                card.addView(names, new LinearLayout.LayoutParams(0, -2, 1));

                TextView clock = text(entry.getKey(), 22, COLOR_COUNTRY_TIME, true);
                clock.setGravity(Gravity.CENTER_VERTICAL | Gravity.RIGHT);
                card.addView(clock);

                content.addView(card, cp);
            }
        }

        if (timeByZone.isEmpty()) {
            TextView empty = text("Время пока недоступно.", 15, COLOR_HEADER_DESC, false);
            content.addView(empty);
        }

        TextView note = text("Время обновляется каждую секунду по последней синхронизации с сервером. При отсутствии сети часы продолжают идти автоматически.", 12, COLOR_HEADER_DESC, false);
        note.setPadding(dp(5), dp(10), dp(5), dp(15));
        content.addView(note);
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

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
