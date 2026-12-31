package com.luckysphere.speedtest;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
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
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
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
import java.util.Collections;
import java.util.Comparator;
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
    static final String META = "https://speed.cloudflare.com/meta";
    static final String UA = "Mozilla/5.0 (Linux; Android 16) LYL SpeedTest/2.0";

    // ---------- test profile: light on slow links, speed-adaptive on fast ones ----------
    static final int PING_SAMPLES = 6;                       // + 1 warm-up probe (1 KB each)
    static final int DOWNLOAD_MS = 5000;                     // hard max download measurement window
    static final int UPLOAD_MS = 5000;                       // hard max upload measurement window
    static final int WARMUP_MS = 600;                        // download warm-up, excluded from the average
    // Base data caps, kept for slow links: a phase stops once this much has moved.
    static final long DOWN_CAP_BYTES = 25L * 1024 * 1024;    // 25 MB download
    static final long UP_CAP_BYTES = 8L * 1024 * 1024;       // 8 MB upload
    // On fast links the budget grows with the measured rate so a full measurement
    // window fits, up to a hard ceiling (warm-up bytes included in both).
    static final long DOWN_MAX_CAP_BYTES = 500L * 1024 * 1024; // 500 MB download ceiling
    static final long UP_MAX_CAP_BYTES = 250L * 1024 * 1024;   // 250 MB upload ceiling (+ in-flight POSTs)
    static final double DOWN_TARGET_MEASURE_S = 2.0;         // steady window a fast link gets
    static final double UP_TARGET_MEASURE_S = 2.0;
    static final long DOWN_WARMUP_MAX_BYTES = 40L * 1024 * 1024; // warm-up data ceiling
    static final int DOWN_STREAMS = 4;
    static final int UP_STREAMS = 4;                         // parallel upload streams on fast links
    static final int UP_WARMUP_MS = 400;                     // upload chunk-size ramp, excluded
    static final long UP_WARMUP_MAX_BYTES = 40L * 1024 * 1024;
    static final int UP_MIN_CHUNK = 16384;                   // 16 KB
    static final int UP_START_CHUNK = 65536;                 // 64 KB
    static final int UP_MAX_CHUNK = 16 * 1024 * 1024;        // 16 MB (halves on server errors)

    // loaded-latency probes (tiny 1 KB requests fired during download & upload)
    static final int LOADED_PROBE_TIMEOUT_MS = 1200;
    static final int LOADED_PROBE_GAP_MS = 150;

    // ---------- network modes ----------
    static final int MODE_OFFLINE = 0;
    static final int MODE_MOBILE = 1;
    static final int MODE_WIFI = 2;
    static final int MODE_ETHERNET = 3;
    static final int MODE_OTHER = 4;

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
    static final int C_ORANGE = 0xFFFB923C;
    static final int C_RED = 0xFFF87171;

    // ---------- UI ----------
    ScrollView scroll;
    LinearLayout heroCard;
    GraphView downGraph, upGraph, pingGraph;
    TextView tvModePill, tvNetTitle, tvTypePill, tvNetSub, tvStatus, tvDate, tvServer;
    TextView tvDownLive, tvUpLive, tvPingLive, tvJitterLive;
    TextView tvDownData, tvUpData;
    TextView tvBBGrade, tvBBLoaded, tvBBNote, tvVerdictMsg;
    LinearLayout chipsRow, verdictBox, lightsRow, resultsBox;
    // signal quality scale and SIM details (connection card), use-case lights and bufferbloat scale (test card)
    LinearLayout signalBox, simBox, simRows;
    TextView tvSignalCap, tvSignalVerdict, tvSimCap, tvSimBadge;
    final ScaleCell[] sigCells = new ScaleCell[5];
    final ScaleCell[] bbCells = new ScaleCell[6];
    final LightCell[] useCells = new LightCell[5];
    View topScrim;
    Button btnStart;
    ProgressBar progress;
    volatile boolean testing = false;

    // ---------- live tethering state (from TetherMonitor on API 36+) ----------
    TetherMonitor tetherMonitor;
    volatile boolean tetherActive = false;
    volatile String tetherDesc = "";
    volatile String cfColo = "";

    /** One active SIM / eSIM subscription with its carrier, role, network and signal. */
    static class SimInfo {
        int slot = -1;
        int subId = -1;
        String carrier = "SIM";
        String displayName = "";
        boolean embedded = false;
        boolean data = false, voice = false;
        String typeName = "-";
        String rsrp = "-";
        int bars = -1;          // 1..5, -1 when unknown
    }

    static class NetInfo {
        int mode = MODE_OFFLINE;
        String operator = "-";
        String simOperator = "-";
        String typeName = "-";
        boolean cellular = false;
        boolean hotspot = false;
        String hotspotDesc = "";
        boolean metered = false;
        String rsrp = "-", rsrq = "-", snr = "-", band = "-", level = "-";
        boolean hasSignal = false;
        String wifiSsid = "", wifiStd = "", wifiBand = "", wifiLink = "", wifiRssi = "";
        final List<SimInfo> sims = new ArrayList<>();
        boolean dualSim = false;

        String modeName() {
            switch (mode) {
                case MODE_MOBILE: return hotspot ? "Hotspot" : "Mobile data";
                case MODE_WIFI: return hotspot ? "Hotspot" : "Wi-Fi";
                case MODE_ETHERNET: return hotspot ? "Hotspot" : "Ethernet";
                case MODE_OTHER: return "Other";
                default: return "Offline";
            }
        }

        boolean weakSignal() {
            if (mode != MODE_MOBILE || "-".equals(rsrp)) return false;
            try {
                return Integer.parseInt(rsrp) <= -105;
            } catch (Throwable t) {
                return false;
            }
        }
    }

    static class PhaseResult {
        double mbps;
        LoadedResult loaded;
    }

    /** One segment of a "worst → best" scale: short band name on top, min–max range below. */
    static class ScaleCell {
        LinearLayout root;
        TextView top, bottom;
    }

    /** One use-case verdict indicator: LED light, use-case label and state word. */
    static class LightCell {
        LinearLayout root;
        LedView led;
        TextView label, state;
    }

    // ---------- use-case verdict indicators ----------
    static final String[] USE_LABELS = {"HD Video", "Browsing", "Social Media", "Calls", "Gaming"};
    static final int LV_POOR = 0, LV_FAIR = 1, LV_SMOOTH = 2, LV_NONE = -1;
    static final String[] USE_STATES = {"Poor", "Fair", "Smooth"};

    // ---------- signal quality bands (index 0 = worst … 4 = best) ----------
    static final String[] SIG_NAMES = {"VERY POOR", "POOR", "FAIR", "GOOD", "EXCELLENT"};
    static final int[] SIG_COLORS = {C_RED, C_ORANGE, C_AMBER, C_CYAN, C_GREEN};
    static final String[] RSRP_RANGES = {"≤ −111", "−110…−101", "−100…−91", "−90…−81", "≥ −80"};
    static final String[] RSSI_RANGES = {"≤ −81", "−80…−71", "−70…−61", "−60…−51", "≥ −50"};

    // ---------- bufferbloat grade bands: added latency under load, in ms ----------
    static final String[] BB_GRADES = {"A", "B", "C", "D", "E", "F"};
    static final String[] BB_RANGES = {"<30", "30–59", "60–99", "100–199", "200–399", "≥400"};

    /** RSRP (dBm) → quality index: 0 very poor … 4 excellent. */
    static int rsrpQuality(int rsrp) {
        if (rsrp >= -80) return 4;
        if (rsrp >= -90) return 3;
        if (rsrp >= -100) return 2;
        if (rsrp >= -110) return 1;
        return 0;
    }

    /** Wi‑Fi RSSI (dBm) → quality index: 0 very poor … 4 excellent. */
    static int rssiQuality(int rssi) {
        if (rssi >= -50) return 4;
        if (rssi >= -60) return 3;
        if (rssi >= -70) return 2;
        if (rssi >= -80) return 1;
        return 0;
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

        // Accurate hotspot / USB / Bluetooth tethering detection needs Android 16's
        // public TetheringManager API. Isolated in TetherMonitor so older phones are unaffected.
        if (Build.VERSION.SDK_INT >= 36) {
            try {
                tetherMonitor = new TetherMonitor(this, new TetherMonitor.Listener() {
                    @Override
                    public void onTetheringChanged(boolean active, String description) {
                        tetherActive = active;
                        tetherDesc = description == null ? "" : description;
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                refreshNetworkAsync();
                            }
                        });
                    }
                });
            } catch (Throwable ignored) {}
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshNetworkAsync();
    }

    @Override
    protected void onDestroy() {
        if (tetherMonitor != null) tetherMonitor.stop();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshNetworkAsync();
    }

    // =====================================================================
    // UI helpers
    // =====================================================================
    private int dp(float v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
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

    private GradientDrawable tintedBox(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(withAlpha(color, 0x1F));
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(dp(1), withAlpha(color, 0x55));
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

    /** Small circular colour dot used in section headers. */
    private View dotView(int color, int sizeDp) {
        View v = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        v.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        lp.rightMargin = dp(7);
        v.setLayoutParams(lp);
        return v;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(13), dp(16), dp(13));
        c.setBackground(glass(C_CARD, 24f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        c.setLayoutParams(lp);
        return c;
    }

    private TextView sectionLabel(String s, int color) {
        TextView t = text(s, 10.5f, color, true);
        t.setLetterSpacing(0.16f);
        return t;
    }

    private RippleDrawable startButtonBg() {
        GradientDrawable normal = gradient(C_GREEN, C_CYAN, 27f);
        return new RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), normal, null);
    }

    /** Styled rounded badge. */
    private void styleBadge(TextView tv, String label, int color, float sp, int padH, int padV) {
        tv.setText(label);
        tv.setTextColor(color == C_MUTED ? C_SOFT : color);
        tv.setTextSize(sp);
        GradientDrawable g = round(withAlpha(color, 0x26), 50f);
        g.setStroke(dp(1), withAlpha(color, 0x66));
        tv.setBackground(g);
        tv.setPadding(dp(padH), dp(padV), dp(padH), dp(padV));
    }

    private void stylePill(TextView tv, String label, int color, float sp) {
        styleBadge(tv, label, color, sp, 10, 4);
    }

    /** Builds one segment of a quality scale (name + range). */
    private ScaleCell makeScaleCell(String top, String bottom, float topSp, float bottomSp) {
        ScaleCell c = new ScaleCell();
        c.root = new LinearLayout(this);
        c.root.setOrientation(LinearLayout.VERTICAL);
        c.root.setGravity(Gravity.CENTER_HORIZONTAL);
        c.root.setPadding(dp(2), dp(5), dp(2), dp(5));

        c.top = text(top, topSp, C_MUTED, true);
        c.top.setGravity(Gravity.CENTER);
        c.top.setLetterSpacing(0.02f);
        c.top.setSingleLine(true);
        c.root.addView(c.top);

        c.bottom = text(bottom, bottomSp, C_DIM, false);
        c.bottom.setGravity(Gravity.CENTER);
        c.bottom.setSingleLine(true);
        c.root.addView(c.bottom);
        return c;
    }

    /** Selected segment: tinted in its band colour with a matching outline. Others stay dim. */
    private void styleScaleCell(ScaleCell c, boolean selected, int color) {
        if (selected) {
            GradientDrawable g = round(withAlpha(color, 0x33), 10f);
            g.setStroke(dp(1.5f), withAlpha(color, 0xCC));
            c.root.setBackground(g);
            c.top.setTextColor(color);
            c.bottom.setTextColor(C_TEXT);
        } else {
            c.root.setBackground(round(0x0FFFFFFF, 10f));
            c.top.setTextColor(C_MUTED);
            c.bottom.setTextColor(C_DIM);
        }
    }

    /** Shows the 5-band signal quality scale with the current reading highlighted. */
    private void showSignalScale(String caption, int quality, String[] ranges) {
        signalBox.setVisibility(View.VISIBLE);
        tvSignalCap.setText(caption);
        for (int i = 0; i < sigCells.length; i++) {
            sigCells[i].top.setText(SIG_NAMES[i]);
            sigCells[i].bottom.setText(ranges[i]);
            styleScaleCell(sigCells[i], i == quality, SIG_COLORS[i]);
        }
        if (quality >= 0 && quality < SIG_NAMES.length) {
            tvSignalVerdict.setText(SIG_NAMES[quality]);
            tvSignalVerdict.setTextColor(SIG_COLORS[quality]);
        } else {
            tvSignalVerdict.setText("");
        }
    }

    private void hideSignalScale() {
        if (signalBox != null) signalBox.setVisibility(View.GONE);
    }

    /** Highlights one bufferbloat grade on the A–F scale; empty grade clears the highlight. */
    private void showBufferGrade(String grade) {
        int idx = -1;
        if (grade != null && grade.length() == 1) idx = "ABCDEF".indexOf(grade.charAt(0));
        for (int i = 0; i < bbCells.length; i++) {
            boolean on = i == idx;
            styleScaleCell(bbCells[i], on, on ? gradeColor(grade) : C_MUTED);
        }
    }

    /** Colour for a use-case indicator level (smooth green, fair amber, poor red). */
    private static int levelColor(int level) {
        if (level == LV_SMOOTH) return C_GREEN;
        if (level == LV_FAIR) return C_AMBER;
        return C_RED;
    }

    /** Styles one use-case indicator; LV_NONE shows the unlit socket. */
    private void styleLightCell(LightCell c, int level) {
        if (level == LV_NONE || level < LV_POOR) {
            c.led.setLight(C_MUTED, false);
            c.root.setBackground(round(0x0FFFFFFF, 12f));
            c.label.setTextColor(C_MUTED);
            c.state.setText("—");
            c.state.setTextColor(C_DIM);
            return;
        }
        int color = levelColor(level);
        c.led.setLight(color, true);
        GradientDrawable g = round(withAlpha(color, 0x24), 12f);
        g.setStroke(dp(1.2f), withAlpha(color, 0x99));
        c.root.setBackground(g);
        c.label.setTextColor(color);
        c.state.setText(USE_STATES[Math.max(0, Math.min(2, level))]);
        c.state.setTextColor(C_SOFT);
    }

    /** All lights off (idle / before a test / while testing). */
    private void resetUseCaseLights() {
        tvVerdictMsg.setVisibility(View.GONE);
        lightsRow.setVisibility(View.VISIBLE);
        for (int i = 0; i < useCells.length; i++) styleLightCell(useCells[i], LV_NONE);
    }

    /** Lights up the five use-case indicators from computed levels. */
    private void showUseCaseLevels(int[] levels) {
        tvVerdictMsg.setVisibility(View.GONE);
        lightsRow.setVisibility(View.VISIBLE);
        for (int i = 0; i < useCells.length; i++) {
            styleLightCell(useCells[i], i < levels.length ? levels[i] : LV_NONE);
        }
    }

    // =====================================================================
    // Layout
    // =====================================================================
    private void buildUi() {
        scroll = new ScrollView(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{C_BG_TOP, C_BG_BOTTOM});
        scroll.setBackground(bg);
        scroll.setClipToPadding(false);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(22), dp(16), dp(10));

        // ---------- header: title + active mode pill ----------
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = dp(12);
        header.setLayoutParams(hlp);

        TextView title = text("LYL SpeedTest", 24f, C_TEXT, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(tlp);
        header.addView(title);

        tvModePill = text("CHECKING", 10.5f, C_MUTED, true);
        tvModePill.setLetterSpacing(0.08f);
        styleBadge(tvModePill, "CHECKING", C_MUTED, 10.5f, 11, 5);
        header.addView(tvModePill);
        root.addView(header);

        // ---------- connection card ----------
        LinearLayout netCard = card();
        netCard.addView(sectionLabel("CONNECTION", C_CYAN));

        LinearLayout netRow = new LinearLayout(this);
        netRow.setOrientation(LinearLayout.HORIZONTAL);
        netRow.setGravity(Gravity.CENTER_VERTICAL);
        netRow.setPadding(0, dp(6), 0, 0);

        tvNetTitle = text("Reading network…", 17.5f, C_TEXT, true);
        LinearLayout.LayoutParams ntlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tvNetTitle.setLayoutParams(ntlp);
        netRow.addView(tvNetTitle);

        tvTypePill = text("—", 11f, C_GREEN, true);
        tvTypePill.setLetterSpacing(0.04f);
        stylePill(tvTypePill, "—", C_GREEN, 11f);
        netRow.addView(tvTypePill);
        netCard.addView(netRow);

        chipsRow = new LinearLayout(this);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(8);
        chipsRow.setLayoutParams(clp);
        netCard.addView(chipsRow);

        // signal quality scale: very poor → excellent, with dBm ranges and the current band lit
        signalBox = new LinearLayout(this);
        signalBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp.topMargin = dp(10);
        signalBox.setLayoutParams(sblp);

        LinearLayout sigHead = new LinearLayout(this);
        sigHead.setOrientation(LinearLayout.HORIZONTAL);
        sigHead.setGravity(Gravity.CENTER_VERTICAL);
        tvSignalCap = text("SIGNAL STRENGTH", 8.8f, C_DIM, true);
        tvSignalCap.setLetterSpacing(0.10f);
        tvSignalCap.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sigHead.addView(tvSignalCap);
        tvSignalVerdict = text("", 9.2f, C_MUTED, true);
        tvSignalVerdict.setLetterSpacing(0.06f);
        sigHead.addView(tvSignalVerdict);
        signalBox.addView(sigHead);

        LinearLayout sigRow = new LinearLayout(this);
        sigRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srlp.topMargin = dp(5);
        sigRow.setLayoutParams(srlp);
        for (int i = 0; i < sigCells.length; i++) {
            ScaleCell c = makeScaleCell("", "", 7.6f, 8.8f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(4);
            c.root.setLayoutParams(lp);
            sigCells[i] = c;
            sigRow.addView(c.root);
        }
        signalBox.addView(sigRow);
        signalBox.setVisibility(View.GONE);
        netCard.addView(signalBox);

        tvNetSub = text(" ", 11.5f, C_MUTED, false);
        tvNetSub.setPadding(0, dp(6), 0, 0);
        netCard.addView(tvNetSub);

        // SIM details: shown whenever one or more SIMs / eSIMs are active, with a DUAL SIM badge for 2+
        simBox = new LinearLayout(this);
        simBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams simLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        simLp.topMargin = dp(10);
        simBox.setLayoutParams(simLp);
        simBox.setVisibility(View.GONE);

        LinearLayout simHead = new LinearLayout(this);
        simHead.setOrientation(LinearLayout.HORIZONTAL);
        simHead.setGravity(Gravity.CENTER_VERTICAL);
        tvSimCap = text("SIM CARDS", 9.2f, C_DIM, true);
        tvSimCap.setLetterSpacing(0.10f);
        tvSimCap.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        simHead.addView(tvSimCap);
        tvSimBadge = text("", 9.2f, C_MUTED, true);
        tvSimBadge.setLetterSpacing(0.06f);
        simHead.addView(tvSimBadge);
        simBox.addView(simHead);

        simRows = new LinearLayout(this);
        simRows.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = dp(6);
        simRows.setLayoutParams(srLp);
        simBox.addView(simRows);
        netCard.addView(simBox);

        root.addView(netCard);

        // ---------- test card: status + date, download/upload/ping graphs, results ----------
        LinearLayout hero = new LinearLayout(this);
        heroCard = hero;
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(14), dp(12), dp(14), dp(14));
        GradientDrawable heroBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF141F38, 0xFF0F182B});
        heroBg.setCornerRadius(dp(28));
        heroBg.setStroke(dp(1), 0x26FFFFFF);
        hero.setBackground(heroBg);
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heroLp.bottomMargin = 0;
        hero.setLayoutParams(heroLp);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trlp.bottomMargin = dp(2);
        topRow.setLayoutParams(trlp);

        tvStatus = text("Tap START TEST", 12.5f, C_MUTED, false);
        tvStatus.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        topRow.addView(tvStatus);

        tvDate = text("Not tested yet", 11.5f, C_DIM, false);
        tvDate.setGravity(Gravity.END);
        topRow.addView(tvDate);
        hero.addView(topRow);

        // download graph (top)
        LinearLayout downHead = new LinearLayout(this);
        downHead.setOrientation(LinearLayout.HORIZONTAL);
        downHead.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams dhlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dhlp.topMargin = dp(12);
        downHead.setLayoutParams(dhlp);
        downHead.addView(dotView(C_GREEN, 8));
        TextView downLabel = text("DOWNLOAD", 11f, C_GREEN, true);
        downLabel.setLetterSpacing(0.14f);
        downLabel.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        downHead.addView(downLabel);
        tvDownLive = text("—", 14f, C_SOFT, true);
        tvDownLive.setGravity(Gravity.END);
        downHead.addView(tvDownLive);
        hero.addView(downHead);

        downGraph = new GraphView(this);
        downGraph.setPlaceholder("Download throughput appears here");
        LinearLayout.LayoutParams dglp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(132));
        dglp.topMargin = dp(4);
        downGraph.setLayoutParams(dglp);
        hero.addView(downGraph);

        // upload graph (bottom)
        LinearLayout upHead = new LinearLayout(this);
        upHead.setOrientation(LinearLayout.HORIZONTAL);
        upHead.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams uhlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        uhlp.topMargin = dp(14);
        upHead.setLayoutParams(uhlp);
        upHead.addView(dotView(C_PURPLE, 8));
        TextView upLabel = text("UPLOAD", 11f, C_PURPLE, true);
        upLabel.setLetterSpacing(0.14f);
        upLabel.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        upHead.addView(upLabel);
        tvUpLive = text("—", 14f, C_SOFT, true);
        tvUpLive.setGravity(Gravity.END);
        upHead.addView(tvUpLive);
        hero.addView(upHead);

        upGraph = new GraphView(this);
        upGraph.setPlaceholder("Upload throughput appears here");
        LinearLayout.LayoutParams uglp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(132));
        uglp.topMargin = dp(4);
        upGraph.setLayoutParams(uglp);
        hero.addView(upGraph);

        // ping + jitter graph (below upload)
        LinearLayout pingHead = new LinearLayout(this);
        pingHead.setOrientation(LinearLayout.HORIZONTAL);
        pingHead.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams phlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        phlp.topMargin = dp(14);
        pingHead.setLayoutParams(phlp);
        pingHead.addView(dotView(C_BLUE, 8));
        TextView pingLabel = text("PING & JITTER", 11f, C_BLUE, true);
        pingLabel.setLetterSpacing(0.14f);
        pingLabel.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pingHead.addView(pingLabel);
        tvPingLive = text("—", 14f, C_BLUE, true);
        pingHead.addView(tvPingLive);
        pingHead.addView(text("  ·  ", 14f, C_DIM, true));
        tvJitterLive = text("—", 14f, C_AMBER, true);
        pingHead.addView(tvJitterLive);
        hero.addView(pingHead);

        pingGraph = new GraphView(this);
        pingGraph.setPlaceholder("Ping and jitter appear here");
        pingGraph.setUnit("ms");
        LinearLayout.LayoutParams pglp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(132));
        pglp.topMargin = dp(4);
        pingGraph.setLayoutParams(pglp);
        hero.addView(pingGraph);

        // ---------- results (inside the test card, below the graphs; shown after a test) ----------
        resultsBox = new LinearLayout(this);
        resultsBox.setOrientation(LinearLayout.VERTICAL);
        resultsBox.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        resultsBox.setVisibility(View.GONE);

        // verdict box: use-case indicator lights (HD Video, Browsing, Social Media, Calls, Gaming)
        verdictBox = new LinearLayout(this);
        verdictBox.setOrientation(LinearLayout.VERTICAL);
        verdictBox.setPadding(dp(11), dp(11), dp(11), dp(11));
        verdictBox.setBackground(glass(C_TILE, 18f));
        LinearLayout.LayoutParams vblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vblp.topMargin = dp(16);
        verdictBox.setLayoutParams(vblp);

        LinearLayout vHead = new LinearLayout(this);
        vHead.setOrientation(LinearLayout.HORIZONTAL);
        vHead.setGravity(Gravity.CENTER_VERTICAL);
        vHead.setPadding(dp(2), 0, dp(2), 0);
        vHead.addView(dotView(C_CYAN, 6));
        TextView vCap = text("CONNECTION VERDICT", 10.5f, C_CYAN, true);
        vCap.setLetterSpacing(0.12f);
        vCap.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        vHead.addView(vCap);
        verdictBox.addView(vHead);

        // failure message, hidden unless a test cannot complete
        tvVerdictMsg = text("", 11.5f, C_RED, false);
        tvVerdictMsg.setGravity(Gravity.CENTER);
        tvVerdictMsg.setVisibility(View.GONE);
        LinearLayout.LayoutParams vmlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vmlp.topMargin = dp(8);
        tvVerdictMsg.setLayoutParams(vmlp);
        verdictBox.addView(tvVerdictMsg);

        lightsRow = new LinearLayout(this);
        lightsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lrlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lrlp.topMargin = dp(8);
        lightsRow.setLayoutParams(lrlp);
        for (int i = 0; i < useCells.length; i++) {
            LightCell c = new LightCell();
            c.root = new LinearLayout(this);
            c.root.setOrientation(LinearLayout.VERTICAL);
            c.root.setGravity(Gravity.CENTER_HORIZONTAL);
            c.root.setPadding(dp(1), dp(8), dp(1), dp(7));

            c.led = new LedView(this);
            c.led.setLayoutParams(new LinearLayout.LayoutParams(dp(28), dp(28)));
            c.root.addView(c.led);

            c.label = text(USE_LABELS[i], 8.8f, C_MUTED, true);
            c.label.setGravity(Gravity.CENTER);
            c.label.setLetterSpacing(0.02f);
            c.label.setLines(2);
            LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lblLp.topMargin = dp(3);
            c.label.setLayoutParams(lblLp);
            c.root.addView(c.label);

            c.state = text("—", 8.4f, C_DIM, true);
            c.state.setGravity(Gravity.CENTER);
            c.state.setSingleLine(true);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(2);
            c.state.setLayoutParams(slp);
            c.root.addView(c.state);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(4);
            c.root.setLayoutParams(lp);
            useCells[i] = c;
            lightsRow.addView(c.root);
        }
        verdictBox.addView(lightsRow);
        resultsBox.addView(verdictBox);

        // bufferbloat box
        LinearLayout bbBox = new LinearLayout(this);
        bbBox.setOrientation(LinearLayout.VERTICAL);
        bbBox.setPadding(dp(13), dp(11), dp(13), dp(11));
        bbBox.setBackground(glass(C_TILE, 18f));
        LinearLayout.LayoutParams bblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bblp.topMargin = dp(10);
        bbBox.setLayoutParams(bblp);

        LinearLayout bbHead = new LinearLayout(this);
        bbHead.setOrientation(LinearLayout.HORIZONTAL);
        bbHead.setGravity(Gravity.CENTER_VERTICAL);
        bbHead.addView(dotView(C_AMBER, 6));
        TextView bbCap = text("BUFFERBLOAT", 10.5f, C_AMBER, true);
        bbCap.setLetterSpacing(0.12f);
        bbCap.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bbHead.addView(bbCap);
        tvBBGrade = text("—", 10.5f, C_SOFT, true);
        styleBadge(tvBBGrade, "NOT GRADED", C_MUTED, 10.5f, 9, 3);
        bbHead.addView(tvBBGrade);
        bbBox.addView(bbHead);

        tvBBLoaded = text("Loaded latency   ↓ —   ↑ —", 11.8f, C_SOFT, false);
        LinearLayout.LayoutParams bllp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bllp.topMargin = dp(7);
        tvBBLoaded.setLayoutParams(bllp);
        bbBox.addView(tvBBLoaded);

        tvBBNote = text("Measured during download and upload.", 11.3f, C_MUTED, false);
        LinearLayout.LayoutParams bnlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bnlp.topMargin = dp(3);
        tvBBNote.setLayoutParams(bnlp);
        bbBox.addView(tvBBNote);

        // grade scale: A (best) → F (worst) with the added-latency range of each grade
        LinearLayout bbScaleHead = new LinearLayout(this);
        bbScaleHead.setOrientation(LinearLayout.HORIZONTAL);
        bbScaleHead.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams bshlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bshlp.topMargin = dp(10);
        bbScaleHead.setLayoutParams(bshlp);
        TextView bbRangeCap = text("ADDED LATENCY UNDER LOAD", 8.8f, C_DIM, true);
        bbRangeCap.setLetterSpacing(0.10f);
        bbRangeCap.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bbScaleHead.addView(bbRangeCap);
        TextView bbUnit = text("ms", 8.8f, C_DIM, false);
        bbScaleHead.addView(bbUnit);
        bbBox.addView(bbScaleHead);

        LinearLayout bbRow = new LinearLayout(this);
        bbRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bbrlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bbrlp.topMargin = dp(5);
        bbRow.setLayoutParams(bbrlp);
        for (int i = 0; i < bbCells.length; i++) {
            ScaleCell c = makeScaleCell(BB_GRADES[i], BB_RANGES[i], 14f, 8.4f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(4);
            c.root.setLayoutParams(lp);
            bbCells[i] = c;
            bbRow.addView(c.root);
        }
        bbBox.addView(bbRow);

        LinearLayout bbFoot = new LinearLayout(this);
        bbFoot.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bflp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bflp.topMargin = dp(4);
        bbFoot.setLayoutParams(bflp);
        TextView bbBest = text("BEST · low lag", 8.6f, 0xB334D399, true);
        bbBest.setLetterSpacing(0.05f);
        bbBest.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bbFoot.addView(bbBest);
        TextView bbWorst = text("WORST · high lag", 8.6f, 0xB3F87171, true);
        bbWorst.setLetterSpacing(0.05f);
        bbWorst.setGravity(Gravity.END);
        bbFoot.addView(bbWorst);
        bbBox.addView(bbFoot);
        resultsBox.addView(bbBox);

        // data used box
        LinearLayout dataBox = new LinearLayout(this);
        dataBox.setOrientation(LinearLayout.VERTICAL);
        dataBox.setPadding(dp(13), dp(11), dp(13), dp(11));
        dataBox.setBackground(glass(C_TILE, 18f));
        LinearLayout.LayoutParams dblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dblp.topMargin = dp(10);
        dataBox.setLayoutParams(dblp);

        LinearLayout dataHead = new LinearLayout(this);
        dataHead.setOrientation(LinearLayout.HORIZONTAL);
        dataHead.setGravity(Gravity.CENTER_VERTICAL);
        dataHead.addView(dotView(C_GREEN, 6));
        TextView dataCap = text("DATA USED", 10.5f, C_GREEN, true);
        dataCap.setLetterSpacing(0.12f);
        dataCap.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dataHead.addView(dataCap);
        TextView dataNote = text("this test", 9.8f, C_DIM, false);
        dataHead.addView(dataNote);
        dataBox.addView(dataHead);

        LinearLayout dataRow = new LinearLayout(this);
        dataRow.setOrientation(LinearLayout.HORIZONTAL);
        dataRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams drlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        drlp.topMargin = dp(8);
        dataRow.setLayoutParams(drlp);

        // download half
        LinearLayout dHalf = new LinearLayout(this);
        dHalf.setOrientation(LinearLayout.HORIZONTAL);
        dHalf.setGravity(Gravity.CENTER_VERTICAL);
        dHalf.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dHalf.addView(text("↓", 16f, C_GREEN, true));
        tvDownData = text("—", 15.5f, C_TEXT, true);
        LinearLayout.LayoutParams dvlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dvlp.leftMargin = dp(7);
        tvDownData.setLayoutParams(dvlp);
        dHalf.addView(tvDownData);
        dataRow.addView(dHalf);

        // upload half
        LinearLayout uHalf = new LinearLayout(this);
        uHalf.setOrientation(LinearLayout.HORIZONTAL);
        uHalf.setGravity(Gravity.CENTER_VERTICAL);
        uHalf.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        uHalf.addView(text("↑", 16f, C_PURPLE, true));
        tvUpData = text("—", 15.5f, C_TEXT, true);
        LinearLayout.LayoutParams uvlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        uvlp.leftMargin = dp(7);
        tvUpData.setLayoutParams(uvlp);
        uHalf.addView(tvUpData);
        dataRow.addView(uHalf);

        dataBox.addView(dataRow);
        resultsBox.addView(dataBox);

        tvServer = text("Server   speed.cloudflare.com", 11.3f, C_DIM, false);
        tvServer.setPadding(0, dp(10), 0, 0);
        resultsBox.addView(tvServer);

        hero.addView(resultsBox);
        resetUseCaseLights();

        // ---------- start button + progress (between the connection card and the test/result card) ----------
        btnStart = new Button(this);
        btnStart.setText("START TEST");
        btnStart.setAllCaps(false);
        btnStart.setTextSize(16.5f);
        btnStart.setTextColor(0xFF04170F);
        btnStart.setTypeface(Typeface.DEFAULT_BOLD);
        btnStart.setBackground(startButtonBg());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        blp.bottomMargin = dp(12);
        btnStart.setLayoutParams(blp);
        btnStart.setStateListAnimator(null);
        btnStart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (testing) return;
                v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                startTest();
            }
        });
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(C_GREEN));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        plp.bottomMargin = dp(6);
        progress.setLayoutParams(plp);
        progress.setVisibility(View.GONE);

        root.addView(progress);
        root.addView(btnStart);
        root.addView(hero);

        scroll.addView(root);

        // Scroll area with a top fade over it, so nothing collides with the status bar.
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(C_BG_TOP);
        frame.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        topScrim = new View(this);
        topScrim.setClickable(false);
        topScrim.setFocusable(false);
        GradientDrawable scrimBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{C_BG_TOP, C_BG_TOP, 0x000B1226});
        topScrim.setBackground(scrimBg);
        frame.addView(topScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46), Gravity.TOP));

        scroll.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                v.setPadding(0, bars.top, 0, bars.bottom + dp(6));
                ViewGroup.LayoutParams lp = topScrim.getLayoutParams();
                int h = bars.top + dp(16);
                if (lp.height != h) {
                    lp.height = h;
                    topScrim.setLayoutParams(lp);
                }
                return WindowInsets.CONSUMED;
            }
        });
        setContentView(frame);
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
            if (caps != null) {
                ni.metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                    ni.mode = MODE_MOBILE;
                    ni.cellular = true;
                } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    ni.mode = MODE_WIFI;
                } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                        || caps.hasTransport(NetworkCapabilities.TRANSPORT_USB)) {
                    ni.mode = MODE_ETHERNET;
                } else {
                    ni.mode = MODE_OTHER;
                    ni.typeName = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ? "VPN" : "OTHER";
                }
            }
        } catch (Throwable ignored) {}

        ni.hotspot = tetherActive;
        ni.hotspotDesc = tetherDesc;

        collectSims(ni);

        if (ni.mode == MODE_WIFI) {
            collectWifi(ni);
            ni.typeName = ni.wifiStd.isEmpty() ? "WI-FI" : ni.wifiStd.toUpperCase(Locale.US);
            return ni;
        }
        if (ni.mode == MODE_ETHERNET) {
            ni.typeName = "ETHERNET";
            return ni;
        }
        if (ni.mode != MODE_MOBILE) return ni;

        // ---- cellular (mobile data / hotspot upstream) ----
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

    /** Reads every active SIM / eSIM subscription: carrier, slot, data/voice role, network and signal. */
    private void collectSims(NetInfo ni) {
        try {
            SubscriptionManager sm = (SubscriptionManager) getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE);
            TelephonyManager tm = (TelephonyManager) getSystemService(Context.TELEPHONY_SERVICE);
            if (sm == null) return;
            List<SubscriptionInfo> subs = sm.getActiveSubscriptionInfoList();
            if (subs == null || subs.isEmpty()) return;

            int dataSub = SubscriptionManager.getDefaultDataSubscriptionId();
            int voiceSub = SubscriptionManager.getDefaultVoiceSubscriptionId();
            for (SubscriptionInfo s : subs) {
                SimInfo si = new SimInfo();
                try { si.subId = s.getSubscriptionId(); } catch (Throwable ignored) {}
                try { si.slot = s.getSimSlotIndex(); } catch (Throwable ignored) {}
                try { si.embedded = s.isEmbedded(); } catch (Throwable ignored) {}
                String carrier = "";
                try {
                    CharSequence cn = s.getCarrierName();
                    if (cn != null) carrier = cn.toString().trim();
                } catch (Throwable ignored) {}
                if (carrier.isEmpty()) {
                    try {
                        CharSequence dn = s.getDisplayName();
                        if (dn != null) carrier = dn.toString().trim();
                    } catch (Throwable ignored) {}
                }
                try {
                    CharSequence dn = s.getDisplayName();
                    if (dn != null) si.displayName = dn.toString().trim();
                } catch (Throwable ignored) {}
                si.carrier = carrier.isEmpty() ? "SIM" : carrier;
                si.data = si.subId == dataSub;
                si.voice = si.subId == voiceSub;

                if (tm != null) {
                    try {
                        TelephonyManager stm = tm.createForSubscriptionId(si.subId);
                        int type = stm.getDataNetworkType();
                        if (type == TelephonyManager.NETWORK_TYPE_UNKNOWN) {
                            try { type = stm.getNetworkType(); } catch (Throwable ignored) {}
                        }
                        si.typeName = typeName(type);
                        applySimSignal(si, stm.getSignalStrength());
                    } catch (Throwable ignored) {}
                }
                ni.sims.add(si);
            }
            Collections.sort(ni.sims, new Comparator<SimInfo>() {
                @Override
                public int compare(SimInfo a, SimInfo b) {
                    int sa = a.slot < 0 ? 99 : a.slot;
                    int sb = b.slot < 0 ? 99 : b.slot;
                    return Integer.compare(sa, sb);
                }
            });
            ni.dualSim = ni.sims.size() > 1;
        } catch (Throwable ignored) {}
    }

    private static void applySimSignal(SimInfo si, SignalStrength ss) {
        if (ss == null) return;
        try {
            for (CellSignalStrength c : ss.getCellSignalStrengths()) {
                if (c instanceof CellSignalStrengthLte) {
                    CellSignalStrengthLte s = (CellSignalStrengthLte) c;
                    if (validRsrp(s.getRsrp())) si.rsrp = String.valueOf(s.getRsrp());
                    int lv = s.getLevel();
                    if (lv >= 0 && lv <= 4) si.bars = lv + 1;
                    break;
                }
                if (c instanceof CellSignalStrengthNr) {
                    CellSignalStrengthNr s = (CellSignalStrengthNr) c;
                    if (validRsrp(s.getSsRsrp())) si.rsrp = String.valueOf(s.getSsRsrp());
                    int lv = s.getLevel();
                    if (lv >= 0 && lv <= 4) si.bars = lv + 1;
                    break;
                }
            }
        } catch (Throwable ignored) {}
    }

    @SuppressWarnings("deprecation")
    private void collectWifi(NetInfo ni) {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return;
            WifiInfo wi = wm.getConnectionInfo();
            if (wi == null) return;

            String ssid = wi.getSSID();
            if (ssid != null) {
                ssid = ssid.trim();
                if (ssid.length() >= 2 && ssid.startsWith("\"") && ssid.endsWith("\"")) {
                    ssid = ssid.substring(1, ssid.length() - 1);
                }
                if (!ssid.isEmpty() && !ssid.equals("<unknown ssid>") && !ssid.equals("0x")) {
                    ni.wifiSsid = ssid;
                }
            }

            int rssi = wi.getRssi();
            if (rssi > -120 && rssi < 0) ni.wifiRssi = String.valueOf(rssi);

            int freq = wi.getFrequency();
            if (freq >= 2400 && freq < 2500) ni.wifiBand = "2.4 GHz";
            else if (freq >= 4900 && freq < 5900) ni.wifiBand = "5 GHz";
            else if (freq >= 5925 && freq <= 7125) ni.wifiBand = "6 GHz";

            int link = wi.getLinkSpeed();
            if (link > 0) ni.wifiLink = String.valueOf(link);

            switch (wi.getWifiStandard()) {
                case ScanResult.WIFI_STANDARD_11N: ni.wifiStd = "Wi-Fi 4"; break;
                case ScanResult.WIFI_STANDARD_11AC: ni.wifiStd = "Wi-Fi 5"; break;
                case ScanResult.WIFI_STANDARD_11AX: ni.wifiStd = "Wi-Fi 6"; break;
                case ScanResult.WIFI_STANDARD_11BE: ni.wifiStd = "Wi-Fi 7"; break;
                default: ni.wifiStd = "Wi-Fi"; break;
            }
        } catch (Throwable ignored) {}
    }

    private void applyLte(NetInfo ni, int rsrp, int rsrq, int snr, int level) {
        boolean any = false;
        if (validRsrp(rsrp)) { ni.rsrp = String.valueOf(rsrp); any = true; }
        if (validRsrq(rsrq)) { ni.rsrq = String.valueOf(rsrq); any = true; }
        if (validSnr(snr)) { ni.snr = String.valueOf(snr); any = true; }
        if (level >= 0 && level <= 4) { ni.level = (level + 1) + "/4"; any = true; }
        ni.hasSignal = any;
    }

    private void applyNr(NetInfo ni, int rsrp, int rsrq, int sinr, int level) {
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
        TextView t = text(label, 11f, C_SOFT, true);
        GradientDrawable g = round(C_CHIP, 50f);
        g.setStroke(dp(1), 0x14FFFFFF);
        t.setBackground(g);
        t.setPadding(dp(9), dp(4), dp(9), dp(4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(7);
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
        // ---- header mode pill ----
        int modeColor;
        switch (ni.mode) {
            case MODE_MOBILE: modeColor = ni.hotspot ? C_AMBER : C_GREEN; break;
            case MODE_WIFI: modeColor = ni.hotspot ? C_AMBER : C_CYAN; break;
            case MODE_ETHERNET: modeColor = ni.hotspot ? C_AMBER : C_PURPLE; break;
            case MODE_OTHER: modeColor = C_PURPLE; break;
            default: modeColor = C_MUTED; break;
        }
        String modeLabel = ni.modeName().toUpperCase(Locale.US);
        if (ni.mode == MODE_OTHER && !"OTHER".equals(ni.typeName)) modeLabel = ni.typeName;
        styleBadge(tvModePill, modeLabel, modeColor, 10.5f, 11, 5);

        chipsRow.removeAllViews();
        hideSignalScale();
        String sub;

        if (ni.mode == MODE_MOBILE) {
            tvNetTitle.setText(ni.operator);
            stylePill(tvTypePill, ni.typeName, C_GREEN, 11f);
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
            if (ni.hasSignal && !"-".equals(ni.rsrp)) {
                try {
                    int rsrp = Integer.parseInt(ni.rsrp);
                    showSignalScale("SIGNAL STRENGTH · RSRP dBm", rsrpQuality(rsrp), RSRP_RANGES);
                } catch (Throwable ignored) {}
            }
            StringBuilder sb = new StringBuilder();
            if (ni.hotspot && !ni.hotspotDesc.isEmpty()) {
                sb.append(ni.hotspotDesc).append(" on  ·  ");
                if (!"-".equals(ni.band)) sb.append("Band ").append(ni.band).append("  ·  ");
                sb.append("SIM ").append(ni.simOperator);
            } else {
                if (!"-".equals(ni.band)) sb.append("Band ").append(ni.band).append("  ·  ");
                if (!"-".equals(ni.level)) sb.append(ni.level).append(" bars  ·  ");
                sb.append("SIM ").append(ni.simOperator);
            }
            sub = sb.toString();
        } else if (ni.mode == MODE_WIFI) {
            tvNetTitle.setText(ni.wifiSsid.isEmpty() ? "Wi-Fi network" : ni.wifiSsid);
            stylePill(tvTypePill, ni.wifiStd.isEmpty() ? "WI-FI" : ni.wifiStd.toUpperCase(Locale.US), C_CYAN, 11f);
            int count = 0;
            if (!ni.wifiRssi.isEmpty()) { chipsRow.addView(chip(ni.wifiRssi + " dBm")); count++; }
            if (!ni.wifiBand.isEmpty() && count < 3) { chipsRow.addView(chip(ni.wifiBand)); count++; }
            if (!ni.wifiLink.isEmpty() && count < 3) { chipsRow.addView(chip("Link " + ni.wifiLink + " Mbps")); count++; }
            if (count == 0) chipsRow.addView(chip("Wi-Fi connected"));
            if (!ni.wifiRssi.isEmpty()) {
                try {
                    int rssi = Integer.parseInt(ni.wifiRssi);
                    showSignalScale("SIGNAL STRENGTH · RSSI dBm", rssiQuality(rssi), RSSI_RANGES);
                } catch (Throwable ignored) {}
            }
            StringBuilder sb = new StringBuilder();
            if (ni.hotspot && !ni.hotspotDesc.isEmpty()) sb.append(ni.hotspotDesc).append(" on  ·  ");
            sb.append("Testing over Wi-Fi");
            if (ni.metered) sb.append("  ·  metered");
            sub = sb.toString();
        } else if (ni.mode == MODE_ETHERNET) {
            tvNetTitle.setText("Ethernet");
            stylePill(tvTypePill, "ETHERNET", C_PURPLE, 11f);
            chipsRow.addView(chip("Wired network"));
            sub = (ni.hotspot && !ni.hotspotDesc.isEmpty() ? ni.hotspotDesc + " on  ·  " : "") + "Testing over wired connection";
        } else if (ni.mode == MODE_OTHER) {
            boolean vpn = "VPN".equals(ni.typeName);
            tvNetTitle.setText(vpn ? "VPN" : "Connected");
            stylePill(tvTypePill, ni.typeName, C_PURPLE, 11f);
            chipsRow.addView(chip(vpn ? "Active network is VPN" : "Active network"));
            sub = "Testing over " + (vpn ? "VPN" : "active network");
        } else {
            tvNetTitle.setText("No connection");
            stylePill(tvTypePill, "OFFLINE", C_MUTED, 11f);
            chipsRow.addView(chip("Turn on Wi-Fi or mobile data"));
            sub = "Connect to a network to run the test";
        }
        tvNetSub.setText(sub);
        showSims(ni);
    }

    /** One detail tile per active SIM / eSIM; the default data line is highlighted. */
    private void showSims(NetInfo ni) {
        simRows.removeAllViews();
        if (ni.sims.isEmpty()) {
            simBox.setVisibility(View.GONE);
            return;
        }
        simBox.setVisibility(View.VISIBLE);
        if (ni.sims.size() > 1) {
            tvSimCap.setText("SIM CARDS  ·  " + ni.sims.size() + " ACTIVE");
            styleBadge(tvSimBadge, "DUAL SIM", C_AMBER, 9.2f, 8, 3);
        } else {
            tvSimCap.setText("SIM CARD");
            styleBadge(tvSimBadge, "1 ACTIVE", C_MUTED, 9.2f, 8, 3);
        }

        for (int i = 0; i < ni.sims.size(); i++) {
            SimInfo si = ni.sims.get(i);
            String role;
            int roleColor;
            if (si.data) {
                role = si.voice ? "DATA + VOICE" : "DATA";
                roleColor = C_GREEN;
            } else if (si.voice) {
                role = "VOICE";
                roleColor = C_CYAN;
            } else {
                role = "STANDBY";
                roleColor = C_MUTED;
            }

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            GradientDrawable bg = round(si.data ? withAlpha(C_GREEN, 0x14) : 0x0FFFFFFF, 14f);
            bg.setStroke(dp(1), si.data ? withAlpha(C_GREEN, 0x66) : 0x14FFFFFF);
            row.setBackground(bg);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) rlp.topMargin = dp(6);
            row.setLayoutParams(rlp);

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            String simName = si.slot >= 0
                    ? "SIM " + (si.slot + 1) + "  ·  " + si.carrier
                    : (si.embedded ? "eSIM  ·  " : "") + si.carrier;
            TextView name = text(simName, 12.5f, si.data ? C_TEXT : C_SOFT, true);
            name.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            top.addView(name);
            TextView badge = text("", 8.8f, roleColor, true);
            badge.setLetterSpacing(0.06f);
            styleBadge(badge, role, roleColor, 8.8f, 7, 2);
            top.addView(badge);
            row.addView(top);

            StringBuilder sb = new StringBuilder();
            sb.append(si.embedded ? "eSIM" : "Physical SIM");
            if (!"-".equals(si.typeName)) sb.append("  ·  ").append(si.typeName);
            if (!"-".equals(si.rsrp)) sb.append("  ·  RSRP ").append(si.rsrp).append(" dBm");
            if (si.bars > 0) sb.append("  ·  ").append(si.bars).append("/5 bars");
            if ("-".equals(si.rsrp) && si.bars <= 0) sb.append("  ·  signal n/a");
            TextView detail = text(sb.toString(), 10.5f, C_MUTED, false);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = dp(3);
            detail.setLayoutParams(dlp);
            row.addView(detail);
            simRows.addView(row);
        }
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

    private void setTextFromThread(final TextView tv, final String s) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                tv.setText(s);
            }
        });
    }

    /** Live speed read-out next to a graph header; Gbps from 1000 Mbps upward. */
    private void liveSpeedFromThread(final TextView tv, final float mbps) {
        setTextFromThread(tv, fmtLive(mbps));
    }

    private static String fmtLive(double mbps) {
        if (mbps >= 1000.0) return String.format(Locale.US, "%.2f Gbps", mbps / 1000.0);
        return String.format(Locale.US, "%.1f Mbps", mbps);
    }

    private static String fmtSpeed(double mbps) {
        if (mbps >= 1000.0) return String.format(Locale.US, "%.2f Gbps", mbps / 1000.0);
        return String.format(Locale.US, "%.2f Mbps", mbps);
    }

    private void startTest() {
        if (testing) return;
        testing = true;
        btnStart.setEnabled(false);
        btnStart.setAlpha(0.6f);
        btnStart.setText("TESTING…");
        progress.setVisibility(View.VISIBLE);
        tvDate.setText("Testing…");
        tvDownData.setText("—");
        tvUpData.setText("—");
        tvServer.setText("Server   speed.cloudflare.com");
        tvStatus.setText("Starting…");
        styleBadge(tvBBGrade, "NOT GRADED", C_MUTED, 10.5f, 9, 3);
        tvBBLoaded.setText("Loaded latency   ↓ —   ↑ —");
        tvBBNote.setText("Measured during download and upload.");
        tvBBNote.setTextColor(C_MUTED);
        showBufferGrade("");
        resetUseCaseLights();
        resultsBox.setVisibility(View.GONE);
        downGraph.reset();
        upGraph.reset();
        pingGraph.reset();
        tvDownLive.setText("—");
        tvUpLive.setText("—");
        tvPingLive.setText("—");
        tvJitterLive.setText("—");
        cfColo = "";
        // bring the live graphs back into view when retesting
        scroll.post(new Runnable() {
            @Override
            public void run() {
                scroll.smoothScrollTo(0, 0);
            }
        });
        new Thread(new Runnable() {
            @Override
            public void run() {
                runTest();
            }
        }).start();
    }

    private void runTest() {
        try {
            final NetInfo ni = collectNetInfo();
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    showNet(ni);
                }
            });

            // server location metadata in the background (best effort; no delay to the test)
            final String[] metaOut = {"", ""};
            Thread metaThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        String meta = httpGetString(META, 3500);
                        if (meta != null) {
                            Matcher m = Pattern.compile("\"colo\"\\s*:\\s*\"([^\"]+)\"").matcher(meta);
                            if (m.find()) metaOut[0] = m.group(1);
                            m = Pattern.compile("\"city\"\\s*:\\s*\"([^\"]+)\"").matcher(meta);
                            if (m.find()) metaOut[1] = m.group(1);
                        }
                    } catch (Throwable ignored) {}
                }
            });
            metaThread.setDaemon(true);
            metaThread.start();

            // --- 1) latency ---
            status("Measuring latency…");
            double[] ping = pingTest();
            final double pingAvg = ping == null ? Double.NaN : ping[0];
            final double jitter = ping == null ? Double.NaN : ping[1];

            // --- 2) download ---
            status("Testing download…");
            Counter dc = new Counter();
            PhaseResult downR = downloadTest(dc);

            // --- 3) upload ---
            status("Testing upload…");
            Counter uc = new Counter();
            PhaseResult upR = uploadTest(uc, downR.mbps);
            status("Finishing…");

            // --- results ---
            final double down = downR.mbps, up = upR.mbps;
            final long totalDownBytes = dc.bytes.get() + downR.loaded.bytes + upR.loaded.bytes
                    + (long) (PING_SAMPLES + 1) * 1024L;
            final double downMB = totalDownBytes / 1048576.0;
            final double upMB = uc.bytes.get() / 1048576.0;

            final double loadedDown = downR.loaded.avgMs;
            final double loadedUp = upR.loaded.avgMs;
            double added = Double.NaN;
            String grade = "";
            String bbNote = "";
            int bbTimeouts = 0;
            if (!Double.isNaN(pingAvg) && (!Double.isNaN(loadedDown) || !Double.isNaN(loadedUp))) {
                double worstLoaded = Math.max(Double.isNaN(loadedDown) ? 0 : loadedDown,
                        Double.isNaN(loadedUp) ? 0 : loadedUp);
                added = Math.max(0.0, worstLoaded - pingAvg);
                grade = bufferGrade(added);
                bbTimeouts = (loadedDown >= loadedUp ? downR.loaded.timeouts : upR.loaded.timeouts);
                bbNote = gradeDesc(grade) + " · +" + fmtMs(added) + " ms above idle";
            } else if (Double.isNaN(pingAvg)) {
                bbNote = "Latency baseline unavailable — not graded.";
            } else {
                bbNote = "Loaded probes failed — not graded.";
            }
            final String fGrade = grade, fBbNote = bbNote;
            final double fAdded = added;
            final int fBbTimeouts = bbTimeouts;

            // metadata has had the whole test to arrive; wait a moment at most
            try { metaThread.join(400); } catch (InterruptedException ignored) {}
            String colo = metaOut[0].isEmpty() ? cfColo : metaOut[0];
            final String fColo = colo, fCity = metaOut[1];
            final String fMode = ni.modeName();
            final String when = new SimpleDateFormat("dd MMM yyyy · h:mm a", Locale.US).format(new Date());

            cleanupStorage();

            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    tvDate.setText(when);

                    tvDownLive.setText(fmtSpeed(down));
                    tvUpLive.setText(fmtSpeed(up));
                    tvPingLive.setText(Double.isNaN(pingAvg) ? "—" : Math.round(pingAvg) + " ms");
                    tvJitterLive.setText(Double.isNaN(jitter) ? "—" : Math.round(jitter) + " ms");

                    // bufferbloat row
                    if (fGrade.isEmpty()) {
                        styleBadge(tvBBGrade, "NOT GRADED", C_MUTED, 10.5f, 9, 3);
                        tvBBNote.setTextColor(C_MUTED);
                    } else {
                        int gc = gradeColor(fGrade);
                        styleBadge(tvBBGrade, "GRADE " + fGrade, gc, 10.5f, 9, 3);
                        tvBBNote.setTextColor(gc);
                    }
                    tvBBLoaded.setText("Loaded latency   ↓ " + fmtLoaded(loadedDown, downR.loaded.timeouts)
                            + "   ↑ " + fmtLoaded(loadedUp, upR.loaded.timeouts));
                    tvBBNote.setText(fBbNote);
                    showBufferGrade(fGrade);

                    // reveal the results block below the graphs
                    resultsBox.setVisibility(View.VISIBLE);

                    // use-case indicator lights with a soft entrance
                    verdictBox.setAlpha(0f);
                    verdictBox.setTranslationY(dp(6));
                    showUseCaseLevels(useCaseLevels(down, up, pingAvg, jitter, fGrade));
                    verdictBox.animate().alpha(1f).translationY(0f).setDuration(380)
                            .setInterpolator(new DecelerateInterpolator()).start();

                    tvDownData.setText(String.format(Locale.US, "%.1f MB", downMB));
                    tvUpData.setText(String.format(Locale.US, "%.1f MB", upMB));
                    tvServer.setText("On " + fMode + "  ·  speed.cloudflare.com"
                            + (fColo.isEmpty() ? "" : "  ·  " + fColo)
                            + (fCity.isEmpty() ? "" : " (" + fCity + ")"));

                    progress.setVisibility(View.GONE);
                    btnStart.setEnabled(true);
                    btnStart.setAlpha(1f);
                    btnStart.setText("TEST AGAIN");
                    tvStatus.setText("Test complete");
                    btnStart.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                    testing = false;
                    // glide down to the results inside the test card once it has re-laid out
                    scrollToResultAfterLayout();
                }
            });
        } catch (Throwable t) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    downGraph.finish();
                    upGraph.finish();
                    pingGraph.finish();
                    progress.setVisibility(View.GONE);
                    btnStart.setEnabled(true);
                    btnStart.setAlpha(1f);
                    btnStart.setText("TRY AGAIN");
                    tvStatus.setText("Test failed — check your connection");
                    for (int i = 0; i < useCells.length; i++) styleLightCell(useCells[i], LV_NONE);
                    lightsRow.setVisibility(View.GONE);
                    tvVerdictMsg.setText("Test failed — the test could not complete. Check your connection and try again.");
                    tvVerdictMsg.setVisibility(View.VISIBLE);
                    verdictBox.setAlpha(1f);
                    verdictBox.setTranslationY(0f);
                    resultsBox.setVisibility(View.VISIBLE);
                    testing = false;
                    scrollToResultAfterLayout();
                }
            });
        }
    }

    View.OnLayoutChangeListener resultScrollListener;

    /**
     * Glides to the results at the bottom of the test card once it has re-laid out with the
     * new verdict, bufferbloat scale, etc. The card grows during the layout pass, so keep
     * re-targeting the bottom on every layout change for a short settling window.
     */
    private void scrollToResultAfterLayout() {
        if (resultScrollListener != null) {
            heroCard.removeOnLayoutChangeListener(resultScrollListener);
            resultScrollListener = null;
        }
        final Runnable doScroll = new Runnable() {
            @Override
            public void run() {
                // any value past the content bottom is clamped to the maximum scroll
                scroll.smoothScrollTo(0, heroCard.getBottom() + dp(200));
            }
        };
        final View.OnLayoutChangeListener l = new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                scroll.post(doScroll);
            }
        };
        resultScrollListener = l;
        heroCard.addOnLayoutChangeListener(l);
        scroll.post(doScroll);
        scroll.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (resultScrollListener == l) {
                    heroCard.removeOnLayoutChangeListener(l);
                    resultScrollListener = null;
                }
                doScroll.run();
            }
        }, 450);
    }


    private static class Counter {
        final AtomicLong bytes = new AtomicLong();
        volatile boolean stop = false;
        volatile long stopAtBytes = Long.MAX_VALUE;
    }

    static class LoadedResult {
        double avgMs = Double.NaN;
        int samples = 0;
        int timeouts = 0;
        long bytes = 0;
    }

    /**
     * Fires tiny 1 KB GET requests at the speed endpoint while a phase is running.
     * Timeouts are recorded as samples at the timeout value (a lower bound), so a
     * saturated link that cannot answer quickly still shows up as high loaded latency.
     */
    static class LoadedProbe {
        private static class S {
            final double ms;
            final long doneNs;
            final boolean timeout;
            final long bytes;

            S(double ms, long doneNs, boolean timeout, long bytes) {
                this.ms = ms;
                this.doneNs = doneNs;
                this.timeout = timeout;
                this.bytes = bytes;
            }
        }

        private final ArrayList<S> samples = new ArrayList<>();
        private volatile boolean stop = false;
        private Thread thread;

        void start() {
            stop = false;
            thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    loop();
                }
            });
            thread.setDaemon(true);
            thread.start();
        }

        private void loop() {
            while (true) {
                long t0 = System.nanoTime();
                double ms;
                boolean to = false;
                long got = 0;
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL(DOWN + "1000").openConnection();
                    c.setRequestProperty("User-Agent", UA);
                    c.setRequestProperty("Cache-Control", "no-cache");
                    c.setUseCaches(false);
                    c.setConnectTimeout(LOADED_PROBE_TIMEOUT_MS);
                    c.setReadTimeout(LOADED_PROBE_TIMEOUT_MS);
                    int code = c.getResponseCode();
                    if (code == 200) {
                        InputStream in = c.getInputStream();
                        byte[] b = new byte[512];
                        int r;
                        long firstNs = 0;
                        while ((r = in.read(b)) > 0) {
                            if (firstNs == 0) firstNs = System.nanoTime();
                            got += r;
                        }
                        in.close();
                        if (firstNs == 0) firstNs = System.nanoTime();
                        ms = (firstNs - t0) / 1e6;
                    } else {
                        ms = LOADED_PROBE_TIMEOUT_MS;
                        to = true;
                    }
                } catch (Throwable e) {
                    ms = LOADED_PROBE_TIMEOUT_MS;
                    to = true;
                } finally {
                    if (c != null) c.disconnect();
                }
                long done = System.nanoTime();
                synchronized (samples) {
                    samples.add(new S(ms, done, to, got));
                }
                if (stop) break;
                sleepQuiet(LOADED_PROBE_GAP_MS);
                if (stop) break;
            }
        }

        /**
         * Stops the probe loop and averages samples completed at or before acceptUntilNs
         * (use Long.MAX_VALUE when the load is still running while the last probe lands).
         */
        LoadedResult stopAndWait(long acceptUntilNs) {
            stop = true;
            if (thread != null) {
                try { thread.join(LOADED_PROBE_TIMEOUT_MS + 700); } catch (InterruptedException ignored) {}
            }
            LoadedResult r = new LoadedResult();
            synchronized (samples) {
                double sum = 0;
                int n = 0;
                for (S s : samples) {
                    if (s.doneNs > acceptUntilNs) continue;
                    sum += s.ms;
                    n++;
                    if (s.timeout) r.timeouts++;
                    r.bytes += s.bytes;
                }
                r.samples = n;
                if (n > 0) r.avgMs = sum / n;
            }
            return r;
        }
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
            String ray = c.getHeaderField("cf-ray");
            if (ray != null) {
                int dash = ray.lastIndexOf('-');
                if (dash > 0 && dash < ray.length() - 1) cfColo = ray.substring(dash + 1).trim();
            }
            InputStream in = c.getInputStream();
            byte[] b = new byte[256];
            while (in.read(b) > 0) { /* drain */ }
            in.close();
            c.disconnect();
        } catch (Throwable ignored) {}

        pingGraph.begin(C_BLUE, C_AMBER);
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
                double ms = (t1 - t0) / 1e6;
                samples[n++] = ms;
                // live graph: ping sample (blue) and the running jitter (amber)
                pingGraph.add((float) ms);
                double runAvg = 0;
                for (int i = 0; i < n; i++) runAvg += samples[i];
                runAvg /= n;
                setTextFromThread(tvPingLive, Math.round(runAvg) + " ms");
                if (n > 1) {
                    double runJit = 0;
                    for (int i = 1; i < n; i++) runJit += Math.abs(samples[i] - samples[i - 1]);
                    runJit /= (n - 1);
                    pingGraph.add2((float) runJit);
                    setTextFromThread(tvJitterLive, Math.round(runJit) + " ms");
                }
            } catch (Throwable ignored) {
            } finally {
                if (c != null) c.disconnect();
            }
        }
        pingGraph.finish();
        if (n == 0) return null;
        double sum = 0;
        for (int i = 0; i < n; i++) sum += samples[i];
        double avg = sum / n;
        double jit = 0;
        for (int i = 1; i < n; i++) jit += Math.abs(samples[i] - samples[i - 1]);
        if (n > 1) jit /= (n - 1);
        return new double[]{avg, jit};
    }

    /**
     * Bytes a phase may move in its measurement window at rateMbps, clamped to
     * [minBytes, maxBytes]. Slow links keep the base cap; fast links get enough
     * bytes for a full targetSec window, up to the hard ceiling.
     */
    static long budgetFor(double rateMbps, double targetSec, long minBytes, long maxBytes) {
        double bytes = Math.max(0.0, rateMbps) * targetSec * 1e6 / 8.0;
        long b = (long) Math.ceil(bytes);
        if (b < minBytes) b = minBytes;
        if (b > maxBytes) b = maxBytes;
        return Math.max(0L, b);
    }

    // ---------- download ----------
    private PhaseResult downloadTest(final Counter c) {
        final long phaseStartNs = System.nanoTime();
        c.stop = false;
        // during warm-up the workers may use the warm-up allowance without stalling
        c.stopAtBytes = DOWN_WARMUP_MAX_BYTES;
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

        // warm-up: let the TCP windows open, then exclude everything transferred so far
        long warmUntil = phaseStartNs + WARMUP_MS * 1000000L;
        while (System.nanoTime() < warmUntil && c.bytes.get() < DOWN_WARMUP_MAX_BYTES) {
            sleepQuiet(20);
        }
        long warmBytes = c.bytes.get();
        double warmSec = Math.max((System.nanoTime() - phaseStartNs) / 1e9, 0.001);
        double warmRate = warmBytes * 8.0 / warmSec / 1e6;   // Mbps

        downGraph.begin(C_GREEN);
        final LoadedProbe probe = new LoadedProbe();
        probe.start();

        final long base = c.bytes.get();
        long t0 = System.nanoTime();
        long deadline = t0 + DOWNLOAD_MS * 1000000L;
        final long minBytes = Math.max(0L, DOWN_CAP_BYTES - warmBytes);
        final long maxBytes = Math.max(minBytes, DOWN_MAX_CAP_BYTES - warmBytes);
        // slow link: the 25 MB base cap; fast link: enough bytes for a 2 s window
        long budget = budgetFor(warmRate, DOWN_TARGET_MEASURE_S, minBytes, maxBytes);
        c.stopAtBytes = base + budget;

        long lastT = t0, lastBytes = base;
        double smoothRate = warmRate;
        while (true) {
            sleepQuiet(80);
            long now = System.nanoTime();
            long total = c.bytes.get();
            long got = total - base;
            double elapsed = (now - t0) / 1e9;

            if (now - lastT >= 190000000L) {
                long db = total - lastBytes;
                double dt = Math.max((now - lastT) / 1e9, 0.001);
                downGraph.add((float) (db * 8.0 / dt / 1e6));
                double inst = db * 8.0 / dt / 1e6;
                smoothRate = smoothRate <= 0 ? inst : smoothRate * 0.4 + inst * 0.6;
                lastT = now;
                lastBytes = total;
            }

            // grow (never shrink) the budget as the measured rate becomes clear
            double avgRate = got * 8.0 / Math.max(elapsed, 0.001) / 1e6;
            long want = budgetFor(Math.max(smoothRate, avgRate), DOWN_TARGET_MEASURE_S, minBytes, maxBytes);
            if (want > budget) {
                budget = want;
                c.stopAtBytes = base + budget;
            }

            if (now >= deadline || got >= budget) break;
            if (elapsed >= 0.2) {
                liveSpeedFromThread(tvDownLive, (float) (got * 8.0 / elapsed / 1e6));
            }
        }
        long tEnd = System.nanoTime();
        long endBytes = c.bytes.get();
        // keep the streams running while the in-flight loaded probe lands
        LoadedResult loaded = probe.stopAndWait(Long.MAX_VALUE);
        c.stop = true;

        double sec = Math.max((tEnd - t0) / 1e9, 0.001);
        for (Thread t : workers) {
            try { t.join(1200); } catch (InterruptedException ignored) {}
        }
        double mbps = (endBytes - base) * 8.0 / sec / 1e6;
        if (mbps < 0 || Double.isNaN(mbps)) mbps = 0;
        downGraph.add((float) mbps);
        downGraph.finish();

        PhaseResult pr = new PhaseResult();
        pr.mbps = mbps;
        pr.loaded = loaded;
        return pr;
    }

    private void downloadWorker(Counter c) {
        while (!c.stop) {
            if (c.bytes.get() >= c.stopAtBytes) {
                sleepQuiet(15);
                continue;
            }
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
                    // soft cap: pause with the connection open until the loop raises it
                    while (!c.stop && c.bytes.get() >= c.stopAtBytes) sleepQuiet(15);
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
    // Slow links use one stream and small chunks (same as before). Fast links fan out
    // over several streams with large chunks so a gigabit uplink can be measured.
    private static class UpPost {
        final long startNs, endNs;
        final int bytes;

        UpPost(long startNs, long endNs, int bytes) {
            this.startNs = startNs;
            this.endNs = endNs;
            this.bytes = bytes;
        }
    }

    private PhaseResult uploadTest(final Counter c, double downMbps) {
        final int streams = downMbps >= 100.0 ? UP_STREAMS : 1;
        final byte[] pattern = new byte[262144];
        for (int i = 0; i < pattern.length; i++) pattern[i] = (byte) (i * 31 + 7);
        final List<UpPost> posts = Collections.synchronizedList(new ArrayList<UpPost>());

        final long phaseStartNs = System.nanoTime();
        c.stop = false;
        c.bytes.set(0);
        c.stopAtBytes = UP_WARMUP_MAX_BYTES;   // warm-up allowance, never stalls the ramp
        Thread[] workers = new Thread[streams];
        for (int i = 0; i < workers.length; i++) {
            workers[i] = new Thread(new Runnable() {
                @Override
                public void run() {
                    uploadWorker(c, pattern, posts);
                }
            });
            workers[i].setDaemon(true);
            workers[i].start();
        }

        // warm-up: let the chunk size ramp and the TCP windows open, then start the clock
        long warmUntil = phaseStartNs + UP_WARMUP_MS * 1000000L;
        while (System.nanoTime() < warmUntil && c.bytes.get() < UP_WARMUP_MAX_BYTES) {
            sleepQuiet(20);
        }
        long warmBytes = c.bytes.get();      // bytes handed to the sockets so far
        double warmSec = Math.max((System.nanoTime() - phaseStartNs) / 1e9, 0.001);
        double warmRate = warmBytes * 8.0 / warmSec / 1e6;

        final long base = c.bytes.get();
        final long t0 = System.nanoTime();
        long deadline = t0 + UPLOAD_MS * 1000000L;
        final long minBytes = Math.max(0L, UP_CAP_BYTES - warmBytes);
        final long maxBytes = Math.max(minBytes, UP_MAX_CAP_BYTES - warmBytes);
        long budget = budgetFor(warmRate, UP_TARGET_MEASURE_S, minBytes, maxBytes);
        c.stopAtBytes = base + budget;

        upGraph.begin(C_PURPLE);
        final LoadedProbe probe = new LoadedProbe();
        probe.start();

        long lastT = t0;
        long[] ringT = new long[8];
        long[] ringB = new long[8];
        int ringN = 0;
        while (true) {
            sleepQuiet(40);
            long now = System.nanoTime();
            long total = c.bytes.get();
            long got = total - base;
            double elapsed = (now - t0) / 1e9;

            if (now - lastT >= 190000000L) {
                // Socket writes arrive in bursts (one big POST per stream), so plot the
                // rate over the last ~4 intervals (~0.75 s) to keep the curve readable.
                ringT[ringN & 7] = now;
                ringB[ringN & 7] = total;
                ringN++;
                if (ringN >= 4) {
                    int j = (ringN - 4) & 7;
                    long db = total - ringB[j];
                    double dt = Math.max((now - ringT[j]) / 1e9, 0.001);
                    upGraph.add((float) (db * 8.0 / dt / 1e6));
                }
                lastT = now;
            }

            // Written bytes grow smoothly (confirmed POSTs land in whole-chunk bursts),
            // so the average rate since t0 is a stable basis for growing the budget.
            double avgRate = got * 8.0 / Math.max(elapsed, 0.001) / 1e6;
            long want = budgetFor(Math.max(warmRate, avgRate), UP_TARGET_MEASURE_S, minBytes, maxBytes);
            if (want > budget) {
                budget = want;
                c.stopAtBytes = base + budget;
            }

            if (now >= deadline || got >= budget) break;
            if (elapsed >= 0.2) {
                liveSpeedFromThread(tvUpLive, (float) (got * 8.0 / elapsed / 1e6));
            }
        }
        // close the window: workers cut off in-flight POSTs and record what they wrote
        c.stop = true;
        for (Thread t : workers) {
            try { t.join(5000); } catch (InterruptedException ignored) {}
        }
        long tEnd = System.nanoTime();
        // only count probes that completed while uploads were still in flight
        LoadedResult loaded = probe.stopAndWait(tEnd);

        // Each POST moved its bytes evenly between its start and end, so only the part
        // that falls inside [t0, tEnd] counts: no boundary bias from POSTs that began
        // during warm-up or were cut off when the window closed.
        double windowSec = Math.max((tEnd - t0) / 1e9, 0.001);
        double bytesInWindow = 0;
        synchronized (posts) {
            for (UpPost p : posts) {
                long s = Math.max(p.startNs, t0);
                long e = Math.min(p.endNs, tEnd);
                if (e > s) {
                    bytesInWindow += p.bytes * (double) (e - s) / Math.max(1L, p.endNs - p.startNs);
                }
            }
        }
        double mbps = bytesInWindow * 8.0 / windowSec / 1e6;
        if (bytesInWindow <= 0) mbps = 0;
        upGraph.add((float) mbps);
        upGraph.finish();
        PhaseResult pr = new PhaseResult();
        pr.mbps = mbps;
        pr.loaded = loaded;
        return pr;
    }

    private void uploadWorker(Counter c, byte[] pattern, List<UpPost> posts) {
        int chunk = UP_START_CHUNK;
        while (!c.stop) {
            if (c.bytes.get() >= c.stopAtBytes) {
                sleepQuiet(10);
                continue;
            }
            HttpURLConnection conn = null;
            long t0 = System.nanoTime();
            long written = 0;
            try {
                int send = chunk;
                conn = (HttpURLConnection) new URL(UP).openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(send);
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Content-Type", "application/octet-stream");
                conn.setRequestProperty("Cache-Control", "no-cache");
                conn.setUseCaches(false);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(15000);
                OutputStream out = conn.getOutputStream();
                int off = 0;
                boolean cut = false;
                while (off < send) {
                    if (c.stop) { cut = true; break; }
                    int nn = Math.min(pattern.length, send - off);
                    out.write(pattern, 0, nn);
                    off += nn;
                    written += nn;
                    c.bytes.addAndGet(nn);   // progress: bytes handed to the socket
                }
                if (cut) {
                    // window closed mid-POST: keep the bytes that did go out
                    if (written > 0) posts.add(new UpPost(t0, System.nanoTime(), (int) written));
                    break;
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
                    posts.add(new UpPost(t0, t1, send));
                    double dt = Math.max((t1 - t0) / 1e9, 0.001);
                    // adapt the POST size to the link speed (per worker)
                    if (dt < 0.25 && chunk < UP_MAX_CHUNK) {
                        chunk = (int) Math.min((long) UP_MAX_CHUNK, (long) chunk * 4);
                    } else if (dt < 0.6 && chunk < UP_MAX_CHUNK) {
                        chunk = (int) Math.min((long) UP_MAX_CHUNK, (long) chunk * 2);
                    } else if (dt > 2.0 && chunk > UP_MIN_CHUNK) {
                        chunk = Math.max(UP_MIN_CHUNK, chunk / 2);
                    }
                } else {
                    if (chunk > UP_MIN_CHUNK) chunk = Math.max(UP_MIN_CHUNK, chunk / 2);
                    sleepQuiet(100);
                }
            } catch (Throwable ignored) {
                if (chunk > UP_MIN_CHUNK) chunk = Math.max(UP_MIN_CHUNK, chunk / 2);
                if (!c.stop) sleepQuiet(100);
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
    }

    // =====================================================================
    // Bufferbloat grading + use-case indicators
    // =====================================================================
    /** Grade from latency added under load (idle → loaded). A is best, F is worst. */
    static String bufferGrade(double addedMs) {
        if (addedMs < 30) return "A";
        if (addedMs < 60) return "B";
        if (addedMs < 100) return "C";
        if (addedMs < 200) return "D";
        if (addedMs < 400) return "E";
        return "F";
    }

    static int gradeColor(String grade) {
        if ("A".equals(grade)) return C_GREEN;
        if ("B".equals(grade)) return C_CYAN;
        if ("C".equals(grade)) return C_AMBER;
        if ("D".equals(grade)) return C_ORANGE;
        if ("E".equals(grade)) return C_PINK;
        return C_RED;
    }

    static String gradeDesc(String grade) {
        switch (grade) {
            case "A": return "Low";
            case "B": return "Slight";
            case "C": return "Noticeable";
            case "D": return "High";
            case "E": return "Very high";
            default: return "Severe";
        }
    }

    /**
     * Use-case indicator levels from the measured result:
     * 2 = smooth (green), 1 = fair (amber), 0 = poor (red).
     * Order matches USE_LABELS: HD Video, Browsing, Social Media, Calls, Gaming.
     */
    static int[] useCaseLevels(double down, double up, double ping, double jitter, String grade) {
        boolean hasPing = !Double.isNaN(ping);
        boolean goodBuf = "A".equals(grade) || "B".equals(grade);
        boolean severeBuf = "F".equals(grade);
        int[] lv = new int[5];

        // HD Video (1080p streaming): needs ~5-10 Mbps down; tolerant of latency, but severe
        // bufferbloat can still stall playback when the link is busy.
        if (down >= 10 && !severeBuf) lv[0] = LV_SMOOTH;
        else if (down >= 5) lv[0] = LV_FAIR;
        else lv[0] = LV_POOR;

        // Browsing: light pages; latency matters most, speed just needs to be usable.
        if (down >= 3 && (!hasPing || ping <= 250)) lv[1] = LV_SMOOTH;
        else if (down >= 1 && (!hasPing || ping <= 500)) lv[1] = LV_FAIR;
        else lv[1] = LV_POOR;

        // Social Media: feeds, photos and short video; needs speed and a little upload.
        if (down >= 5 && up >= 1 && (!hasPing || ping <= 300)) lv[2] = LV_SMOOTH;
        else if (down >= 2 && up >= 0.3) lv[2] = LV_FAIR;
        else lv[2] = LV_POOR;

        // Calls (voice / video calls): latency, jitter, upload and bufferbloat all matter.
        boolean callSmooth = hasPing && ping <= 80 && jitter <= 30 && up >= 1.5 && goodBuf;
        boolean callFair = hasPing && ping <= 200 && jitter <= 60 && up >= 0.5 && !severeBuf;
        lv[3] = callSmooth ? LV_SMOOTH : (callFair ? LV_FAIR : LV_POOR);

        // Gaming: lowest latency and jitter, stable under load.
        boolean gameSmooth = hasPing && ping <= 60 && jitter <= 25 && goodBuf;
        boolean gameFair = hasPing && ping <= 200 && jitter <= 50 && !severeBuf;
        lv[4] = gameSmooth ? LV_SMOOTH : (gameFair ? LV_FAIR : LV_POOR);
        return lv;
    }
    static String fmtMs(double v) {
        return String.format(Locale.US, "%,.0f", v);
    }

    static String fmtLoaded(double ms, int timeouts) {
        if (Double.isNaN(ms)) return "—";
        return (timeouts > 0 ? "≥" : "") + fmtMs(ms) + " ms";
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
