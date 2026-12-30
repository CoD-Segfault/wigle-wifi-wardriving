package net.wigle.wigleandroid;

interface IWifiScan {
    boolean startScan() = 1;
    void destroy() = 16777114; // Reserved by Shizuku for service teardown.
}
