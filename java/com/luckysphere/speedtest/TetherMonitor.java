package com.luckysphere.speedtest;

import android.content.Context;
import android.net.TetheringInterface;
import android.net.TetheringManager;

import java.util.Set;

/**
 * Watches whether this phone is currently sharing its connection (Wi-Fi hotspot,
 * USB or Bluetooth tethering). Uses the public TetheringManager API added in
 * Android 16 (API 36); only load this class when Build.VERSION.SDK_INT >= 36.
 */
public final class TetherMonitor {

    public interface Listener {
        void onTetheringChanged(boolean active, String description);
    }

    private final TetheringManager manager;
    private final TetheringManager.TetheringEventCallback callback;

    public TetherMonitor(Context context, final Listener listener) {
        manager = context.getSystemService(TetheringManager.class);
        callback = new TetheringManager.TetheringEventCallback() {
            @Override
            public void onTetheredInterfacesChanged(Set<TetheringInterface> interfaces) {
                boolean active = interfaces != null && !interfaces.isEmpty();
                listener.onTetheringChanged(active, describe(interfaces));
            }
        };
        if (manager != null) {
            manager.registerTetheringEventCallback(context.getMainExecutor(), callback);
        }
    }

    private static String describe(Set<TetheringInterface> interfaces) {
        if (interfaces == null || interfaces.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (TetheringInterface ti : interfaces) {
            String name;
            try {
                switch (ti.getType()) {
                    case 0: name = "Hotspot"; break;            // TETHERING_WIFI
                    case 1: name = "USB tethering"; break;      // TETHERING_USB
                    case 2: name = "Bluetooth tethering"; break; // TETHERING_BLUETOOTH
                    default: name = "Tethering"; break;
                }
            } catch (Throwable t) {
                name = "Tethering";
            }
            if (sb.length() > 0) sb.append(" + ");
            if (sb.indexOf(name) < 0) sb.append(name);
        }
        return sb.toString();
    }

    public void stop() {
        try {
            if (manager != null) manager.unregisterTetheringEventCallback(callback);
        } catch (Throwable ignored) {}
    }
}
