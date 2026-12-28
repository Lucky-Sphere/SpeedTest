package com.luckysphere.speedtest;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityNr;
import android.telephony.CellInfo;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.CellSignalStrength;
import android.telephony.CellSignalStrengthLte;
import android.telephony.CellSignalStrengthNr;
import android.telephony.SignalStrength;
import android.telephony.TelephonyManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    // ---------- test endpoints (Cloudflare public speed endpoints) ----------
    static final String DOWN = "https://speed.cloudflare.com/__down?bytes=";
    static final String UP = "https://speed.cloudflare.com/__up";
    static final String UA = "Mozilla/5.0 (Linux; Android 16) LYL SpeedTest/1.2";

    // ---------- test profile: light, fast, data-efficient ----------
    static final int PING_SAMPLES = 6;                       // + 1 warm-up probe (1 KB each)
    static final float PROBE_WARMUP_MS = 250f;
    static final int DOWNLOAD_MS = 5000;                     // 5 s download phase
    static final int UPLOAD_MS = 5000;                       // 5 s upload phase
    static final int WARMUP_MS = 600;                        // excluded from the average
    static final long DOWN_CAP_BYTES = 25L * 1024 * 1024;    // stop download early after 25 MB
    static final long UP_CAP_BYTES = 8L * 1024 * 1024;       // stop upload early after 8 MB
    static final int DOWN_STREAMS = 4;
    static final int UP_MIN_CHUNK = 16384;                   // 16 KB
    static final int UP_START_CHUNK = 65536;                 // 64 KB
    static final int UP_MAX_CHUNK = 1048576;                 // 1 MB

    // ---------- palette ----------
    static final int C_BG_TOP = 0xFF0B1226;
    static final int C_BG_BOTTOM = 0xFF060A14;
    static final int C_CARD = 0xFF111A2E;
    static final int C_TILE = 0xFF0C1528;
    static final int C_STROKE = 0x1FFFFFFF;
    static final int C_CHIP = 0xFF1A2540;
    static final int C_TEXT = 0xFFF8FAFC;
    static final int C_SOFT = 0xFFCBD5E1;
    static final int C_MUTED = 0xFF8FA0BC;
    static final int C_DIM = 0xFF64748B;
    static final int C_GREEN = 0xFF34D399;
    static final int C_CYAN = 0xFF22D3EE;
    static final int C_PURPLE = 0xFFA78BFA;
    static final int C_PINK = 0xFFF472B6;
    static final int C_AMBER = 0xFFFBBF24;
    static final int C_BLUE = 0xFF60A5FA;

    // ---------- UI ----------
    GaugeView gauge;
    TextView tvNetTitle, tvTypePill, tvNetSub, tvStatus, tvDate, tvData, tvServer;
    TextView tvDown, tvUp, tvPing, tvJitter;
    LinearLayout chipsRow;
    Button btnStart;
    ProgressBar progress;
    volatile boolean testing = false;

    static class NetInfo {
        String operator = "-";
        String simOperator = "-";
        String typeName = "-";
        boolean cellular = false;
        String rsrp = "-", rsrq = "-", snr = "-", band = "-", level = "-";
        boolean hasSignal = false;
        String tech = "-";
    }

    // =====================================================================
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        cleanupStorage();

        String[] perms = {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.READ_PHONE_STATE};
        List<String> need = new ArrayList<>();
        for (String p : perms) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 7);
        refreshNetworkAsync();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshNetworkAsync();
    }

    // =====================================================================
    // UI
    // =====================================================================
    private int dp(float v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private GradientDrawable glass(int color, float radiusDp) {
        GradientDrawable g = round(color, radiusDp);
        g.setStroke(dp(1), C_STROKE);
        return g;
    }

    private GradientDrawable gradient(int c1, int c2, float radiusDp) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{c1, c2});
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return t;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        c.setBackground(glass(C_CARD, 26f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        c.setLayoutParams(lp);
        return c;
    }

    private TextView sectionLabel(String s, int color) {
        TextView t = text(s, 11f, color, true);
        t.setLetterSpacing(0.16f);
        return t;
    }

    private StateListDrawable startButtonBg() {
        GradientDrawable normal = gradient(C_GREEN, C_CYAN, 50f);
        GradientDrawable pressed = gradient(0xFF22C58B, 0xFF0EA5C4, 50f);
        StateListDrawable sd = new StateListDrawable();
        sd.addState(new int[]{android.R.attr.state_pressed}, pressed);
        sd.addState(new int[]{}, normal);
        return sd;
    }

    private void buildUi() {
        ScrollView sv = new ScrollView(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{C_BG_TOP, C_BG_BOTTOM});
        sv.setBackground(bg);
        sv.setClipToPadding(false);
        sv.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(20), dp(18), dp(26));

        // ---------- header ----------
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = dp(16);
        header.setLayoutParams(hlp);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView title = text("LYL SpeedTest", 26f, C_TEXT, true);
        titles.addView(title);
        TextView sub = text("Mobile network speed test", 12.5f, C_MUTED, false);
        sub.setPadding(0, dp(2), 0, 0);
        titles.addView(sub);
        header.addView(titles);
        root.addView(header);

        // ---------- connection card ----------
        LinearLayout netCard = card();
        netCard.addView(sectionLabel("CONNECTION", C_CYAN));

        LinearLayout netRow = new LinearLayout(this);
        netRow.setOrientation(LinearLayout.HORIZONTAL);
        netRow.setGravity(Gravity.CENTER_VERTICAL);
        netRow.setPadding(0, dp(8), 0, 0);

        tvNetTitle = text("Reading network…", 18f, C_TEXT, true);
        LinearLayout.LayoutParams ntlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tvNetTitle.setLayoutParams(ntlp);
        netRow.addView(tvNetTitle);

        tvTypePill = text("—", 11.5f, C_GREEN, true);
        tvTypePill.setLetterSpacing(0.06f);
        GradientDrawable pill = round(0x2234D399, 50f);
        pill.setStroke(dp(1), 0x4D34D399);
        tvTypePill.setBackground(pill);
        tvTypePill.setPadding(dp(10), dp(4), dp(10), dp(4));
        netRow.addView(tvTypePill);
        netCard.addView(netRow);

        chipsRow = new LinearLayout(this);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(10);
        chipsRow.setLayoutParams(clp);
        netCard.addView(chipsRow);

        tvNetSub = text(" ", 12f, C_MUTED, false);
        tvNetSub.setPadding(0, dp(9), 0, 0);
        netCard.addView(tvNetSub);
        root.addView(netCard);

        // ---------- hero gauge card ----------
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.setPadding(dp(12), dp(8), dp(12), dp(14));
        GradientDrawable heroBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF141F38, 0xFF0F182B});
        heroBg.setCornerRadius(dp(28));
        heroBg.setStroke(dp(1), 0x26FFFFFF);
        hero.setBackground(heroBg);
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heroLp.bottomMargin = dp(14);
        hero.setLayoutParams(heroLp);

        gauge = new GaugeView(this);
        gauge.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(248)));
        gauge.setData(-1f, "READY", C_GREEN, C_CYAN);
        hero.addView(gauge);

        tvStatus = text("Tap START TEST", 13f, C_MUTED, false);
        tvStatus.setGravity(Gravity.CENTER);
        hero.addView(tvStatus);
        root.addView(hero);

        // ---------- start button ----------
        btnStart = new Button(this);
        btnStart.setText("START TEST");
        btnStart.setAllCaps(false);
        btnStart.setTextSize(17f);
        btnStart.setTextColor(0xFF04170F);
        btnStart.setTypeface(Typeface.DEFAULT_BOLD);
        btnStart.setBackground(startButtonBg());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(58));
        blp.bottomMargin = dp(8);
        btnStart.setLayoutParams(blp);
        btnStart.setStateListAnimator(null);
        btnStart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startTest();
            }
        });
        root.addView(btnStart);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(C_GREEN));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        plp.bottomMargin = dp(10);
        progress.setLayoutParams(plp);
        progress.setVisibility(View.INVISIBLE);
        root.addView(progress);

        // ---------- result card ----------
        LinearLayout resCard = card();
        LinearLayout resHead = new LinearLayout(this);
        resHead.setOrientation(LinearLayout.HORIZONTAL);
        resHead.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rhlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rhlp.bottomMargin = dp(12);
        resHead.setLayoutParams(rhlp);

        TextView resLabel = sectionLabel("RESULT", C_GREEN);
        resLabel.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        resHead.addView(resLabel);

        tvDate = text("Not tested yet", 12f, C_MUTED, false);
        tvDate.setGravity(Gravity.END);
        resHead.addView(tvDate);
        resCard.addView(resHead);

        TextView[] h = new TextView[1];
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.addView(tile("DOWNLOAD", "Mbps", C_GREEN, h, false));
        tvDown = h[0];
        row1.addView(tile("UPLOAD", "Mbps", C_PURPLE, h, true));
        tvUp = h[0];
        resCard.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, dp(10), 0, 0);
        row2.addView(tile("PING", "ms", C_BLUE, h, false));
        tvPing = h[0];
        row2.addView(tile("JITTER", "ms", C_AMBER, h, true));
        tvJitter = h[0];
        resCard.addView(row2);

        tvData = text("Data used   ↓ —   ↑ —", 12.5f, C_SOFT, false);
        tvData.setPadding(0, dp(14), 0, 0);
        resCard.addView(tvData);

        tvServer = text("Server   speed.cloudflare.com", 11.5f, C_DIM, false);
        tvServer.setPadding(0, dp(4), 0, 0);
        resCard.addView(tvServer);
        root.addView(resCard);

        sv.addView(root);
        sv.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                v.setPadding(0, bars.top, 0, bars.bottom);
                return WindowInsets.CONSUMED;
            }
        });
        setContentView(sv);
    }

    /** modern stat tile; writes its value TextView into holder[0] */
    private LinearLayout tile(String caption, String unit, int accent, TextView[] holder, boolean second) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setPadding(dp(14), dp(12), dp(14), dp(12));
        cell.setBackground(glass(C_TILE, 18f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (second) lp.leftMargin = dp(10);
        cell.setLayoutParams(lp);

        LinearLayout capRow = new LinearLayout(this);
        capRow.setOrientation(LinearLayout.HORIZONTAL);
        capRow.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(this);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dotLp.rightMargin = dp(6);
        dot.setLayoutParams(dotLp);
        dot.setBackground(round(accent, 50f));
        capRow.addView(dot);
        TextView cap = text(caption, 10.5f, accent, true);
        cap.setLetterSpacing(0.12f);
        capRow.addView(cap);
        cell.addView(capRow);

        LinearLayout valRow = new LinearLayout(this);
        valRow.setOrientation(LinearLayout.HORIZONTAL);
        valRow.setBaselineAligned(true);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vlp.topMargin = dp(8);
        valRow.setLayoutParams(vlp);

        TextView value = text("—", 29f, C_TEXT, true);
        valRow.addView(value);
        TextView u = text(unit, 11.5f, C_MUTED, false);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ulp.leftMargin = dp(4);
        u.setLayoutParams(ulp);
        valRow.addView(u);
        cell.addView(valRow);

        holder[0] = value;
        return cell;
    }

    // =====================================================================
    // Network / signal info
    // =====================================================================
    private static String typeName(int type) {
        switch (type) {
            case TelephonyManager.NETWORK_TYPE_LTE: return "LTE (4G)";
            case TelephonyManager.NETWORK_TYPE_NR: return "5G NR";
            case TelephonyManager.NETWORK_TYPE_HSPAP:
            case TelephonyManager.NETWORK_TYPE_HSPA:
            case TelephonyManager.NETWORK_TYPE_HSDPA:
            case TelephonyManager.NETWORK_TYPE_HSUPA:
            case TelephonyManager.NETWORK_TYPE_UMTS: return "3G";
            case TelephonyManager.NETWORK_TYPE_EDGE:
            case TelephonyManager.NETWORK_TYPE_GPRS: return "2G";
            default: return "type " + type;
        }
    }

    private static boolean validRsrp(int v) { return v >= -156 && v <= -44; }
    private static boolean validRsrq(int v) { return v >= -43 && v <= 3; }
    private static boolean validSnr(int v) { return v >= -20 && v <= 35; }

    private NetInfo collectNetInfo() {
        NetInfo ni = new NetInfo();
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            Network active = cm.getActiveNetwork();
            NetworkCapabilities caps = active == null ? null : cm.getNetworkCapabilities(active);
            ni.cellular = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
        } catch (Throwable ignored) {}

        TelephonyManager tm = (TelephonyManager) getSystemService(Context.TELEPHONY_SERVICE);
        if (tm == null) return ni;

        try { ni.operator = tm.getNetworkOperatorName(); } catch (Throwable ignored) {}
        try { ni.simOperator = tm.getSimOperatorName(); } catch (Throwable ignored) {}
        if (ni.operator == null || ni.operator.isEmpty()) ni.operator = "-";
        if (ni.simOperator == null || ni.simOperator.isEmpty()) ni.simOperator = "-";

        int type = TelephonyManager.NETWORK_TYPE_UNKNOWN;
        try { type = tm.getDataNetworkType(); } catch (Throwable ignored) {}
        if (type == TelephonyManager.NETWORK_TYPE_UNKNOWN) {
            try { type = tm.getNetworkType(); } catch (Throwable ignored) {}
        }
        ni.typeName = typeName(type);

        try {
            List<CellInfo> list = tm.getAllCellInfo();
            if (list != null && !list.isEmpty()) {
                CellInfo best = null;
                for (CellInfo ci : list) {
                    if (!(ci instanceof CellInfoLte) && !(ci instanceof CellInfoNr)) continue;
                    if (best == null) best = ci;
                    if (ci.isRegistered()) { best = ci; break; }
                }
                if (best instanceof CellInfoLte) {
                    CellInfoLte ci = (CellInfoLte) best;
                    CellSignalStrengthLte s = ci.getCellSignalStrength();
                    applyLte(ni, s.getRsrp(), s.getRsrq(), s.getRssnr(), s.getLevel());
                    try {
                        CellIdentityLte id = ci.getCellIdentity();
                        int[] bands = id.getBands();
                        if (bands != null && bands.length > 0) ni.band = joinInts(bands);
                    } catch (Throwable ignored) {}
                } else if (best instanceof CellInfoNr) {
                    CellInfoNr ci = (CellInfoNr) best;
                    CellSignalStrengthNr s = (CellSignalStrengthNr) ci.getCellSignalStrength();
                    applyNr(ni, s.getSsRsrp(), s.getSsRsrq(), s.getSsSinr(), s.getLevel());
                    try {
                        CellIdentityNr id = (CellIdentityNr) ci.getCellIdentity();
                        int[] bands = id.getBands();
                        if (bands != null && bands.length > 0) ni.band = joinInts(bands);
                    } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}

        if (!ni.hasSignal) {
            try {
                SignalStrength ss = tm.getSignalStrength();
                if (ss != null) {
                    for (CellSignalStrength c : ss.getCellSignalStrengths()) {
                        if (c instanceof CellSignalStrengthLte) {
                            CellSignalStrengthLte s = (CellSignalStrengthLte) c;
                            applyLte(ni, s.getRsrp(), s.getRsrq(), s.getRssnr(), s.getLevel());
                            break;
                        } else if (c instanceof CellSignalStrengthNr) {
                            CellSignalStrengthNr s = (CellSignalStrengthNr) c;
                            applyNr(ni, s.getSsRsrp(), s.getSsRsrq(), s.getSsSinr(), s.getLevel());
                            break;
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
        return ni;
    }

    private void applyLte(NetInfo ni, int rsrp, int rsrq, int snr, int level) {
        ni.tech = "LTE";
        boolean any = false;
        if (validRsrp(rsrp)) { ni.rsrp = String.valueOf(rsrp); any = true; }
        if (validRsrq(rsrq)) { ni.rsrq = String.valueOf(rsrq); any = true; }
        if (validSnr(snr)) { ni.snr = String.valueOf(snr); any = true; }
        if (level >= 0 && level <= 4) { ni.level = (level + 1) + "/4"; any = true; }
        ni.hasSignal = any;
    }

    private void applyNr(NetInfo ni, int rsrp, int rsrq, int sinr, int level) {
        ni.tech = "NR";
        boolean any = false;
        if (validRsrp(rsrp)) { ni.rsrp = String.valueOf(rsrp); any = true; }
        if (validRsrq(rsrq)) { ni.rsrq = String.valueOf(rsrq); any = true; }
        if (validSnr(sinr)) { ni.snr = String.valueOf(sinr); any = true; }
        if (level >= 0 && level <= 4) { ni.level = (level + 1) + "/4"; any = true; }
        ni.hasSignal = any;
    }

    private static String joinInts(int[] a) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length; i++) {
            if (i > 0) sb.append("+");
            sb.append(a[i]);
        }
        return sb.toString();
    }

    private TextView chip(String label) {
        TextView t = text(label, 11.5f, C_SOFT, true);
        GradientDrawable g = round(C_CHIP, 50f);
        g.setStroke(dp(1), 0x14FFFFFF);
        t.setBackground(g);
        t.setPadding(dp(10), dp(5), dp(10), dp(5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        t.setLayoutParams(lp);
        return t;
    }

    private void refreshNetworkAsync() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final NetInfo ni = collectNetInfo();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        showNet(ni);
                    }
                });
            }
        }).start();
    }

    private void showNet(NetInfo ni) {
        tvNetTitle.setText(ni.operator);
        tvTypePill.setText(ni.typeName);

        chipsRow.removeAllViews();
        if (ni.hasSignal) {
            int count = 0;
            boolean snrShown = false;
            if (!"-".equals(ni.rsrp)) { chipsRow.addView(chip("RSRP " + ni.rsrp + " dBm")); count++; }
            if (!"-".equals(ni.rsrq) && count < 3) { chipsRow.addView(chip("RSRQ " + ni.rsrq + " dB")); count++; }
            if (!"-".equals(ni.snr) && count < 3) { chipsRow.addView(chip("SNR " + ni.snr + " dB")); count++; snrShown = true; }
            if (!snrShown && !"-".equals(ni.band) && count < 3) { chipsRow.addView(chip("Band " + ni.band)); count++; }
            if (count == 0) chipsRow.addView(chip("Signal n/a"));
        } else {
            chipsRow.addView(chip("Signal info unavailable"));
        }

        StringBuilder sub = new StringBuilder();
        if (ni.hasSignal) {
            if (!"-".equals(ni.band)) sub.append("Band ").append(ni.band).append("  ·  ");
            if (!"-".equals(ni.level)) sub.append(ni.level).append(" bars  ·  ");
        }
        sub.append("SIM ").append(ni.simOperator).append(ni.cellular ? "  ·  mobile data" : "  ·  not on mobile data");
        tvNetSub.setText(sub.toString());
    }

    // =====================================================================
    // Test engine
    // =====================================================================
    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    private void status(final String s) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                tvStatus.setText(s);
            }
        });
    }

    private void gaugeFromThread(final float value, final String phase, final int c1, final int c2) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                gauge.setData(value, phase, c1, c2);
            }
        });
    }

    private void startTest() {
        if (testing) return;
        testing = true;
        btnStart.setEnabled(false);
        btnStart.setAlpha(0.55f);
        btnStart.setText("TESTING…");
        progress.setVisibility(View.VISIBLE);
        tvDown.setText("—");
        tvUp.setText("—");
        tvPing.setText("—");
        tvJitter.setText("—");
        tvData.setText("Data used   ↓ —   ↑ —");
        tvServer.setText("Server   speed.cloudflare.com");
        tvStatus.setText("Starting…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                runTest();
            }
        }).start();
    }

    private void runTest() {
        final NetInfo ni = collectNetInfo();
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                showNet(ni);
            }
        });

        // --- server location meta (best effort, tiny JSON) ---
        String colo = "", city = "";
        try {
            String meta = httpGetString("https://speed.cloudflare.com/meta", 4000);
            if (meta != null) {
                Matcher m = Pattern.compile("\"colo\"\\s*:\\s*\"([^\"]+)\"").matcher(meta);
                if (m.find()) colo = m.group(1);
                m = Pattern.compile("\"city\"\\s*:\\s*\"([^\"]+)\"").matcher(meta);
                if (m.find()) city = m.group(1);
            }
        } catch (Throwable ignored) {}

        // --- 1) latency ---
        status("Measuring latency…");
        gaugeFromThread(-1f, "PING", C_BLUE, C_CYAN);
        double[] ping = pingTest();
        final double pingAvg = ping == null ? Double.NaN : ping[0];
        final double jitter = ping == null ? Double.NaN : ping[1];

        // --- 2) download ---
        status("Testing download…");
        gaugeFromThread(-1f, "DOWNLOAD", C_GREEN, C_CYAN);
        Counter dc = new Counter();
        double downMbps = downloadTest(dc);

        // --- 3) upload ---
        status("Testing upload…");
        gaugeFromThread(-1f, "UPLOAD", C_PURPLE, C_PINK);
        Counter uc = new Counter();
        double upMbps = uploadTest(uc);

        final double down = downMbps, up = upMbps;
        final double downMB = dc.bytes.get() / 1048576.0;
        final double upMB = uc.bytes.get() / 1048576.0;
        final String fColo = colo, fCity = city;
        final String when = new SimpleDateFormat("dd MMM yyyy · h:mm a", Locale.US).format(new Date());

        cleanupStorage();

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                tvPing.setText(Double.isNaN(pingAvg) ? "—" : String.valueOf(Math.round(pingAvg)));
                tvJitter.setText(Double.isNaN(jitter) ? "—" : String.valueOf(Math.round(jitter)));
                tvDown.setText(String.format(Locale.US, "%.2f", down));
                tvUp.setText(String.format(Locale.US, "%.2f", up));
                tvDate.setText(when);
                tvData.setText("Data used   ↓ " + String.format(Locale.US, "%.1f", downMB) + " MB   ↑ "
                        + String.format(Locale.US, "%.1f", upMB) + " MB");
                tvServer.setText("Server   speed.cloudflare.com" + (fColo.isEmpty() ? "" : " · " + fColo)
                        + (fCity.isEmpty() ? "" : " (" + fCity + ")"));
                gauge.setData((float) down, "DOWNLOAD", C_GREEN, C_CYAN);
                progress.setVisibility(View.INVISIBLE);
                btnStart.setEnabled(true);
                btnStart.setAlpha(1f);
                btnStart.setText("TEST AGAIN");
                tvStatus.setText("Test complete");
                testing = false;
            }
        });
    }

    private static class Counter {
        final AtomicLong bytes = new AtomicLong();
        volatile boolean stop = false;
    }

    // ---------- latency ----------
    private double[] pingTest() {
        // one tiny warm-up request to bring the radio / DNS up
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(DOWN + "1000").openConnection();
            c.setRequestProperty("User-Agent", UA);
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setUseCaches(false);
            c.getResponseCode();
            InputStream in = c.getInputStream();
            byte[] b = new byte[256];
            while (in.read(b) > 0) { /* drain */ }
            in.close();
            c.disconnect();
        } catch (Throwable ignored) {}

        double[] samples = new double[PING_SAMPLES];
        int n = 0, attempts = 0;
        while (n < PING_SAMPLES && attempts < PING_SAMPLES + 3) {
            attempts++;
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(DOWN + "1000").openConnection();
                c.setRequestProperty("User-Agent", UA);
                c.setRequestProperty("Cache-Control", "no-cache");
                c.setUseCaches(false);
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                long t0 = System.nanoTime();
                int code = c.getResponseCode();
                if (code != 200) continue;
                InputStream in = c.getInputStream();
                in.read();
                long t1 = System.nanoTime();
                in.close();
                samples[n++] = (t1 - t0) / 1e6;
            } catch (Throwable ignored) {
            } finally {
                if (c != null) c.disconnect();
            }
        }
        if (n == 0) return null;
        double sum = 0;
        for (int i = 0; i < n; i++) sum += samples[i];
        double avg = sum / n;
        double jit = 0;
        for (int i = 1; i < n; i++) jit += Math.abs(samples[i] - samples[i - 1]);
        if (n > 1) jit /= (n - 1);
        return new double[]{avg, jit};
    }

    // ---------- download ----------
    private double downloadTest(final Counter c) {
        Thread[] workers = new Thread[DOWN_STREAMS];
        for (int i = 0; i < workers.length; i++) {
            workers[i] = new Thread(new Runnable() {
                @Override
                public void run() {
                    downloadWorker(c);
                }
            });
            workers[i].setDaemon(true);
            workers[i].start();
        }
        sleepQuiet(WARMUP_MS);
        long base = c.bytes.get();
        long t0 = System.nanoTime();
        long deadline = t0 + DOWNLOAD_MS * 1000000L;
        while (true) {
            sleepQuiet(100);
            long now = System.nanoTime();
            long got = c.bytes.get() - base;
            double elapsed = (now - t0) / 1e9;
            if (now >= deadline || got >= DOWN_CAP_BYTES) break;
            if (elapsed >= 0.25) {
                gaugeFromThread((float) (got * 8.0 / elapsed / 1e6), "DOWNLOAD", C_GREEN, C_CYAN);
            }
        }
        c.stop = true;
        long end = c.bytes.get();
        double sec = Math.max((System.nanoTime() - t0) / 1e9, 0.001);
        for (Thread t : workers) {
            try { t.join(1200); } catch (InterruptedException ignored) {}
        }
        return (end - base) * 8.0 / sec / 1e6;
    }

    private void downloadWorker(Counter c) {
        while (!c.stop) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(DOWN + "50000000").openConnection();
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Cache-Control", "no-cache");
                conn.setUseCaches(false);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                int code = conn.getResponseCode();
                if (code != 200) {
                    sleepQuiet(150);
                    continue;
                }
                InputStream in = conn.getInputStream();
                byte[] buf = new byte[32768];
                int r;
                while (!c.stop && (r = in.read(buf)) > 0) {
                    c.bytes.addAndGet(r);
                }
                in.close();
            } catch (Throwable ignored) {
                if (!c.stop) sleepQuiet(150);
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
    }

    // ---------- upload ----------
    // Fixed-length POSTs; a payload counts only after the server confirms it with HTTP 200.
    private double uploadTest(final Counter c) {
        byte[] pattern = new byte[262144];
        for (int i = 0; i < pattern.length; i++) pattern[i] = (byte) (i * 31 + 7);
        int chunk = UP_START_CHUNK;
        long confirmed = 0;
        long tStart = System.nanoTime();
        long deadline = tStart + UPLOAD_MS * 1000000L;
        while (System.nanoTime() < deadline && confirmed < UP_CAP_BYTES) {
            HttpURLConnection conn = null;
            long t0 = System.nanoTime();
            try {
                conn = (HttpURLConnection) new URL(UP).openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(chunk);
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Content-Type", "application/octet-stream");
                conn.setRequestProperty("Cache-Control", "no-cache");
                conn.setUseCaches(false);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(12000);
                OutputStream out = conn.getOutputStream();
                int off = 0;
                while (off < chunk) {
                    int nn = Math.min(pattern.length, chunk - off);
                    out.write(pattern, 0, nn);
                    off += nn;
                }
                out.flush();
                out.close();
                int code = conn.getResponseCode();
                try {
                    InputStream in = conn.getInputStream();
                    byte[] sink = new byte[512];
                    while (in.read(sink) > 0) { /* drain */ }
                    in.close();
                } catch (Throwable ignored) {}
                long t1 = System.nanoTime();
                if (code == 200 || code == 201 || code == 204) {
                    confirmed += chunk;
                    c.bytes.set(confirmed);
                    double elapsed = (t1 - tStart) / 1e9;
                    if (elapsed >= 0.25) {
                        gaugeFromThread((float) (confirmed * 8.0 / elapsed / 1e6), "UPLOAD", C_PURPLE, C_PINK);
                    }
                    double dt = (t1 - t0) / 1e9;
                    if (dt < 0.35 && chunk < UP_MAX_CHUNK) chunk *= 2;
                    else if (dt > 2.0 && chunk > UP_MIN_CHUNK) chunk /= 2;
                } else {
                    if (chunk > UP_MIN_CHUNK) chunk /= 2;
                    sleepQuiet(100);
                }
            } catch (Throwable ignored) {
                if (chunk > UP_MIN_CHUNK) chunk /= 2;
                sleepQuiet(100);
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        double sec = Math.max((System.nanoTime() - tStart) / 1e9, 0.001);
        if (confirmed <= 0) return 0;
        return confirmed * 8.0 / sec / 1e6;
    }

    // =====================================================================
    // HTTP helpers / housekeeping
    // =====================================================================
    private String httpGetString(String url, int timeoutMs) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("User-Agent", UA);
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setUseCaches(false);
            if (c.getResponseCode() != 200) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] b = new byte[1024];
            int r;
            while ((r = in.read(b)) > 0 && bos.size() < 8192) bos.write(b, 0, r);
            in.close();
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** The app stores nothing; wipe cache/temp files (there are none by design). */
    private void cleanupStorage() {
        try {
            File ext = getExternalFilesDir(null);
            if (ext != null) deleteChildren(ext);
        } catch (Throwable ignored) {}
        try {
            deleteChildren(getCacheDir());
        } catch (Throwable ignored) {}
    }

    private static void deleteChildren(File dir) {
        try {
            File[] kids = dir.listFiles();
            if (kids == null) return;
            for (File k : kids) deleteRecursive(k);
        } catch (Throwable ignored) {}
    }

    private static void deleteRecursive(File f) {
        try {
            if (f.isDirectory()) {
                File[] kids = f.listFiles();
                if (kids != null) for (File k : kids) deleteRecursive(k);
            }
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        } catch (Throwable ignored) {}
    }
}
