package com.agy.host;

import android.content.Context;
import android.system.Os;
import android.system.StructStat;

import com.agy.core.CoreRuntimeState;
import com.agy.oauth.OAuthTokenStore;
import com.agy.runtime.RuntimePaths;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Lightweight loopback ConnectRPC client for Companion Host Mode.
 * Queries {@code LanguageServerService} directly on {@code 127.0.0.1:<httpsPort>}
 * using the in-memory per-boot CSRF token without instantiating a WebView.
 *
 * <p>{@code language_server} generates a fresh ephemeral self-signed X.509
 * certificate ({@code CN=localhost}, {@code SAN=127.0.0.1}) in memory on each
 * boot, so {@link HttpsURLConnection} uses a dedicated loopback-only
 * {@link SSLSocketFactory} verifying validity dates and localhost/127.0.0.1
 * identity exclusively on {@code 127.0.0.1:<CoreRuntimeState.httpsPort>}.</p>
 *
 * <p>Security invariant: never writes CSRF tokens, pairing codes, or QR secrets to logs.</p>
 */
public final class HostRpcClient {

    private static final String SERVICE_PREFIX =
            "/exa.language_server_pb.LanguageServerService/";

    private static volatile SSLSocketFactory loopbackSslFactory;
    private static final HostnameVerifier LOOPBACK_HOSTNAME_VERIFIER =
            (hostname, session) -> "127.0.0.1".equals(hostname) || "localhost".equalsIgnoreCase(hostname);

    /** Cached account metadata per core readyGeneration to avoid redundant 2s auth RPC polling. */
    private static volatile int cachedAccountGeneration = -1;
    private static volatile long cachedAccountFetchedAtMs = 0L;
    private static volatile String cachedAccountEmail = "";
    private static volatile String cachedAccountPlan = "";
    private static volatile int cachedCorePid = 0;

    private static final long ACCOUNT_CACHE_TTL_MS = 60_000L;

    private HostRpcClient() {
    }

    public static final class HostSnapshot {
        public boolean serviceRunning;
        public boolean coreReady;
        public boolean remoteEnabledSetting;
        public boolean remoteEnabledRpc;
        public boolean tunnelConnected;
        public boolean tunnelConnecting;
        public boolean webRtcActive;
        public boolean signedIn;
        public boolean hostPairingEnabled;
        public String accountEmail = "";
        public String accountPlan = "";
        public String hostname = "";
        public String instanceId = "";
        public String companionOrigin = "https://antigravity.google.com";
        public String coreError = null;
        public boolean coreRestarting = false;
        public int engineRssMb = 0;
    }

    public static final class PairingSnapshot {
        public boolean ok;
        public boolean pairingRequired;
        public String pairingCode = "";
        public String companionOrigin = "https://antigravity.google.com";
        public String instanceId = "";
        public String error = "";
    }

    public static void invalidateAccountCache() {
        cachedAccountGeneration = -1;
        cachedAccountFetchedAtMs = 0L;
        cachedAccountEmail = "";
        cachedAccountPlan = "";
    }

    public static HostSnapshot querySnapshot(Context context) {
        HostSnapshot snap = new HostSnapshot();
        snap.serviceRunning = CoreRuntimeState.serviceRunning;
        snap.coreReady = CoreRuntimeState.serverUrl != null;
        snap.coreError = CoreRuntimeState.lastError;
        snap.coreRestarting = CoreRuntimeState.restarting;
        snap.remoteEnabledSetting = HostModePrefs.isRemoteControlEnabled(context);
        snap.hostname = HostModePrefs.getRemoteControlHostname(context);
        snap.signedIn = OAuthTokenStore.hasToken(context);
        snap.tunnelConnected = CoreRuntimeState.remoteTunnelConnected;
        snap.tunnelConnecting = CoreRuntimeState.remoteTunnelConnecting;
        snap.webRtcActive = CoreRuntimeState.remoteWebRtcActive;
        snap.engineRssMb = measureCoreRssMb();

        if (!snap.coreReady) {
            return snap;
        }

        int gen = CoreRuntimeState.readyGeneration;
        long now = System.currentTimeMillis();
        boolean cacheValid = snap.signedIn
                && gen == cachedAccountGeneration
                && !cachedAccountEmail.isEmpty()
                && (now - cachedAccountFetchedAtMs) < ACCOUNT_CACHE_TTL_MS;

        if (cacheValid) {
            snap.accountEmail = cachedAccountEmail;
            snap.accountPlan = cachedAccountPlan;
        } else {
            refreshAccountMetadata(snap, gen, now);
        }

        try {
            JSONObject rcResp = postUnary("GetRemoteControlInfo", new JSONObject(), 3000);
            if (rcResp != null) {
                snap.remoteEnabledRpc = rcResp.optBoolean("enabled", snap.remoteEnabledSetting);
                snap.hostPairingEnabled = rcResp.optBoolean("hostPairingEnabled", false);
                String inst = rcResp.optString("instanceId", "").trim();
                if (!inst.isEmpty()) {
                    snap.instanceId = inst;
                }
                String origin = rcResp.optString("companionOrigin", "").trim();
                if (!origin.isEmpty()) {
                    snap.companionOrigin = origin;
                }
            }
        } catch (Throwable ignored) {
        }

        if (!snap.remoteEnabledSetting || !snap.signedIn) {
            snap.tunnelConnected = false;
            snap.tunnelConnecting = false;
            snap.webRtcActive = false;
        }
        return snap;
    }

    private static void refreshAccountMetadata(HostSnapshot snap, int gen, long now) {
        try {
            JSONObject authResp = postUnary("GetAuthStatus", new JSONObject(), 3000);
            if (authResp != null) {
                JSONObject ar = authResp.optJSONObject("authResult");
                if (ar != null && ar.has("hasValidAuth")) {
                    snap.signedIn = ar.optBoolean("hasValidAuth", snap.signedIn);
                }
            }
        } catch (Throwable ignored) {
        }

        if (!snap.signedIn) {
            invalidateAccountCache();
            return;
        }

        try {
            JSONObject usResp = postUnary("GetUserStatus", new JSONObject(), 3000);
            if (usResp != null) {
                JSONObject us = usResp.optJSONObject("userStatus");
                if (us != null) {
                    String email = us.optString("email", "").trim();
                    if (email.isEmpty()) {
                        email = us.optString("name", "").trim();
                    }
                    String plan = "";
                    JSONObject tier = us.optJSONObject("userTier");
                    if (tier != null) {
                        plan = tier.optString("name", "").trim();
                    }
                    if (!email.isEmpty()) {
                        snap.accountEmail = email;
                        snap.accountPlan = plan;
                        cachedAccountEmail = email;
                        cachedAccountPlan = plan;
                        cachedAccountGeneration = gen;
                        cachedAccountFetchedAtMs = now;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Triggers the core's standalone browser OAuth login session. OpenUrlWatcher
     * automatically opens the emitted Google OAuth URL in a Chrome Custom Tab.
     */
    public static void triggerBrowserLoginAsync(final Runnable onComplete) {
        Thread t = new Thread(() -> {
            try {
                invalidateAccountCache();
                JSONObject req = new JSONObject();
                req.put("unified", true);
                req.put("enableBusinessLogin", true);
                postUnary("Login", req, 180_000);
            } catch (Throwable ignored) {
            } finally {
                invalidateAccountCache();
                if (onComplete != null) {
                    onComplete.run();
                }
            }
        }, "AgyHostOAuthLogin");
        t.setDaemon(true);
        t.start();
    }

    /** Requests a short-lived pairing code when required by Workspace/Enterprise accounts. */
    public static PairingSnapshot mintPairingSecret() {
        PairingSnapshot out = new PairingSnapshot();
        try {
            JSONObject resp = postUnary("MintRemoteControlPairingSecret", new JSONObject(), 8000);
            if (resp == null) {
                out.ok = false;
                out.error = "No response from local engine";
                return out;
            }
            out.ok = true;
            out.pairingRequired = resp.optBoolean("pairingRequired", false);
            out.pairingCode = resp.optString("pairingCode", "").trim();
            String origin = resp.optString("companionOrigin", "").trim();
            if (!origin.isEmpty()) {
                out.companionOrigin = origin;
            }
            out.instanceId = resp.optString("instanceId", "").trim();
            return out;
        } catch (Throwable t) {
            out.ok = false;
            out.error = t.getMessage() != null ? t.getMessage() : "Pairing request failed";
            return out;
        }
    }

    private static SSLSocketFactory getLoopbackSslFactory() throws Exception {
        SSLSocketFactory existing = loopbackSslFactory;
        if (existing != null) {
            return existing;
        }
        synchronized (HostRpcClient.class) {
            if (loopbackSslFactory != null) {
                return loopbackSslFactory;
            }
            TrustManager tm = new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType)
                        throws CertificateException {
                    throw new CertificateException("Client auth unsupported");
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType)
                        throws CertificateException {
                    if (chain == null || chain.length == 0 || chain[0] == null) {
                        throw new CertificateException("Empty loopback certificate chain");
                    }
                    X509Certificate leaf = chain[0];
                    leaf.checkValidity();
                    if (!matchesLoopbackIdentity(leaf)) {
                        throw new CertificateException("Certificate does not match localhost/127.0.0.1");
                    }
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            };
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{tm}, new SecureRandom());
            loopbackSslFactory = ctx.getSocketFactory();
            return loopbackSslFactory;
        }
    }

    private static boolean matchesLoopbackIdentity(X509Certificate cert) {
        try {
            Collection<List<?>> sans = cert.getSubjectAlternativeNames();
            if (sans != null) {
                for (List<?> item : sans) {
                    if (item == null || item.size() < 2) continue;
                    Object valObj = item.get(1);
                    if (valObj != null) {
                        String val = String.valueOf(valObj).trim().toLowerCase(Locale.US);
                        if ("localhost".equals(val) || "127.0.0.1".equals(val)) {
                            return true;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        String dn = cert.getSubjectX500Principal() != null
                ? cert.getSubjectX500Principal().getName() : "";
        return dn != null && dn.toLowerCase(Locale.US).contains("cn=localhost");
    }

    private static JSONObject postUnary(String method, JSONObject body, int readTimeoutMs) throws Exception {
        int port = CoreRuntimeState.httpsPort;
        String csrf = CoreRuntimeState.csrfToken;
        if (port <= 0 || csrf == null || csrf.isEmpty()) {
            return null;
        }
        URL url = new URL("https://127.0.0.1:" + port + SERVICE_PREFIX + method);
        if (!"127.0.0.1".equals(url.getHost()) || url.getPort() != port) {
            throw new SecurityException("HostRpcClient strictly restricted to 127.0.0.1:<enginePort>");
        }
        HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
        conn.setSSLSocketFactory(getLoopbackSslFactory());
        conn.setHostnameVerifier(LOOPBACK_HOSTNAME_VERIFIER);
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(2500);
        conn.setReadTimeout(readTimeoutMs);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("Connect-Protocol-Version", "1");
        conn.setRequestProperty("x-codeium-csrf-token", csrf);

        byte[] payload = (body != null ? body.toString() : "{}").getBytes(StandardCharsets.UTF_8);
        conn.setFixedLengthStreamingMode(payload.length);
        try {
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }
            int status = conn.getResponseCode();
            InputStream stream = (status >= 200 && status < 300)
                    ? conn.getInputStream() : conn.getErrorStream();
            if (stream == null) {
                return null;
            }
            byte[] respBytes;
            try (InputStream in = stream;
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                    if (bos.size() > 512 * 1024) break;
                }
                respBytes = bos.toByteArray();
            }
            if (status < 200 || status >= 300) {
                return null;
            }
            String txt = new String(respBytes, StandardCharsets.UTF_8).trim();
            return txt.isEmpty() ? new JSONObject() : new JSONObject(txt);
        } finally {
            conn.disconnect();
        }
    }

    private static int measureCoreRssMb() {
        try {
            int fastPid = CoreRuntimeState.corePid;
            if (fastPid <= 0) {
                fastPid = cachedCorePid;
            }
            if (fastPid > 1) {
                int rss = readPidRssMbIfCore(fastPid);
                if (rss > 0) {
                    cachedCorePid = fastPid;
                    return rss;
                }
                cachedCorePid = 0;
            }

            int myUid = Os.getuid();
            int myPid = Os.getpid();
            File proc = new File("/proc");
            String[] entries = proc.list();
            if (entries == null) return 0;
            for (String e : entries) {
                if (e == null || e.isEmpty() || !Character.isDigit(e.charAt(0))) continue;
                int pid;
                try {
                    pid = Integer.parseInt(e);
                } catch (NumberFormatException nfe) {
                    continue;
                }
                if (pid <= 1 || pid == myPid) continue;
                File pidDir = new File(proc, e);
                try {
                    StructStat st = Os.stat(pidDir.getAbsolutePath());
                    if (st == null || st.st_uid != myUid) continue;
                } catch (Throwable ignored) {
                    continue;
                }
                int rss = readPidRssMbIfCore(pid);
                if (rss > 0) {
                    cachedCorePid = pid;
                    return rss;
                }
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private static int readPidRssMbIfCore(int pid) {
        File pidDir = new File("/proc/" + pid);
        if (!pidDir.isDirectory()) {
            return 0;
        }
        String cmd = readSmallAscii(new File(pidDir, "cmdline"), 1024);
        if (!cmd.contains(RuntimePaths.CORE_NAME)) {
            return 0;
        }
        String status = readSmallAscii(new File(pidDir, "status"), 4096);
        int idx = status.indexOf("VmRSS:");
        if (idx >= 0) {
            int nl = status.indexOf('\n', idx);
            String line = (nl >= 0 ? status.substring(idx + 6, nl) : status.substring(idx + 6)).trim();
            String[] parts = line.split("\\s+");
            if (parts.length > 0) {
                try {
                    long kb = Long.parseLong(parts[0]);
                    return (int) Math.max(1L, (kb + 512L) / 1024L);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return 0;
    }

    private static String readSmallAscii(File file, int maxBytes) {
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                for (int i = 0; i < n; i++) {
                    if (buf[i] == 0) buf[i] = ' ';
                }
                bos.write(buf, 0, n);
                if (bos.size() >= maxBytes) break;
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return "";
        }
    }
}
