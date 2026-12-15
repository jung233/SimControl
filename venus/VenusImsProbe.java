package io.github.wificalling.simcontrol.venus;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.TelephonyNetworkSpecifier;
import android.os.Build;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/** One temporary IMS bearer request for an ADB test in airplane mode. */
public final class VenusImsProbe {
    private static void check(Context context, VenusBridge bridge, int sub) throws Exception {
        JSONObject sim = bridge.status(0);
        if (sub < 0 || sim.getInt("sub") != sub || bridge.active(1) >= 0 ||
                sim.getBoolean("radio") || !sim.getBoolean("wfc") ||
                Settings.Global.getInt(context.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON) != 1)
            throw new IllegalStateException("请检查当前 SIM、飞行模式和 Wi-Fi 通话开关");
    }

    public static void main(String[] args) throws Exception {
        if (Process.myUid() != 2000 || !"venus".equals(Build.DEVICE) || Build.VERSION.SDK_INT != 34 ||
                args.length != 1) throw new IllegalArgumentException();
        int sub = Integer.parseInt(args[0]);
        Looper.prepareMainLooper();
        Class<?> at = Class.forName("android.app.ActivityThread");
        Object thread = at.getMethod("systemMain").invoke(null);
        Context system = (Context)at.getMethod("getSystemContext").invoke(thread);
        Context shell = system.createPackageContext("com.android.shell", 0);
        ConnectivityManager cm = shell.getSystemService(ConnectivityManager.class);
        VenusBridge bridge = new VenusBridge();
        check(shell, bridge, sub);
        Network wifi = cm.getActiveNetwork();
        NetworkCapabilities caps = cm.getNetworkCapabilities(wifi);
        if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
            throw new IllegalStateException("请连接 Wi-Fi");
        // Android telephony selects the physical IMS transport for the subscription.
        NetworkRequest request = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_IMS)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                .setNetworkSpecifier(new TelephonyNetworkSpecifier.Builder().setSubscriptionId(sub).build())
                .build();
        CountDownLatch done = new CountDownLatch(1);
        ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
            public void onAvailable(Network network) { System.out.println("ims-network=available"); }
            public void onLost(Network network) { System.out.println("ims-network=lost"); done.countDown(); }
            public void onUnavailable() { System.out.println("ims-network=timeout"); done.countDown(); }
        };
        cm.requestNetwork(request, callback, 30000);
        try {
            for (int i=0; i<35 && !done.await(1,TimeUnit.SECONDS); i++) {
                check(shell, bridge, sub);
                if (!wifi.equals(cm.getActiveNetwork())) break;
            }
        } finally {
            cm.unregisterNetworkCallback(callback);
        }
        System.out.println("ims-network=released");
    }
}
