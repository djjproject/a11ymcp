package com.djjproject.a11ymcp;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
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
import android.widget.EditText;
import android.graphics.drawable.RippleDrawable;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/**
 * Full-screen interactive map geofence picker styled in A11yMCP's Material 3 palette:
 * - Outlined address/place search bar (Android Geocoder)
 * - Framed interactive Google Maps tile map with live blue radius circle & my-location button
 * - Radius slider (100m ~ 5km) + A11yMCP segmented pill toggle (Enter / Exit)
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

        public Result(double lat, double lng, int radiusMeters, String locationEvent, String placeName) {
            this.latitude = lat;
            this.longitude = lng;
            this.radiusMeters = radiusMeters;
            this.locationEvent = locationEvent;
            this.placeName = placeName;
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
        final boolean[] mapReady = new boolean[]{false};

        // Exact A11yMCP Material 3 palette
        final int colBg = isDark ? 0xFF111318 : 0xFFF4F6FA;
        final int colSurface = isDark ? 0xFF1D2026 : 0xFFFFFFFF;
        final int colSurfaceAlt = isDark ? 0xFF252A33 : 0xFFEFF3FA;
        final int colPrimary = isDark ? 0xFFA8C7FA : 0xFF1A73E8;
        final int colOnPrimary = isDark ? 0xFF062E6F : 0xFFFFFFFF;
        final int colTonalBg = isDark ? 0xFF2B3447 : 0xFFD3E3FD;
        final int colOnTonal = isDark ? 0xFFD3E3FD : 0xFF041E49;
        final int colOutline = isDark ? 0xFF44474F : 0xFFC4C7C5;
        final int colTextPrimary = isDark ? 0xFFE3E2E6 : 0xFF1F1F1F;
        final int colTextSecondary = isDark ? 0xFFAAB0BC : 0xFF5E6368;

        final Dialog dlg = new Dialog(activity,
                isDark ? android.R.style.Theme_DeviceDefault_NoActionBar
                        : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        Window win = dlg.getWindow();
        if (win != null) {
            win.setStatusBarColor(colBg);
            win.setNavigationBarColor(colBg);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                View decor = win.getDecorView();
                int flags = decor.getSystemUiVisibility();
                if (isDark) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                else flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                decor.setSystemUiVisibility(flags);
            }
        }

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(colBg);

        final int colRipple = isDark ? 0x33FFFFFF : 0x22000000;

        // --- 1. A11yMCP Header Bar (Title + circular X close button) ---
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 14), dp(activity, 10));
        root.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvTitle = new TextView(activity);
        tvTitle.setText(activity.getString(R.string.loc_picker_title));
        tvTitle.setTextSize(17.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(colTextPrimary);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tLp.rightMargin = dp(activity, 12);
        header.addView(tvTitle, tLp);

        TextView btnClose = new TextView(activity);
        btnClose.setText("✕");
        btnClose.setTextSize(16f);
        btnClose.setTextColor(colTextPrimary);
        btnClose.setGravity(Gravity.CENTER);
        GradientDrawable closeBg = new GradientDrawable();
        closeBg.setShape(GradientDrawable.OVAL);
        closeBg.setColor(colSurface);
        closeBg.setStroke(dp(activity, 1), colOutline);
        btnClose.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), closeBg, closeBg));
        btnClose.setOnClickListener(v -> dlg.dismiss());
        header.addView(btnClose, new LinearLayout.LayoutParams(dp(activity, 36), dp(activity, 36)));

        // --- 2. Scrollable Body (Search + Map Card + Controls Card) ---
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(activity, 14), dp(activity, 2), dp(activity, 14), dp(activity, 18));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Outlined Search Row (A11yMCP style with leading search icon + vertically centered input)
        LinearLayout searchRow = new LinearLayout(activity);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setPadding(dp(activity, 14), 0, dp(activity, 7), 0);
        GradientDrawable srBg = new GradientDrawable();
        srBg.setCornerRadius(dp(activity, 14));
        srBg.setColor(colSurface);
        srBg.setStroke(dp(activity, 1), colOutline);
        searchRow.setBackground(srBg);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 48));
        srLp.bottomMargin = dp(activity, 12);
        body.addView(searchRow, srLp);

        ImageView ivSearchIcon = new ImageView(activity);
        ivSearchIcon.setImageResource(R.drawable.ic_search);
        ivSearchIcon.setColorFilter(colTextSecondary);
        ivSearchIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        LinearLayout.LayoutParams siLp = new LinearLayout.LayoutParams(dp(activity, 18), dp(activity, 18));
        siLp.rightMargin = dp(activity, 10);
        searchRow.addView(ivSearchIcon, siLp);

        final EditText etSearch = new EditText(activity);
        etSearch.setHint(activity.getString(R.string.loc_picker_search_hint));
        etSearch.setHintTextColor(colTextSecondary);
        etSearch.setTextColor(colTextPrimary);
        etSearch.setTextSize(14f);
        etSearch.setBackground(null);
        etSearch.setSingleLine(true);
        etSearch.setGravity(Gravity.CENTER_VERTICAL);
        etSearch.setIncludeFontPadding(false);
        etSearch.setPadding(0, 0, dp(activity, 8), 0);
        etSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchRow.addView(etSearch, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));

        TextView btnGoSearch = new TextView(activity);
        btnGoSearch.setText(activity.getString(R.string.loc_picker_search_btn));
        btnGoSearch.setTextSize(12.5f);
        btnGoSearch.setTypeface(Typeface.DEFAULT_BOLD);
        btnGoSearch.setTextColor(colOnTonal);
        btnGoSearch.setGravity(Gravity.CENTER);
        btnGoSearch.setIncludeFontPadding(false);
        btnGoSearch.setPadding(dp(activity, 14), 0, dp(activity, 14), 0);
        GradientDrawable gsBg = new GradientDrawable();
        gsBg.setCornerRadius(dp(activity, 999));
        gsBg.setColor(colTonalBg);
        btnGoSearch.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), gsBg, gsBg));
        searchRow.addView(btnGoSearch, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(activity, 34)));

        // Card 1: Interactive Map + Address Summary Footer
        LinearLayout cardMap = new LinearLayout(activity);
        cardMap.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable mapCardBg = new GradientDrawable();
        mapCardBg.setCornerRadius(dp(activity, 18));
        mapCardBg.setColor(colSurface);
        mapCardBg.setStroke(dp(activity, 1), colOutline);
        cardMap.setBackground(mapCardBg);
        cardMap.setClipToOutline(true);
        LinearLayout.LayoutParams mcLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mcLp.bottomMargin = dp(activity, 12);
        body.addView(cardMap, mcLp);

        int screenH = activity.getResources().getDisplayMetrics().heightPixels;
        int mapHeight = Math.max(dp(activity, 270), (int) (screenH * 0.44f));
        FrameLayout mapFrame = new FrameLayout(activity);
        cardMap.addView(mapFrame, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, mapHeight));

        final WebView webView = new WebView(activity);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        webView.setBackgroundColor(colSurfaceAlt);
        mapFrame.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Floating My Location button (bottom-right of map) using Material vector icon
        final ImageView btnMyLoc = new ImageView(activity);
        btnMyLoc.setImageResource(R.drawable.ic_my_location);
        btnMyLoc.setColorFilter(colTextPrimary);
        btnMyLoc.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btnMyLoc.setPadding(dp(activity, 10), dp(activity, 10), dp(activity, 10), dp(activity, 10));
        GradientDrawable mlBg = new GradientDrawable();
        mlBg.setShape(GradientDrawable.OVAL);
        mlBg.setColor(colSurface);
        mlBg.setStroke(dp(activity, 1), colOutline);
        btnMyLoc.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), mlBg, mlBg));
        btnMyLoc.setElevation(dp(activity, 3));
        FrameLayout.LayoutParams mlLp = new FrameLayout.LayoutParams(
                dp(activity, 42), dp(activity, 42), Gravity.END | Gravity.BOTTOM);
        mlLp.setMargins(0, 0, dp(activity, 12), dp(activity, 12));
        mapFrame.addView(btnMyLoc, mlLp);

        // Address Footer inside Map Card
        LinearLayout addrFooter = new LinearLayout(activity);
        addrFooter.setOrientation(LinearLayout.VERTICAL);
        addrFooter.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));
        cardMap.addView(addrFooter, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final TextView tvAddrTitle = new TextView(activity);
        tvAddrTitle.setText(curAddress[0].isEmpty()
                ? String.format(Locale.US, "%.5f, %.5f", curLat[0], curLng[0])
                : curAddress[0]);
        tvAddrTitle.setTextSize(14.5f);
        tvAddrTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvAddrTitle.setTextColor(colTextPrimary);
        tvAddrTitle.setMaxLines(2);
        tvAddrTitle.setEllipsize(TextUtils.TruncateAt.END);
        addrFooter.addView(tvAddrTitle);

        final TextView tvAddrSub = new TextView(activity);
        tvAddrSub.setText(String.format(Locale.US, "%.5f, %.5f", curLat[0], curLng[0]));
        tvAddrSub.setTextSize(11.5f);
        tvAddrSub.setTypeface(Typeface.MONOSPACE);
        tvAddrSub.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams asLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        asLp.topMargin = dp(activity, 3);
        addrFooter.addView(tvAddrSub, asLp);

        // Card 2: Radius Slider + A11yMCP Segmented Toggle (Enter / Exit)
        LinearLayout cardOpts = new LinearLayout(activity);
        cardOpts.setOrientation(LinearLayout.VERTICAL);
        cardOpts.setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 16));
        GradientDrawable coBg = new GradientDrawable();
        coBg.setCornerRadius(dp(activity, 18));
        coBg.setColor(colSurface);
        coBg.setStroke(dp(activity, 1), colOutline);
        cardOpts.setBackground(coBg);
        body.addView(cardOpts, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout radHdr = new LinearLayout(activity);
        radHdr.setOrientation(LinearLayout.HORIZONTAL);
        radHdr.setGravity(Gravity.CENTER_VERTICAL);
        cardOpts.addView(radHdr, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvRadTitle = new TextView(activity);
        tvRadTitle.setText(activity.getString(R.string.loc_picker_radius_title));
        tvRadTitle.setTextSize(13.5f);
        tvRadTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvRadTitle.setTextColor(colTextPrimary);
        radHdr.addView(tvRadTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final TextView tvRadiusBadge = new TextView(activity);
        tvRadiusBadge.setText(formatRadius(curRadius[0]));
        tvRadiusBadge.setTextSize(12.5f);
        tvRadiusBadge.setTypeface(Typeface.DEFAULT_BOLD);
        tvRadiusBadge.setTextColor(colOnTonal);
        tvRadiusBadge.setPadding(dp(activity, 10), dp(activity, 4), dp(activity, 10), dp(activity, 4));
        GradientDrawable rbBg = new GradientDrawable();
        rbBg.setCornerRadius(dp(activity, 999));
        rbBg.setColor(colTonalBg);
        tvRadiusBadge.setBackground(rbBg);
        radHdr.addView(tvRadiusBadge);

        SeekBar sbRadius = new SeekBar(activity);
        sbRadius.setMax(RADIUS_STOPS.length - 1);
        sbRadius.setProgress(curStopIdx[0]);
        sbRadius.setProgressTintList(ColorStateList.valueOf(colPrimary));
        sbRadius.setThumbTintList(ColorStateList.valueOf(colPrimary));
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sbLp.topMargin = dp(activity, 10);
        sbLp.bottomMargin = dp(activity, 14);
        cardOpts.addView(sbRadius, sbLp);

        // Segmented Pill Bar (A11yMCP style)
        LinearLayout segWrap = new LinearLayout(activity);
        segWrap.setOrientation(LinearLayout.HORIZONTAL);
        segWrap.setPadding(dp(activity, 4), dp(activity, 4), dp(activity, 4), dp(activity, 4));
        GradientDrawable swBg = new GradientDrawable();
        swBg.setCornerRadius(dp(activity, 999));
        swBg.setColor(colSurfaceAlt);
        swBg.setStroke(dp(activity, 1), colOutline);
        segWrap.setBackground(swBg);
        cardOpts.addView(segWrap, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final TextView pillEnter = new TextView(activity);
        final TextView pillExit = new TextView(activity);
        pillEnter.setText(activity.getString(R.string.loc_picker_enter_label));
        pillExit.setText(activity.getString(R.string.loc_picker_exit_label));
        for (TextView tv : new TextView[]{pillEnter, pillExit}) {
            tv.setTextSize(13f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setGravity(Gravity.CENTER);
            tv.setSingleLine(true);
            tv.setPadding(dp(activity, 8), dp(activity, 10), dp(activity, 8), dp(activity, 10));
        }
        segWrap.addView(pillEnter, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        segWrap.addView(pillExit, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Runnable syncModePills = () -> {
            boolean isEnter = "enter".equals(curEvent[0]);
            GradientDrawable activeBg = new GradientDrawable();
            activeBg.setCornerRadius(dp(activity, 999));
            activeBg.setColor(colPrimary);
            pillEnter.setBackground(isEnter ? activeBg : null);
            pillEnter.setTextColor(isEnter ? colOnPrimary : colTextSecondary);
            pillExit.setBackground(!isEnter ? activeBg : null);
            pillExit.setTextColor(!isEnter ? colOnPrimary : colTextSecondary);
        };
        pillEnter.setOnClickListener(v -> { curEvent[0] = "enter"; syncModePills.run(); });
        pillExit.setOnClickListener(v -> { curEvent[0] = "exit"; syncModePills.run(); });
        syncModePills.run();

        // Helper: reverse geocode coordinates -> address footer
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
                tvRadiusBadge.setText(formatRadius(curRadius[0]));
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

        // --- 3. Bottom Action Bar (Cancel + Done, matching A11yMCP full-screen editors) ---
        LinearLayout botBar = new LinearLayout(activity);
        botBar.setOrientation(LinearLayout.HORIZONTAL);
        botBar.setGravity(Gravity.CENTER_VERTICAL);
        botBar.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 14));
        botBar.setBackgroundColor(colBg);
        root.addView(botBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView btnCancel = new TextView(activity);
        btnCancel.setText(activity.getString(R.string.btn_cancel));
        btnCancel.setTextSize(14f);
        btnCancel.setTypeface(Typeface.DEFAULT_BOLD);
        btnCancel.setTextColor(colTextPrimary);
        btnCancel.setGravity(Gravity.CENTER);
        btnCancel.setPadding(dp(activity, 16), dp(activity, 13), dp(activity, 16), dp(activity, 13));
        GradientDrawable cancelBg = new GradientDrawable();
        cancelBg.setCornerRadius(dp(activity, 999));
        cancelBg.setColor(colSurface);
        cancelBg.setStroke(dp(activity, 1), colOutline);
        btnCancel.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), cancelBg, cancelBg));
        btnCancel.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        cbLp.rightMargin = dp(activity, 8);
        botBar.addView(btnCancel, cbLp);

        TextView btnDone = new TextView(activity);
        btnDone.setText(activity.getString(R.string.btn_done));
        btnDone.setTextSize(14f);
        btnDone.setTypeface(Typeface.DEFAULT_BOLD);
        btnDone.setTextColor(colOnPrimary);
        btnDone.setGravity(Gravity.CENTER);
        btnDone.setPadding(dp(activity, 16), dp(activity, 13), dp(activity, 16), dp(activity, 13));
        GradientDrawable doneBg = new GradientDrawable();
        doneBg.setCornerRadius(dp(activity, 999));
        doneBg.setColor(colPrimary);
        btnDone.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), doneBg, doneBg));
        btnDone.setOnClickListener(v -> {
            if (listener != null) {
                String pname = curAddress[0] != null ? curAddress[0].trim() : "";
                listener.onPicked(new Result(curLat[0], curLng[0], curRadius[0], curEvent[0], pname));
            }
            dlg.dismiss();
        });
        botBar.addView(btnDone, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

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
