package com.djjproject.a11ymcp;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import java.net.InetAddress;

/**
 * Discovers local Android Wireless Debugging mDNS services:
 * _adb-tls-pairing._tcp. and _adb-tls-connect._tcp.
 */
public final class WadbDiscovery {
    public static final String SERVICE_PAIRING = "_adb-tls-pairing._tcp.";
    public static final String SERVICE_CONNECT = "_adb-tls-connect._tcp.";

    public interface Callback {
        void onServiceResolved(String serviceType, String host, int port);
    }

    private final NsdManager nsd;
    private NsdManager.DiscoveryListener pairingListener;
    private NsdManager.DiscoveryListener connectListener;

    public WadbDiscovery(Context ctx) {
        this.nsd = (NsdManager) ctx.getApplicationContext().getSystemService(Context.NSD_SERVICE);
    }

    public synchronized void startPairingDiscovery(Callback cb) {
        stopPairingDiscovery();
        if (nsd == null) return;
        pairingListener = createDiscoveryListener(SERVICE_PAIRING, cb);
        try {
            nsd.discoverServices(SERVICE_PAIRING, NsdManager.PROTOCOL_DNS_SD, pairingListener);
        } catch (Throwable ignored) {
        }
    }

    public synchronized void stopPairingDiscovery() {
        if (nsd != null && pairingListener != null) {
            try {
                nsd.stopServiceDiscovery(pairingListener);
            } catch (Throwable ignored) {
            }
            pairingListener = null;
        }
    }

    public synchronized void startConnectDiscovery(Callback cb) {
        stopConnectDiscovery();
        if (nsd == null) return;
        connectListener = createDiscoveryListener(SERVICE_CONNECT, cb);
        try {
            nsd.discoverServices(SERVICE_CONNECT, NsdManager.PROTOCOL_DNS_SD, connectListener);
        } catch (Throwable ignored) {
        }
    }

    public synchronized void stopConnectDiscovery() {
        if (nsd != null && connectListener != null) {
            try {
                nsd.stopServiceDiscovery(connectListener);
            } catch (Throwable ignored) {
            }
            connectListener = null;
        }
    }

    private NsdManager.DiscoveryListener createDiscoveryListener(String type, Callback cb) {
        return new NsdManager.DiscoveryListener() {
            @Override
            public void onDiscoveryStarted(String regType) {
            }

            @Override
            public void onServiceFound(NsdServiceInfo serviceInfo) {
                if (nsd == null) return;
                try {
                    nsd.resolveService(serviceInfo, new NsdManager.ResolveListener() {
                        @Override
                        public void onResolveFailed(NsdServiceInfo si, int errorCode) {
                        }

                        @Override
                        public void onServiceResolved(NsdServiceInfo si) {
                            InetAddress host = si.getHost();
                            int port = si.getPort();
                            if (port > 0 && cb != null) {
                                String addr = host != null ? host.getHostAddress() : "127.0.0.1";
                                cb.onServiceResolved(type, addr, port);
                            }
                        }
                    });
                } catch (Throwable ignored) {
                }
            }

            @Override
            public void onServiceLost(NsdServiceInfo serviceInfo) {
            }

            @Override
            public void onDiscoveryStopped(String serviceType) {
            }

            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {
            }
        };
    }
}
