package net.wigle.wigleandroid;

import android.os.IBinder;

import androidx.annotation.Keep;

/** Loaded by Shizuku in its own process. Expose only a single fixed request. */
@Keep
public final class ShizukuWifiScanService extends IShizukuWifiScan.Stub {
    @Override
    public boolean startScan() {
        try {
            // Same request as cmd wifi start-scan, but preserve the boolean result.
            final IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "wifi");
            final Object wifi = Class.forName("android.net.wifi.IWifiManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, binder);
            return (boolean) Class.forName("android.net.wifi.IWifiManager")
                    .getMethod("startScan", String.class, String.class)
                    .invoke(wifi, "com.android.shell", null);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            throw new IllegalStateException("Shizuku Wi-Fi request failed: " + ex, ex);
        }
    }

    @Override
    public void destroy() {
        System.exit(0);
    }
}
