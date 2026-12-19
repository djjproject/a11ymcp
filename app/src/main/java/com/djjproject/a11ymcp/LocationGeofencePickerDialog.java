package com.djjproject.a11ymcp;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Address;
import android.location.Geocoder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/**
 * Full-screen interactive map geofence picker styled after Samsung Modes & Routines:
 * - Interactive Google Maps tile map (no API key / no active GPS polling) with live radius circle
 * - Floating dark address overlay + one-tap current location (Google Fused Location API)
 * - Stepped radius slider (100m ~ 5km) + Enter/Exit radio selection
 * - Optional Wi-Fi SSID accuracy booster
 * - Bottom place/address search bar via Android Geocoder
 */
public final class LocationGeofencePickerDialog {

    public interface OnLocationPickedListener {
        void onPicked(Result result);
    }

    public static final class Result {
        public final double latitude;
        public final double longitude;
        public final int radiusMeters;
        public final String locationEvent; // "enter" or "exit"
        public final String placeName;
        public final String wifiSsid;

        public Result(double lat, double lng, int radiusMeters, String locationEvent, String placeName, String wifiSsid) {
            this.latitude = lat;
            this.longitude = lng;
            this.radiusMeters = radiusMeters;
            this.locationEvent = locationEvent;
            this.placeName = placeName;
            this.wifiSsid = wifiSsid;
        }
    }

    private static final int[] RADIUS_STOPS = new int[]{100, 150, 200, 300, 500, 750, 1000, 2000, 5000};

    private LocationGeofencePickerDialog() {
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private static int closestStopIndex(int radiusM) {
        int bestIdx = 2; // 200m default
        int bestDiff = Integer.MAX_VALUE;
        for (int i = 0; i < RADIUS_STOPS.length; i++) {
            int diff = Math.abs(RADIUS_STOPS[i] - radiusM);
            if (diff < bestDiff) {
                bestDiff = diff;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private static String formatRadius(int m) {
        if (m >= 1000) {
            if (m % 1000 == 0) return (m / 1000) + "km";
            return String.format(Locale.US, "%.1fkm", m / 1000.0);
        }
        return m + "m";
    }

    @SuppressLint("SetJavaScriptEnabled")
    public static void show(
            final Activity activity,
            final boolean isDark,
            final double initLat,
            final double initLng,
            final int initRadiusM,
            final String initEvent,
            final String initPlaceName,
            final String initWifiSsid,
            final OnLocationPickedListener listener) {
        if (activity == null || activity.isFinishing()) return;

        final Handler ui = new Handler(Looper.getMainLooper());
        final boolean hasInitCoords = !Double.isNaN(initLat) && !Double.isNaN(initLng)
                && Math.abs(initLat) <= 90.0 && Math.abs(initLng) <= 180.0
                && !(initLat == 0.0 && initLng == 0.0);

        final double[] curLat = new double[]{hasInitCoords ? initLat : 37.5665};
        final double[] curLng = new double[]{hasInitCoords ? initLng : 126.9780};
        final int[] curStopIdx = new int[]{closestStopIndex(initRadiusM > 0 ? initRadiusM : 200)};
        final int[] curRadius = new int[]{RADIUS_STOPS[curStopIdx[0]]};
        final String[] curEvent = new String[]{"exit".equals(initEvent) ? "exit" : "enter"};
        final String[] curAddress = new String[]{initPlaceName != null ? initPlaceName.trim() : ""};
        final String[] curWifiSsid = new String[]{initWifiSsid != null ? initWifiSsid.trim() : ""};
        final boolean[] mapReady = new boolean[]{false};

        final int colBg = isDark ? 0xFF000000 : 0xFFF4F6FA;
        final int colCard = isDark ? 0xFF17181C : 0xFFFFFFFF;
        final int colCardAlt = isDark ? 0xFF23252B : 0xFFEAEEF5;
        final int colText = isDark ? 0xFFF2F4F8 : 0xFF1A1C1E;
        final int colSub = isDark ? 0xFFA2A8B4 : 0xFF5E6672;
        final int colDivider = isDark ? 0xFF2B2E36 : 0xFFE0E4EC;
        final int colAccent = isDark ? 0xFF8AB4F8 : 0xFF1A73E8;

        final Dialog dlg = new Dialog(activity,
                isDark ? android.R.style.Theme_DeviceDefault_NoActionBar
                        : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        Window win = dlg.getWindow();
        if (win != null) {
            win.setStatusBarColor(colBg);
            win.setNavigationBarColor(colBg);
        }

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(colBg);

        // --- 1. Top Interactive Map Area (~48% height) ---
        int screenH = activity.getResources().getDisplayMetrics().heightPixels;
        int mapHeight = Math.max(dp(activity, 280), (int) (screenH * 0.47f));
        FrameLayout mapContainer = new FrameLayout(activity);
        mapContainer.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, mapHeight));
        root.addView(mapContainer);

        final WebView webView = new WebView(activity);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        webView.setBackgroundColor(isDark ? 0xFF1C2026 : 0xFFE8ECEF);
        mapContainer.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Floating Top Bar: Back (<) and Done (완료)
        FrameLayout topBar = new FrameLayout(activity);
        FrameLayout.LayoutParams tbLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        topBar.setPadding(dp(activity, 12), dp(activity, 12), dp(activity, 12), dp(activity, 8));
        mapContainer.addView(topBar, tbLp);

        TextView btnBack = new TextView(activity);
        btnBack.setText("‹");
        btnBack.setTextSize(24f);
        btnBack.setTextColor(Color.WHITE);
        btnBack.setGravity(Gravity.CENTER);
        btnBack.setPadding(0, 0, dp(activity, 2), dp(activity, 2));
        GradientDrawable backBg = new GradientDrawable();
        backBg.setShape(GradientDrawable.OVAL);
        backBg.setColor(0xCC202227);
        btnBack.setBackground(backBg);
        btnBack.setOnClickListener(v -> dlg.dismiss());
        topBar.addView(btnBack, new FrameLayout.LayoutParams(dp(activity, 42), dp(activity, 42), Gravity.START | Gravity.CENTER_VERTICAL));

        TextView btnDone = new TextView(activity);
        btnDone.setText(activity.getString(R.string.btn_done));
        btnDone.setTextSize(14f);
        btnDone.setTypeface(Typeface.DEFAULT_BOLD);
        btnDone.setTextColor(Color.WHITE);
        btnDone.setGravity(Gravity.CENTER);
        btnDone.setPadding(dp(activity, 18), dp(activity, 9), dp(activity, 18), dp(activity, 9));
        GradientDrawable doneBg = new GradientDrawable();
        doneBg.setCornerRadius(dp(activity, 999));
        doneBg.setColor(0xDD202227);
        btnDone.setBackground(doneBg);
        topBar.addView(btnDone, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));

        // Floating Bottom Address Overlay Card on Map
        LinearLayout addrCard = new LinearLayout(activity);
        addrCard.setOrientation(LinearLayout.HORIZONTAL);
        addrCard.setGravity(Gravity.CENTER_VERTICAL);
        addrCard.setPadding(dp(activity, 16), dp(activity, 13), dp(activity, 12), dp(activity, 13));
        GradientDrawable addrBg = new GradientDrawable();
        addrBg.setCornerRadius(dp(activity, 18));
        addrBg.setColor(0xD91E2025);
        addrCard.setBackground(addrBg);
        FrameLayout.LayoutParams acLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        acLp.setMargins(dp(activity, 10), 0, dp(activity, 10), dp(activity, 10));
        mapContainer.addView(addrCard, acLp);

        LinearLayout addrTextCol = new LinearLayout(activity);
        addrTextCol.setOrientation(LinearLayout.VERTICAL);
        final TextView tvAddrTitle = new TextView(activity);
        tvAddrTitle.setText(curAddress[0].isEmpty()
                ? String.format(Locale.US, "%.5f, %.5f", curLat[0], curLng[0])
                : curAddress[0]);
        tvAddrTitle.setTextSize(15f);
        tvAddrTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvAddrTitle.setTextColor(Color.WHITE);
        tvAddrTitle.setMaxLines(1);
        tvAddrTitle.setEllipsize(TextUtils.TruncateAt.END);
        addrTextCol.addView(tvAddrTitle);

        final TextView tvAddrSub = new TextView(activity);
        tvAddrSub.setText(String.format(Locale.US, "%.5f, %.5f", curLat[0], curLng[0]));
        tvAddrSub.setTextSize(12f);
        tvAddrSub.setTextColor(0xFFB8C0CC);
        tvAddrSub.setMaxLines(1);
        tvAddrSub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams asLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        asLp.topMargin = dp(activity, 2);
        addrTextCol.addView(tvAddrSub, asLp);
        addrCard.addView(addrTextCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final TextView btnMyLoc = new TextView(activity);
        btnMyLoc.setText("◎");
        btnMyLoc.setTextSize(20f);
        btnMyLoc.setTextColor(Color.WHITE);
        btnMyLoc.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams mlLp = new LinearLayout.LayoutParams(dp(activity, 40), dp(activity, 40));
        mlLp.leftMargin = dp(activity, 8);
        addrCard.addView(btnMyLoc, mlLp);

        // --- 2. Scrollable Controls Below Map ---
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        LinearLayout controls = new LinearLayout(activity);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(activity, 12), dp(activity, 12), dp(activity, 12), dp(activity, 10));
        scroll.addView(controls);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Card 1: Radius Slider + Enter/Exit Radio Group
        LinearLayout cardMain = new LinearLayout(activity);
        cardMain.setOrientation(LinearLayout.VERTICAL);
        cardMain.setPadding(dp(activity, 18), dp(activity, 16), dp(activity, 18), dp(activity, 14));
        GradientDrawable cmBg = new GradientDrawable();
        cmBg.setCornerRadius(dp(activity, 22));
        cmBg.setColor(colCard);
        cardMain.setBackground(cmBg);
        controls.addView(cardMain, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final TextView tvRadiusLabel = new TextView(activity);
        tvRadiusLabel.setText(activity.getString(R.string.loc_picker_radius_fmt, formatRadius(curRadius[0])));
        tvRadiusLabel.setTextSize(14f);
        tvRadiusLabel.setTypeface(Typeface.DEFAULT_BOLD);
        tvRadiusLabel.setTextColor(colText);
        cardMain.addView(tvRadiusLabel);

        SeekBar sbRadius = new SeekBar(activity);
        sbRadius.setMax(RADIUS_STOPS.length - 1);
        sbRadius.setProgress(curStopIdx[0]);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sbLp.topMargin = dp(activity, 10);
        sbLp.bottomMargin = dp(activity, 10);
        cardMain.addView(sbRadius, sbLp);

        // Enter / Exit Radio rows
        final RadioButton rbEnter = new RadioButton(activity);
        final RadioButton rbExit = new RadioButton(activity);
        rbEnter.setChecked("enter".equals(curEvent[0]));
        rbExit.setChecked("exit".equals(curEvent[0]));
        rbEnter.setClickable(false);
        rbExit.setClickable(false);

        Runnable syncRadios = () -> {
            rbEnter.setChecked("enter".equals(curEvent[0]));
            rbExit.setChecked("exit".equals(curEvent[0]));
        };

        LinearLayout rowEnter = makeRadioRow(activity, rbEnter, activity.getString(R.string.loc_picker_enter_label), colText);
        rowEnter.setOnClickListener(v -> { curEvent[0] = "enter"; syncRadios.run(); });
        cardMain.addView(rowEnter);

        View div = new View(activity);
        div.setBackgroundColor(colDivider);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 1));
        dLp.leftMargin = dp(activity, 36);
        cardMain.addView(div, dLp);

        LinearLayout rowExit = makeRadioRow(activity, rbExit, activity.getString(R.string.loc_picker_exit_label), colText);
        rowExit.setOnClickListener(v -> { curEvent[0] = "exit"; syncRadios.run(); });
        cardMain.addView(rowExit);

        // Section Label: 정확도 향상
        TextView tvAccHdr = new TextView(activity);
        tvAccHdr.setText(activity.getString(R.string.loc_picker_accuracy_section));
        tvAccHdr.setTextSize(12.5f);
        tvAccHdr.setTypeface(Typeface.DEFAULT_BOLD);
        tvAccHdr.setTextColor(colSub);
        LinearLayout.LayoutParams ahLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ahLp.topMargin = dp(activity, 16);
        ahLp.leftMargin = dp(activity, 8);
        ahLp.bottomMargin = dp(activity, 8);
        controls.addView(tvAccHdr, ahLp);

        // Card 2: Wi-Fi Network Accuracy Boost
        LinearLayout cardWifi = new LinearLayout(activity);
        cardWifi.setOrientation(LinearLayout.VERTICAL);
        cardWifi.setPadding(dp(activity, 18), dp(activity, 16), dp(activity, 18), dp(activity, 16));
        GradientDrawable cwBg = new GradientDrawable();
        cwBg.setCornerRadius(dp(activity, 22));
        cwBg.setColor(colCard);
        cardWifi.setBackground(cwBg);
        controls.addView(cardWifi, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvWifiTitle = new TextView(activity);
        tvWifiTitle.setText(activity.getString(R.string.loc_picker_wifi_title));
        tvWifiTitle.setTextSize(15.5f);
        tvWifiTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvWifiTitle.setTextColor(colText);
        cardWifi.addView(tvWifiTitle);

        final TextView tvWifiSub = new TextView(activity);
        tvWifiSub.setTextSize(12.5f);
        tvWifiSub.setTextColor(colSub);
        LinearLayout.LayoutParams wsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wsLp.topMargin = dp(activity, 4);
        cardWifi.addView(tvWifiSub, wsLp);

        Runnable refreshWifiCard = () -> {
            if (curWifiSsid[0].isEmpty()) {
                tvWifiSub.setText(activity.getString(R.string.loc_picker_wifi_desc));
                tvWifiSub.setTextColor(colSub);
            } else {
                tvWifiSub.setText("Wi-Fi: " + curWifiSsid[0]);
                tvWifiSub.setTextColor(colAccent);
            }
        };
        refreshWifiCard.run();

        cardWifi.setOnClickListener(v -> showWifiBoostDialog(activity, curWifiSsid[0], nextSsid -> {
            curWifiSsid[0] = nextSsid;
            refreshWifiCard.run();
        }));

        // --- 3. Bottom Search Bar (🔍 검색) ---
        LinearLayout searchWrap = new LinearLayout(activity);
        searchWrap.setOrientation(LinearLayout.HORIZONTAL);
        searchWrap.setGravity(Gravity.CENTER_VERTICAL);
        searchWrap.setPadding(dp(activity, 16), dp(activity, 6), dp(activity, 16), dp(activity, 12));
        root.addView(searchWrap, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout searchPill = new LinearLayout(activity);
        searchPill.setOrientation(LinearLayout.HORIZONTAL);
        searchPill.setGravity(Gravity.CENTER_VERTICAL);
        searchPill.setPadding(dp(activity, 16), dp(activity, 4), dp(activity, 12), dp(activity, 4));
        GradientDrawable spBg = new GradientDrawable();
        spBg.setCornerRadius(dp(activity, 999));
        spBg.setColor(colCardAlt);
        searchPill.setBackground(spBg);
        searchWrap.addView(searchPill, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 46)));

        TextView tvSearchIcon = new TextView(activity);
        tvSearchIcon.setText("🔍");
        tvSearchIcon.setTextSize(15f);
        tvSearchIcon.setPadding(0, 0, dp(activity, 8), 0);
        searchPill.addView(tvSearchIcon);

        final EditText etSearch = new EditText(activity);
        etSearch.setHint(activity.getString(R.string.loc_picker_search_hint));
        etSearch.setHintTextColor(colSub);
        etSearch.setTextColor(colText);
        etSearch.setTextSize(14f);
        etSearch.setBackground(null);
        etSearch.setSingleLine(true);
        etSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchPill.addView(etSearch, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnGoSearch = new TextView(activity);
        btnGoSearch.setText(activity.getString(R.string.loc_picker_search_btn));
        btnGoSearch.setTextSize(13f);
        btnGoSearch.setTypeface(Typeface.DEFAULT_BOLD);
        btnGoSearch.setTextColor(colAccent);
        btnGoSearch.setPadding(dp(activity, 8), dp(activity, 6), dp(activity, 4), dp(activity, 6));
        searchPill.addView(btnGoSearch);

        // Helper: reverse geocode coordinates -> address overlay
        final Runnable[] pendingGeocode = new Runnable[]{null};
        final java.util.function.BiConsumer<Double, Double> scheduleReverseGeocode = (lat, lng) -> {
            tvAddrSub.setText(String.format(Locale.US, "%.5f, %.5f", lat, lng));
            if (pendingGeocode[0] != null) ui.removeCallbacks(pendingGeocode[0]);
            pendingGeocode[0] = () -> new Thread(() -> {
                String resolved = reverseGeocode(activity, lat, lng);
                ui.post(() -> {
                    if (resolved != null && !resolved.isEmpty()) {
                        curAddress[0] = resolved;
                        tvAddrTitle.setText(resolved);
                    } else if (curAddress[0].isEmpty()) {
                        tvAddrTitle.setText(String.format(Locale.US, "%.5f, %.5f", lat, lng));
                    }
                });
            }, "loc-rev-geo").start();
            ui.postDelayed(pendingGeocode[0], 350);
        };

        // Helper: pan map to (lat, lng)
        final java.util.function.BiConsumer<Double, Double> moveMapTo = (lat, lng) -> {
            curLat[0] = lat;
            curLng[0] = lng;
            if (mapReady[0]) {
                webView.evaluateJavascript(
                        String.format(Locale.US, "window.setLocation(%.6f, %.6f, null);", lat, lng),
                        null);
            }
            scheduleReverseGeocode.accept(lat, lng);
        };

        // Wire radius SeekBar -> map circle
        sbRadius.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int idx = Math.max(0, Math.min(RADIUS_STOPS.length - 1, progress));
                curStopIdx[0] = idx;
                curRadius[0] = RADIUS_STOPS[idx];
                tvRadiusLabel.setText(activity.getString(R.string.loc_picker_radius_fmt, formatRadius(curRadius[0])));
                if (mapReady[0]) {
                    webView.evaluateJavascript("window.setRadius(" + curRadius[0] + ");", null);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        // Wire My Location (◎) button -> Google Fused Location API
        Runnable fetchCurrentLocation = () -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                    && activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                    && activity.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                activity.requestPermissions(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                }, 4012);
                Toast.makeText(activity, activity.getString(R.string.toast_loc_bg_hint), Toast.LENGTH_LONG).show();
                return;
            }
            btnMyLoc.setAlpha(0.45f);
            new Thread(() -> {
                try {
                    JSONObject loc = DeviceControlHelper.getLocation(activity, 5000);
                    ui.post(() -> {
                        btnMyLoc.setAlpha(1f);
                        if (loc != null && loc.optBoolean("ok", false)) {
                            moveMapTo.accept(loc.optDouble("latitude", curLat[0]), loc.optDouble("longitude", curLng[0]));
                        } else {
                            String err = loc != null ? loc.optString("error", "unknown") : "unknown";
                            Toast.makeText(activity, activity.getString(R.string.toast_loc_fetch_fail, err), Toast.LENGTH_SHORT).show();
                        }
                    });
                } catch (Throwable ex) {
                    ui.post(() -> btnMyLoc.setAlpha(1f));
                }
            }, "loc-picker-cur").start();
        };
        btnMyLoc.setOnClickListener(v -> fetchCurrentLocation.run());

        // Wire Search bar -> Android Geocoder
        Runnable runSearch = () -> {
            String q = etSearch.getText() != null ? etSearch.getText().toString().trim() : "";
            if (q.isEmpty()) return;
            Toast.makeText(activity, activity.getString(R.string.loc_picker_searching), Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                List<Address> results = forwardGeocode(activity, q);
                ui.post(() -> {
                    if (results == null || results.isEmpty()) {
                        Toast.makeText(activity, activity.getString(R.string.loc_picker_search_empty), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (results.size() == 1) {
                        Address a = results.get(0);
                        String label = formatAddressLine(a);
                        if (!label.isEmpty()) {
                            curAddress[0] = label;
                            tvAddrTitle.setText(label);
                        }
                        moveMapTo.accept(a.getLatitude(), a.getLongitude());
                        return;
                    }
                    String[] items = new String[results.size()];
                    for (int i = 0; i < results.size(); i++) {
                        String ln = formatAddressLine(results.get(i));
                        items[i] = ln.isEmpty()
                                ? String.format(Locale.US, "%.5f, %.5f", results.get(i).getLatitude(), results.get(i).getLongitude())
                                : ln;
                    }
                    new AlertDialog.Builder(activity)
                            .setTitle(q)
                            .setItems(items, (d, which) -> {
                                Address a = results.get(which);
                                curAddress[0] = items[which];
                                tvAddrTitle.setText(items[which]);
                                moveMapTo.accept(a.getLatitude(), a.getLongitude());
                            })
                            .show();
                });
            }, "loc-fwd-geo").start();
        };
        btnGoSearch.setOnClickListener(v -> runSearch.run());
        etSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                runSearch.run();
                return true;
            }
            return false;
        });

        // JS Bridge for map pan/tap updates
        webView.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void onCenterChanged(final double lat, final double lng) {
                ui.post(() -> {
                    curLat[0] = lat;
                    curLng[0] = lng;
                    scheduleReverseGeocode.accept(lat, lng);
                });
            }
        }, "AndroidBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                mapReady[0] = true;
                if (!hasInitCoords) {
                    fetchCurrentLocation.run();
                } else {
                    scheduleReverseGeocode.accept(curLat[0], curLng[0]);
                }
            }
        });

        // Done button
        btnDone.setOnClickListener(v -> {
            if (listener != null) {
                String pname = curAddress[0] != null ? curAddress[0].trim() : "";
                listener.onPicked(new Result(curLat[0], curLng[0], curRadius[0], curEvent[0], pname, curWifiSsid[0]));
            }
            dlg.dismiss();
        });

        dlg.setContentView(root);
        dlg.setOnDismissListener(d -> {
            try {
                webView.destroy();
            } catch (Throwable ignored) {
            }
        });
        dlg.show();

        webView.loadDataWithBaseURL(
                "https://maps.google.com/",
                buildInteractiveMapHtml(curLat[0], curLng[0], curRadius[0]),
                "text/html",
                "UTF-8",
                null);
    }

    private static LinearLayout makeRadioRow(Context ctx, RadioButton rb, String label, int textColor) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(ctx, 11), 0, dp(ctx, 11));
        row.addView(rb);
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextSize(15f);
        tv.setTextColor(textColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(ctx, 10);
        row.addView(tv, lp);
        return row;
    }

    private static void showWifiBoostDialog(Activity activity, String currentVal, java.util.function.Consumer<String> onSave) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(activity, 20), dp(activity, 14), dp(activity, 20), dp(activity, 4));

        final EditText et = new EditText(activity);
        et.setHint(activity.getString(R.string.loc_picker_wifi_hint));
        et.setText(currentVal != null ? currentVal : "");
        et.setSingleLine(true);
        box.addView(et);

        final String curConnected = NotificationTriggerStore.getCurrentWifiSsid(activity);
        if (curConnected != null && !curConnected.trim().isEmpty()) {
            Button btnAddCur = new Button(activity);
            btnAddCur.setText(activity.getString(R.string.loc_picker_wifi_add_cur, curConnected));
            btnAddCur.setOnClickListener(v -> {
                String existing = et.getText() != null ? et.getText().toString().trim() : "";
                if (existing.isEmpty()) {
                    et.setText(curConnected);
                } else if (!existing.toLowerCase(Locale.ROOT).contains(curConnected.toLowerCase(Locale.ROOT))) {
                    et.setText(existing + ", " + curConnected);
                }
            });
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            bLp.topMargin = dp(activity, 8);
            box.addView(btnAddCur, bLp);
        }

        new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.loc_picker_wifi_title))
                .setView(box)
                .setPositiveButton(activity.getString(R.string.btn_save), (d, w) -> {
                    String val = et.getText() != null ? et.getText().toString().trim() : "";
                    if (onSave != null) onSave.accept(val);
                })
                .setNeutralButton(activity.getString(R.string.btn_clear), (d, w) -> {
                    if (onSave != null) onSave.accept("");
                })
                .setNegativeButton(activity.getString(R.string.btn_cancel), null)
                .show();
    }

    @SuppressWarnings("deprecation")
    private static String reverseGeocode(Context ctx, double lat, double lng) {
        try {
            if (!Geocoder.isPresent()) return "";
            Geocoder g = new Geocoder(ctx, Locale.getDefault());
            List<Address> list = g.getFromLocation(lat, lng, 1);
            if (list != null && !list.isEmpty()) {
                return formatAddressLine(list.get(0));
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    @SuppressWarnings("deprecation")
    private static List<Address> forwardGeocode(Context ctx, String query) {
        try {
            if (!Geocoder.isPresent()) return new ArrayList<>();
            Geocoder g = new Geocoder(ctx, Locale.getDefault());
            List<Address> list = g.getFromLocationName(query, 5);
            return list != null ? list : new ArrayList<>();
        } catch (Throwable ignored) {
            return new ArrayList<>();
        }
    }

    private static String formatAddressLine(Address a) {
        if (a == null) return "";
        String line = a.getAddressLine(0);
        if (line != null && !line.trim().isEmpty()) {
            line = line.trim();
            if (line.startsWith("대한민국 ")) line = line.substring("대한민국 ".length()).trim();
            return line;
        }
        StringBuilder sb = new StringBuilder();
        if (a.getAdminArea() != null) sb.append(a.getAdminArea()).append(" ");
        if (a.getLocality() != null) sb.append(a.getLocality()).append(" ");
        if (a.getSubLocality() != null) sb.append(a.getSubLocality()).append(" ");
        if (a.getThoroughfare() != null) sb.append(a.getThoroughfare()).append(" ");
        if (a.getFeatureName() != null) sb.append(a.getFeatureName());
        return sb.toString().trim();
    }

    /**
     * Self-contained HTML5 Canvas slippy tile map using Google Maps tiles (with OSM fallback),
     * supporting 1-finger pan, 2-finger pinch zoom, double-tap zoom, and live radius circle rendering.
     */
    private static String buildInteractiveMapHtml(double initLat, double initLng, int initRadiusM) {
        String lang = Locale.getDefault().getLanguage();
        if (lang == null || lang.isEmpty()) lang = "ko";
        return "<!DOCTYPE html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no'>"
                + "<style>html,body{margin:0;padding:0;width:100%;height:100%;overflow:hidden;background:#e8ecef;touch-action:none;}"
                + "canvas{display:block;width:100%;height:100%;}</style></head><body>"
                + "<canvas id='c'></canvas><script>"
                + "const cv=document.getElementById('c'),ctx=cv.getContext('2d');"
                + "let lat=" + String.format(Locale.US, "%.6f", initLat) + ",lng=" + String.format(Locale.US, "%.6f", initLng) + ";"
                + "let zoom=16,radiusM=" + initRadiusM + ",dpr=window.devicePixelRatio||1;"
                + "const tileCache=new Map(),LANG='" + lang + "';"
                + "function resize(){cv.width=window.innerWidth*dpr;cv.height=window.innerHeight*dpr;draw();}"
                + "window.addEventListener('resize',resize);"
                + "function latLngToWorld(la,ln,z){const s=256*Math.pow(2,z);const x=(ln+180)/360*s;"
                + "const sin=Math.sin(la*Math.PI/180);const y=(0.5-Math.log((1+sin)/(1-sin))/(4*Math.PI))*s;return {x,y};}"
                + "function worldToLatLng(x,y,z){const s=256*Math.pow(2,z);const ln=x/s*360-180;"
                + "const n=Math.PI-2*Math.PI*y/s;const la=180/Math.PI*Math.atan(0.5*(Math.exp(n)-Math.exp(-n)));return {lat:la,lng:ln};}"
                + "function getTile(z,x,y){const k=z+'/'+x+'/'+y;if(tileCache.has(k))return tileCache.get(k);"
                + "const img=new Image();img.crossOrigin='anonymous';img._ok=false;"
                + "img.onload=()=>{img._ok=true;draw();};"
                + "img.onerror=()=>{if(!img._fb){img._fb=true;img.src='https://tile.openstreetmap.org/'+z+'/'+x+'/'+y+'.png';}};"
                + "img.src='https://mt1.google.com/vt/lyrs=m&hl='+LANG+'&x='+x+'&y='+y+'&z='+z;"
                + "if(tileCache.size>180){const fk=tileCache.keys().next().value;tileCache.delete(fk);}"
                + "tileCache.set(k,img);return img;}"
                + "function draw(){const w=cv.width,h=cv.height;ctx.save();ctx.clearRect(0,0,w,h);ctx.scale(dpr,dpr);"
                + "const vw=window.innerWidth,vh=window.innerHeight,zi=Math.round(zoom),scale=Math.pow(2,zoom-zi);"
                + "const c=latLngToWorld(lat,lng,zi),ts=256*scale,maxT=Math.pow(2,zi);"
                + "const ox=vw/2-c.x*scale,oy=vh/2-c.y*scale;"
                + "const x0=Math.floor(-ox/ts)-1,x1=Math.ceil((vw-ox)/ts)+1;"
                + "const y0=Math.floor(-oy/ts)-1,y1=Math.ceil((vh-oy)/ts)+1;"
                + "for(let tx=x0;tx<=x1;tx++){for(let ty=y0;ty<=y1;ty++){if(ty<0||ty>=maxT)continue;"
                + "const wx=((tx%maxT)+maxT)%maxT;const img=getTile(zi,wx,ty);"
                + "if(img._ok){ctx.drawImage(img,Math.floor(ox+tx*ts),Math.floor(oy+ty*ts),Math.ceil(ts)+1,Math.ceil(ts)+1);}}}"
                + "const mpp=156543.03392*Math.cos(lat*Math.PI/180)/Math.pow(2,zoom);"
                + "const rPx=Math.max(12,radiusM/mpp),cx=vw/2,cy=vh/2;"
                + "ctx.beginPath();ctx.arc(cx,cy,rPx,0,Math.PI*2);ctx.fillStyle='rgba(66,133,244,0.18)';ctx.fill();"
                + "ctx.lineWidth=2;ctx.strokeStyle='#4285F4';ctx.stroke();"
                + "ctx.save();ctx.translate(cx,cy);"
                + "ctx.beginPath();ctx.moveTo(0,0);ctx.bezierCurveTo(-13,-15,-14,-28,0,-34);ctx.bezierCurveTo(14,-28,13,-15,0,0);"
                + "ctx.fillStyle='#1A73E8';ctx.fill();ctx.lineWidth=2;ctx.strokeStyle='#FFFFFF';ctx.stroke();"
                + "ctx.beginPath();ctx.arc(0,-22,5,0,Math.PI*2);ctx.fillStyle='#FFFFFF';ctx.fill();ctx.restore();"
                + "ctx.restore();}"
                + "let notifyTimer=null;function notify(){clearTimeout(notifyTimer);notifyTimer=setTimeout(()=>{"
                + "if(window.AndroidBridge)window.AndroidBridge.onCenterChanged(lat,lng);},220);}"
                + "function fitZoomForRadius(r){if(r<=150)return 16.5;if(r<=250)return 16;if(r<=400)return 15.3;"
                + "if(r<=600)return 14.7;if(r<=1000)return 14;if(r<=2500)return 12.8;return 11.6;}"
                + "window.setLocation=function(la,ln,z){lat=la;lng=ln;if(z!==null&&z!==undefined)zoom=z;draw();};"
                + "window.setRadius=function(r){radiusM=r;zoom=fitZoomForRadius(r);draw();};"
                + "let drag=false,lx=0,ly=0,pinchDist=0,pinchZoom=zoom,lastTap=0;"
                + "cv.addEventListener('touchstart',e=>{e.preventDefault();if(e.touches.length===1){"
                + "const now=Date.now();if(now-lastTap<280){zoom=Math.min(19,zoom+1);draw();}"
                + "lastTap=now;drag=true;lx=e.touches[0].clientX;ly=e.touches[0].clientY;}"
                + "else if(e.touches.length===2){drag=false;pinchDist=Math.hypot(e.touches[0].clientX-e.touches[1].clientX,e.touches[0].clientY-e.touches[1].clientY);pinchZoom=zoom;}},{passive:false});"
                + "cv.addEventListener('touchmove',e=>{e.preventDefault();if(e.touches.length===1&&drag){"
                + "const dx=e.touches[0].clientX-lx,dy=e.touches[0].clientY-ly;lx=e.touches[0].clientX;ly=e.touches[0].clientY;"
                + "const w=latLngToWorld(lat,lng,zoom),n=worldToLatLng(w.x-dx,w.y-dy,zoom);lat=Math.max(-85,Math.min(85,n.lat));lng=n.lng;draw();}"
                + "else if(e.touches.length===2&&pinchDist>0){const d=Math.hypot(e.touches[0].clientX-e.touches[1].clientX,e.touches[0].clientY-e.touches[1].clientY);"
                + "zoom=Math.max(5,Math.min(19,pinchZoom+Math.log2(d/pinchDist)));draw();}},{passive:false});"
                + "cv.addEventListener('touchend',e=>{if(e.touches.length===0){drag=false;pinchDist=0;notify();}});"
                + "zoom=fitZoomForRadius(radiusM);resize();"
                + "</script></body></html>";
    }
}
