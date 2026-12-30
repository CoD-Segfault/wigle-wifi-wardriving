package net.wigle.wigleandroid;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;

import net.wigle.wigleandroid.util.Logging;

import rikka.shizuku.Shizuku;

/** Optional scan trigger. Connection changes run on main, requests on the Wi-Fi executor. */
public final class ShizukuScan implements ServiceConnection {
    private static volatile ShizukuScan active;
    private final Shizuku.UserServiceArgs args;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile IShizukuWifiScan remote;
    private static final int REQUEST_SCAN_ACCESS = 7531;
    private static final long REBIND_MS = 30_000;
    private boolean bound;
    private boolean ready;
    private final Runnable retry = () -> {
        if (active == this && remote == null) connect(false);
    };
    private final Shizuku.OnBinderReceivedListener received = () -> {
        ready = true;
        connect(false);
    };
    private final Shizuku.OnBinderDeadListener dead = () -> {
        ready = bound = false;
        remote = null;
        main.removeCallbacks(retry);
    };
    private final Shizuku.OnRequestPermissionResultListener permission = (code, result) -> {
        if (code == REQUEST_SCAN_ACCESS && result == PackageManager.PERMISSION_GRANTED) connect(false);
    };

    private ShizukuScan(Context context) {
        args = new Shizuku.UserServiceArgs(new ComponentName(context, ShizukuWifiScanService.class))
                .processNameSuffix("wifi_scan").daemon(false).version(BuildConfig.VERSION_CODE);
    }

    static void enable(Context context, boolean userInitiated) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        if (active == null) {
            active = new ShizukuScan(context);
            Shizuku.addBinderDeadListener(active.dead);
            Shizuku.addRequestPermissionResultListener(active.permission);
            Shizuku.addBinderReceivedListenerSticky(active.received);
        }
        if (userInitiated && !active.bound) active.connect(true);
    }

    static void disable() {
        ShizukuScan previous = active;
        active = null;
        if (previous == null) return;
        previous.main.removeCallbacks(previous.retry);
        Shizuku.removeBinderReceivedListener(previous.received);
        Shizuku.removeBinderDeadListener(previous.dead);
        Shizuku.removeRequestPermissionResultListener(previous.permission);
        if (!previous.bound) return;
        try {
            Shizuku.unbindUserService(previous.args, previous, true);
        } catch (RuntimeException e) {
            Logging.warn("Shizuku already disconnected", e);
        }
    }

    private void connect(boolean userInitiated) {
        if (active != this || remote != null || !ready) return;
        try {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11() || Shizuku.getVersion() < 13) return;
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                if (userInitiated && !Shizuku.shouldShowRequestPermissionRationale()) {
                    Shizuku.requestPermission(REQUEST_SCAN_ACCESS);
                }
                return;
            }
            // This watchdog only retries binding. WifiReceiver owns all scan timing.
            retryLater();
            Shizuku.bindUserService(args, this);
            bound = true;
        } catch (RuntimeException e) {
            Logging.warn("Shizuku unavailable", e);
        }
    }

    private void retryLater() {
        main.removeCallbacks(retry);
        if (active == this && ready) main.postDelayed(retry, REBIND_MS);
    }

    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
        if (active != this || !ready || !bound) return;
        main.removeCallbacks(retry);
        remote = IShizukuWifiScan.Stub.asInterface(binder);
    }

    @Override public void onServiceDisconnected(ComponentName name) {
        remote = null;
        bound = false;
        retryLater();
    }

    /** Never wait for a bind. WiGLE can use Android for the current request. */
    public static boolean isAvailable() {
        ShizukuScan client = active;
        return client != null && client.remote != null;
    }

    public static boolean startScan() throws RemoteException {
        ShizukuScan client = active;
        IShizukuWifiScan service = client == null ? null : client.remote;
        if (service == null) throw new RemoteException("Shizuku disconnected");
        try {
            // A false result is a rejection, not a reason to submit another scan.
            boolean accepted = service.startScan();
            Logging.debug("Shizuku Wi-Fi scan accepted: " + accepted);
            return accepted;
        } catch (RemoteException | RuntimeException e) {
            client.main.post(() -> {
                if (client.remote == service) {
                    client.remote = null;
                    client.retryLater();
                }
            });
            throw e;
        }
    }
}
