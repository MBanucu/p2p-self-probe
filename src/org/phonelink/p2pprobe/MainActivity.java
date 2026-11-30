package org.phonelink.p2pprobe;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pDevice;
import android.net.wifi.p2p.WifiP2pDeviceList;
import android.net.wifi.p2p.WifiP2pGroup;
import android.net.wifi.p2p.WifiP2pInfo;
import android.net.wifi.p2p.WifiP2pManager;
import android.net.wifi.WpsInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.Toast;

import io.github.mbanucu.terminal.TerminalView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.Locale;

/**
 * A single-run probe of Wi-Fi Direct self-connection.
 *
 * <p>It discovers peers, tries to connect to its own P2P address, then creates
 * a group and tries to connect to that group's owner (itself). Every step and
 * every failure reason is written to logcat and to the screen, and the SSID is
 * logged before, during and after the group so the STA effect is visible.
 */
public final class MainActivity extends Activity {
    private static final String TAG = "P2PSelfTest";
    private static final int REQ_NEARBY = 7;
    private static final int MENU_COPY_ALL = 1;
    private static final int MENU_COPY_SELECTION = 2;
    private static final int HISTORY_LIMIT = 5000;
    private static final long DISCOVERY_MS = 8000;
    private static final long SETTLE_MS = 2500;
    private static final long CONNECT_WAIT_MS = 6000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final StringBuilder transcript = new StringBuilder();

    private WifiP2pManager manager;
    private WifiP2pManager.Channel channel;
    private TerminalView output;
    private boolean checkAfterProbe;

    private String ownAddress = "";
    private String overrideAddress = "";
    private long holdMs = 0;
    private int groupFreq = 0;
    private String groupSsid = "";
    private String groupPsk = "";
    private boolean selfInPeers;
    private int peerCount = -1;
    private String staBefore = "";
    private String staDuring = "";
    private String staAfter = "";
    private boolean staActiveBefore;
    private boolean staActiveDuring;
    private boolean staActiveAfter;
    private String selfConnect = "not attempted";
    private String groupConnect = "not attempted";
    private String groupResult = "not attempted";

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION.equals(action)) {
                int state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1);
                log("broadcast: p2p state " + (state == WifiP2pManager.WIFI_P2P_STATE_ENABLED ? "enabled" : "disabled(" + state + ")"));
            } else if (WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION.equals(action)) {
                log("broadcast: peers changed");
            } else if (WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION.equals(action)) {
                NetworkInfo info = intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO);
                log("broadcast: p2p network " + (info == null ? "?" : info.toString()));
            } else if (WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION.equals(action)) {
                WifiP2pDevice device = intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_DEVICE);
                if (device != null) {
                    log("broadcast: this device " + device.deviceName + " " + device.deviceAddress);
                }
            }
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);

        // Optional: the real P2P MAC from the host, when the framework masks the
        // local one (it reports 02:00:00:00:00:00 on this ROM). `hold` keeps the
        // group up for N ms so the host can inspect the p2p interfaces. `freq`
        // asks the group owner for a channel in MHz (5180 for the 8265's 5 GHz).
        overrideAddress = value(getIntent().getStringExtra("address"));
        holdMs = Math.max(0, getIntent().getIntExtra("hold", 0));
        groupFreq = Math.max(0, getIntent().getIntExtra("freq", 0));
        groupSsid = value(getIntent().getStringExtra("ssid"));
        groupPsk = value(getIntent().getStringExtra("psk"));
        checkAfterProbe = getIntent().getBooleanExtra("check", false);

        // The pane owns its scrollback (there is no ScrollView). AAT draws its
        // grid from the view's edge and ignores View padding, so the old 24 px
        // inset lives on this frame instead.
        output = new TerminalView(this);
        output.setReadOnly(true);
        output.setHistoryLimit(HISTORY_LIMIT);
        FrameLayout frame = new FrameLayout(this);
        frame.setPadding(24, 24, 24, 24);
        frame.addView(output, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(frame);

        IntentFilter filter = new IntentFilter();
        filter.addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION);
        filter.addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION);
        filter.addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION);
        filter.addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION);
        registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);

        log("device: " + Build.MANUFACTURER + " " + Build.MODEL + " / Android " + Build.VERSION.RELEASE + " (sdk " + Build.VERSION.SDK_INT + ")");
        if (checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED) {
            log("asking for NEARBY_WIFI_DEVICES");
            requestPermissions(new String[] { Manifest.permission.NEARBY_WIFI_DEVICES }, REQ_NEARBY);
            return;
        }
        startProbe();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != REQ_NEARBY) {
            return;
        }
        boolean granted = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        log("NEARBY_WIFI_DEVICES granted: " + granted);
        startProbe();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        try {
            unregisterReceiver(receiver);
        } catch (IllegalArgumentException ignored) {
            // not registered
        }
        super.onDestroy();
    }

    // -- the probe -----------------------------------------------------

    private void startProbe() {
        manager = getSystemService(WifiP2pManager.class);
        if (manager == null) {
            log("FAIL: no WifiP2pManager service");
            finishProbe();
            return;
        }
        channel = manager.initialize(this, getMainLooper(), null);
        if (channel == null) {
            log("FAIL: no P2P channel (is Wi-Fi on?)");
            finishProbe();
            return;
        }
        WifiManager wifi = getSystemService(WifiManager.class);
        log("wifi enabled: " + (wifi != null && wifi.isWifiEnabled()));
        staBefore = ssid();
        staActiveBefore = staActive();
        log("sta before: ssid=" + staBefore + " client=" + staActiveBefore);
        if (!overrideAddress.isEmpty()) {
            log("address override from intent: " + overrideAddress);
        }

        manager.requestDeviceInfo(channel, device -> {
            if (device == null) {
                log("requestDeviceInfo: null");
            } else {
                ownAddress = device.deviceAddress == null ? "" : device.deviceAddress;
                log("this device: " + device.deviceName + " " + ownAddress
                        + (ProbeLogic.isMasked(ownAddress) ? " (masked by the framework)" : ""));
            }
            discover();
        });
    }

    private void discover() {
        manager.discoverPeers(channel, new WifiP2pManager.ActionListener() {
            @Override
            public void onSuccess() {
                log("discoverPeers: started");
                handler.postDelayed(MainActivity.this::stopDiscovery, DISCOVERY_MS);
            }

            @Override
            public void onFailure(int reason) {
                log("discoverPeers: failed " + reasonName(reason));
                stopDiscovery();
            }
        });
    }

    private void stopDiscovery() {
        manager.stopPeerDiscovery(channel, action("stopPeerDiscovery"));
        manager.requestPeers(channel, this::onPeers);
        handler.postDelayed(this::connectToSelf, SETTLE_MS);
    }

    private void onPeers(WifiP2pDeviceList peers) {
        selfInPeers = false;
        peerCount = 0;
        if (peers == null) {
            log("peers: none (null list)");
            return;
        }
        for (WifiP2pDevice device : peers.getDeviceList()) {
            peerCount++;
            boolean self = ProbeLogic.matchesSelf(ownAddress, overrideAddress, device.deviceAddress);
            if (self) {
                selfInPeers = true;
            }
            log("peer: " + device.deviceName + " " + device.deviceAddress + (self ? "  <-- SELF" : ""));
        }
        log("peers: " + peerCount + " total, self listed: " + selfInPeers);
    }

    private void connectToSelf() {
        manager.requestDeviceInfo(channel, device -> {
            if (device != null && device.deviceAddress != null && !device.deviceAddress.isEmpty()
                    && !ProbeLogic.isMasked(device.deviceAddress)) {
                ownAddress = device.deviceAddress;
            }
            String address = targetAddress();
            log("connect(self): address " + address + describeTarget());
            WifiP2pConfig config = new WifiP2pConfig();
            config.deviceAddress = address;
            config.wps.setup = WpsInfo.PBC;
            try {
                manager.connect(channel, config, new WifiP2pManager.ActionListener() {
                    @Override
                    public void onSuccess() {
                        selfConnect = "accepted";
                        log("connect(self): accepted (unexpected)");
                        handler.postDelayed(MainActivity.this::afterSelfConnect, CONNECT_WAIT_MS);
                    }

                    @Override
                    public void onFailure(int reason) {
                        selfConnect = "failed " + reasonName(reason);
                        log("connect(self): failed " + reasonName(reason));
                        handler.postDelayed(MainActivity.this::createGroup, SETTLE_MS);
                    }
                });
            } catch (RuntimeException exc) {
                selfConnect = "threw " + exc;
                log("connect(self): threw " + exc);
                handler.postDelayed(this::createGroup, SETTLE_MS);
            }
        });
    }

    private void afterSelfConnect() {
        manager.requestConnectionInfo(channel, info -> {
            log("connect(self) info: " + info(info));
            manager.removeGroup(channel, action("removeGroup after self connect"));
            handler.postDelayed(this::createGroup, SETTLE_MS);
        });
    }

    private void createGroup() {
        manager.cancelConnect(channel, action("cancelConnect"));
        handler.postDelayed(() -> {
            WifiP2pManager.ActionListener listener = new WifiP2pManager.ActionListener() {
                @Override
                public void onSuccess() {
                    groupResult = "success";
                    log("createGroup: success");
                    handler.postDelayed(MainActivity.this::describeGroup, 1500);
                }

                @Override
                public void onFailure(int reason) {
                    groupResult = "failed " + reasonName(reason);
                    log("createGroup: failed " + reasonName(reason));
                    finishProbe();
                }
            };
            if (groupFreq > 0) {
                // The frequency is a hint to the HAL, not a guarantee. The
                // builder refuses a bare frequency: createGroup needs the group
                // SSID and passphrase when no peer is given.
                if (groupSsid.isEmpty() || groupPsk.isEmpty()) {
                    log("createGroup on " + groupFreq + " MHz: need ssid and psk extras");
                    finishProbe();
                    return;
                }
                log("createGroup on " + groupFreq + " MHz, ssid " + groupSsid);
                WifiP2pConfig config = new WifiP2pConfig.Builder()
                        .setNetworkName(groupSsid)
                        .setPassphrase(groupPsk)
                        .setGroupOperatingFrequency(groupFreq)
                        .build();
                manager.createGroup(channel, config, listener);
            } else {
                manager.createGroup(channel, listener);
            }
        }, SETTLE_MS);
    }

    private void describeGroup() {
        manager.requestGroupInfo(channel, group -> {
            if (group == null) {
                log("group: null");
            } else {
                log("group owner: " + group.isGroupOwner());
                log("group ssid: " + group.getNetworkName());
                log("group passphrase: " + (group.getPassphrase() == null ? "-" : group.getPassphrase()));
                log("group interface: " + group.getInterface());
                if (group.getOwner() != null) {
                    log("group owner device: " + group.getOwner().deviceName + " " + group.getOwner().deviceAddress);
                }
                log("group clients: " + group.getClientList().size());
            }
            staDuring = ssid();
            staActiveDuring = staActive();
            log("sta during: ssid=" + staDuring + " client=" + staActiveDuring);
            logInterfaces();
            if (holdMs > 0) {
                log("holding the group for " + holdMs + " ms");
                handler.postDelayed(this::connectToGroupOwner, holdMs);
            } else {
                connectToGroupOwner();
            }
        });
    }

    private void connectToGroupOwner() {
        manager.requestGroupInfo(channel, group -> {
            String address = targetAddress();
            if (group != null && group.getOwner() != null && group.getOwner().deviceAddress != null
                    && !ProbeLogic.isMasked(group.getOwner().deviceAddress)) {
                address = group.getOwner().deviceAddress;
            }
            log("connect(own group): address " + address + describeTarget());
            WifiP2pConfig config = new WifiP2pConfig();
            config.deviceAddress = address;
            config.wps.setup = WpsInfo.PBC;
            try {
                manager.connect(channel, config, new WifiP2pManager.ActionListener() {
                    @Override
                    public void onSuccess() {
                        groupConnect = "accepted";
                        log("connect(own group): accepted (unexpected)");
                        handler.postDelayed(() -> manager.requestConnectionInfo(channel, info -> {
                            log("connect(own group) info: " + info(info));
                            removeGroup();
                        }), CONNECT_WAIT_MS);
                    }

                    @Override
                    public void onFailure(int reason) {
                        groupConnect = "failed " + reasonName(reason);
                        log("connect(own group): failed " + reasonName(reason));
                        removeGroup();
                    }
                });
            } catch (RuntimeException exc) {
                groupConnect = "threw " + exc;
                log("connect(own group): threw " + exc);
                removeGroup();
            }
        });
    }

    private void removeGroup() {
        manager.removeGroup(channel, new WifiP2pManager.ActionListener() {
            @Override
            public void onSuccess() {
                log("removeGroup: success");
                finishProbe();
            }

            @Override
            public void onFailure(int reason) {
                log("removeGroup: failed " + reasonName(reason));
                finishProbe();
            }
        });
    }

    private void finishProbe() {
        staAfter = ssid();
        staActiveAfter = staActive();
        log("sta after: ssid=" + staAfter + " client=" + staActiveAfter);
        log("RESULT self in peer list: " + selfInPeers + " (" + peerCount + " peers)");
        log("RESULT connect to self: " + selfConnect);
        log("RESULT createGroup: " + groupResult);
        log("RESULT connect to own group: " + groupConnect);
        boolean staKept = ProbeLogic.staKept(staActiveBefore, staActiveDuring, staActiveAfter);
        log("RESULT sta client link kept through the group: " + staKept
                + " (client " + staActiveBefore + "/" + staActiveDuring + "/" + staActiveAfter
                + "; ssid " + staBefore + "/" + staDuring + "/" + staAfter + ")");
        String verdict = ProbeLogic.verdict(selfInPeers, selfConnect, groupConnect);
        log("VERDICT " + verdict);
        writeTranscript();
        if (checkAfterProbe) {
            TranscriptChecks.run(this, output, transcript, getExternalFilesDir(null));
        }
    }

    // -- copy ----------------------------------------------------------

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        MenuItem all = menu.add(Menu.NONE, MENU_COPY_ALL, Menu.NONE, "Copy all");
        all.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS
                | MenuItem.SHOW_AS_ACTION_WITH_TEXT);
        menu.add(Menu.NONE, MENU_COPY_SELECTION, Menu.NONE, "Copy selection");
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        MenuItem all = menu.findItem(MENU_COPY_ALL);
        if (all != null) {
            all.setEnabled(transcript.length() > 0);
        }
        MenuItem selection = menu.findItem(MENU_COPY_SELECTION);
        if (selection != null) {
            boolean has = output != null && output.hasSelection();
            selection.setVisible(has);
            selection.setEnabled(has);
        }
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == MENU_COPY_ALL) {
            copyAll();
            return true;
        }
        if (item.getItemId() == MENU_COPY_SELECTION) {
            copySelection();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void copyAll() {
        String text = transcript.toString();
        if (!TranscriptChecks.copyToClipboard(this, text)) {
            Toast.makeText(this, "Clipboard unavailable", Toast.LENGTH_SHORT).show();
            return;
        }
        Log.i(TAG, "copy all: " + text.length() + " characters");
        output.announceForAccessibility(
                "Copied the probe transcript, " + text.length() + " characters");
        Toast.makeText(this, "Copied " + text.length() + " characters", Toast.LENGTH_SHORT).show();
    }

    private void copySelection() {
        if (output == null || !output.copySelection()) {
            Toast.makeText(this, "No selection to copy", Toast.LENGTH_SHORT).show();
            return;
        }
        Log.i(TAG, "copy selection: " + output.selectedText().length() + " characters");
        Toast.makeText(this, "Copied the selection", Toast.LENGTH_SHORT).show();
    }

    // -- helpers -------------------------------------------------------

    private String ssid() {
        WifiManager wifi = getSystemService(WifiManager.class);
        if (wifi == null) {
            return "";
        }
        WifiInfo info = wifi.getConnectionInfo();
        if (info == null || info.getSSID() == null || "<unknown ssid>".equals(info.getSSID())) {
            return "";
        }
        String ssid = info.getSSID();
        if (ssid.length() >= 2 && ssid.startsWith("\"") && ssid.endsWith("\"")) {
            ssid = ssid.substring(1, ssid.length() - 1);
        }
        return ssid;
    }

    private void logInterfaces() {
        // getNetworkInterfaces() returns null on this ROM, so ask for the names
        // the P2P and STA roles use instead of enumerating.
        for (String name : new String[] {"wlan0", "p2p0", "p2p1", "p2p-p2p0-0", "ap0"}) {
            logInterface(name);
        }
    }

    private void logInterface(String name) {
        try {
            NetworkInterface iface = NetworkInterface.getByName(name);
            if (iface == null) {
                return;
            }
            String mac = "-";
            try {
                byte[] bytes = iface.getHardwareAddress();
                if (bytes != null) {
                    StringBuilder text = new StringBuilder();
                    for (byte b : bytes) {
                        if (text.length() > 0) {
                            text.append(':');
                        }
                        text.append(String.format(Locale.US, "%02x", b));
                    }
                    mac = text.toString();
                }
            } catch (Exception exc) {
                mac = "unreadable";
            }
            log("iface " + name + " mac=" + mac + " up=" + iface.isUp());
            for (InetAddress address : Collections.list(iface.getInetAddresses())) {
                log("iface " + name + " " + address.getHostAddress());
            }
        } catch (Exception exc) {
            log("iface " + name + " failed: " + exc);
        }
    }

    /**
     * True when wlan0 holds a routable IPv4 address, which only happens while
     * the phone is associated with an AP. WifiInfo is useless here: Android
     * redacts SSID and network id without a location permission, which is why
     * this reads the interface instead. A P2P group uses p2p-* interfaces, so
     * a wlan0 address really does mean the STA link survived.
     */
    private boolean staActive() {
        // ConnectivityManager works in an app; this ROM hides NetworkInterface
        // from untrusted apps (getNetworkInterfaces() returns null and
        // getByName() finds nothing), so it is the only reliable signal here.
        try {
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            if (cm != null) {
                Network active = cm.getActiveNetwork();
                NetworkCapabilities caps = active == null ? null : cm.getNetworkCapabilities(active);
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    return true;
                }
            }
        } catch (Exception exc) {
            log("sta check failed: " + exc);
        }
        return false;
    }

    private String targetAddress() {
        return overrideAddress.isEmpty() ? ownAddress : overrideAddress;
    }

    private String describeTarget() {
        return overrideAddress.isEmpty() ? "" : " (override; framework reports " + ownAddress + ")";
    }

    private static String value(String text) {
        return text == null ? "" : text.trim();
    }

    private WifiP2pManager.ActionListener action(String label) {
        return new WifiP2pManager.ActionListener() {
            @Override
            public void onSuccess() {
                log(label + ": success");
            }

            @Override
            public void onFailure(int reason) {
                log(label + ": failed " + reasonName(reason));
            }
        };
    }

    private static String info(WifiP2pInfo info) {
        if (info == null) {
            return "null";
        }
        return "groupFormed=" + info.groupFormed + " isGroupOwner=" + info.isGroupOwner + " owner=" + info.groupOwnerAddress;
    }

    private static String reasonName(int reason) {
        switch (reason) {
            case WifiP2pManager.ERROR:
                return "ERROR";
            case WifiP2pManager.P2P_UNSUPPORTED:
                return "P2P_UNSUPPORTED";
            case WifiP2pManager.BUSY:
                return "BUSY";
            default:
                return "reason " + reason;
        }
    }

    private void log(String line) {
        String stamped = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date()) + "  " + line;
        Log.i(TAG, line);
        transcript.append(stamped).append('\n');
        if (output != null) {
            output.appendLine(stamped);
        }
    }

    private void writeTranscript() {
        try {
            File dir = getExternalFilesDir(null);
            if (dir == null) {
                return;
            }
            File file = new File(dir, "result.txt");
            try (Writer writer = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
                writer.write(transcript.toString());
            }
            log("wrote " + file);
        } catch (Exception exc) {
            log("write failed: " + exc);
        }
    }
}
