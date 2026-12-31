package com.agy.core;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import android.util.Base64;

import org.json.JSONObject;

import java.io.*;
import java.net.*;
import java.nio.channels.FileLock;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Single-account native SIWC client. Only action() results cross the JS bridge. */
public final class ChatGptOAuth {
    private static final String AUTH = "https://auth.openai.com";
    private static final String TOKEN = AUTH + "/api/accounts/oauth/token";
    private static final String RESOURCE = "https://api.openai.com/v1";
    private static final String DYNAMIC = "dynamic_agent_client";
    private static final String DIRECT = "chatgpt.tokens.use.direct";
    private static final String SCOPES = "openid profile email offline_access resource.invoke " + DIRECT;
    private static final String ALIAS = "agy.siwc.v1";
    private static final ExecutorService WORK = Executors.newFixedThreadPool(3);
    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor();
    private static final SecureRandom RNG = new SecureRandom();
    // Never perform disk, Keystore or network I/O under the UI state monitor.
    private static final Object UI = new Object();
    private static final Object STORE = new Object();
    private static Attempt attempt;
    private static boolean loading, loggingOut, blocked, canSwitch, incompleteRegistration;
    private static final String WORKSPACE_DENIED = "3p_login_workspace_scope_denied";
    private static String snapshot, error;

    private ChatGptOAuth() {}

    private static String result(String state, String email, String message) {
        try {
            return new JSONObject().put("state", state).put("email", email).put("error", message)
                    .put("hasRegistration", canSwitch).put("incompleteRegistration", incompleteRegistration)
                    .put("operation", "pending".equals(state) ? (attempt == null ? "loading" : "login") : null)
                    .toString();
        } catch (Exception e) { return "{\"state\":\"error\"}"; }
    }

    public static String action(Context context, String op) {
        Context c = context.getApplicationContext();
        synchronized (UI) {
            if ("logout".equals(op)) {
                if (!loggingOut) {
                    cancel();
                    attempt = null; // A committing login already holds STORE; logout runs after it.
                    loggingOut = blocked = true;
                    WORK.execute(() -> logout(c));
                }
            } else if ("cancel".equals(op)) {
                cancel();
                error = null;
            } else if ("login".equals(op) || "login_new".equals(op)) {
                if (!loggingOut && attempt == null) {
                    error = null;
                    Attempt a = new Attempt();
                    attempt = a;
                    WORK.execute(() -> login(c, a, "login_new".equals(op)));
                }
            } else if (!"status".equals(op)) {
                return result("error", null, "Unknown operation");
            }
            if (loggingOut) return "{\"state\":\"pending\",\"operation\":\"logout\"}";
            if (attempt != null) return result("pending", null, null);
            if (error != null) return result("error", null, error);
            if (blocked) return result("signed_out", null, null);
            if (snapshot != null) return snapshot;
            if (!loading) {
                loading = true;
                WORK.execute(() -> {
                    synchronized (STORE) {
                        try { publish(read(c)); }
                        catch (Exception e) {
                            synchronized (UI) { error = "Cannot open ChatGPT account storage"; }
                        } finally { synchronized (UI) { loading = false; } }
                    }
                });
            }
            return result("pending", null, null);
        }
    }

    private static void publish(JSONObject account) {
        synchronized (UI) {
            canSwitch = account.has("client_id") && !account.has("session");
            incompleteRegistration = canSwitch && !account.has("sub");
            snapshot = account.has("session") ? result("signed_in", account.optString("email", null), null)
                    : result("signed_out", null, null);
        }
    }

    private static void cancel() {
        Attempt old = attempt;
        if (old != null && !old.committing) {
            attempt = null;
            TIMER.execute(old::close);
        }
    }

    private static final class Attempt {
        volatile ServerSocket listener;
        volatile Socket peer;
        boolean committing;

        void close() {
            try { if (listener != null) listener.close(); } catch (IOException ignored) {}
            try { if (peer != null) peer.close(); } catch (IOException ignored) {}
        }

        void check() throws IOException {
            synchronized (UI) { if (attempt != this || loggingOut) throw new IOException(); }
        }
    }

    private static String base64(byte[] bytes) {
        return Base64.encodeToString(bytes, Base64.NO_WRAP | Base64.NO_PADDING | Base64.URL_SAFE);
    }

    private static String random() {
        byte[] bytes = new byte[32];
        RNG.nextBytes(bytes);
        return base64(bytes);
    }

    static JSONObject loginAccount(JSONObject saved, boolean newWorkspace) throws Exception {
        if (!newWorkspace) {
            // Unverified registrations (client_id without sub/session) must not be reused across attempts.
            if (saved.has("client_id") && !saved.has("sub") && !saved.has("session")) {
                return new JSONObject().put("host", required(saved, "host"));
            }
            return saved;
        }
        if (saved.has("session") || !saved.has("client_id")) throw new IOException();
        // The host is stable; the issued client and subject belong to the old workspace.
        return new JSONObject().put("host", required(saved, "host"));
    }

    static boolean workspaceDenied(String error, String code) {
        return WORKSPACE_DENIED.equals(error) || WORKSPACE_DENIED.equals(code);
    }

    private static void login(Context c, Attempt a, boolean newWorkspace) {
        String failure = "ChatGPT sign-in failed. Please try again.";
        try {
            JSONObject account;
            synchronized (STORE) {
                a.check();
                account = loginAccount(read(c), newWorkspace);
                if (!account.has("host")) {
                    account.put("host", "urn:uuid:" + UUID.randomUUID());
                    save(c, account);
                }
            }
            String state = random(), nonce = random(), verifier = random();
            String client = account.optString("client_id", DYNAMIC);
            // Choose a dynamic port outside all core and OTG reservations.
            for (int i = 0; i < 16; i++) {
                a.check();
                try {
                    a.listener = new ServerSocket(49152 + RNG.nextInt(16384), 4, InetAddress.getByName("127.0.0.1"));
                    break;
                } catch (BindException busy) { /* try another dynamic port */ }
            }
            if (a.listener == null) throw new BindException();
            String host = "127.0.0.1:" + a.listener.getLocalPort();
            String redirect = "http://" + host + "/auth/callback";
            Uri.Builder uri = Uri.parse(AUTH + "/api/accounts/authorize").buildUpon()
                    .appendQueryParameter("client_id", client)
                    .appendQueryParameter("ext_agent_host_id", account.getString("host"))
                    .appendQueryParameter("response_type", "code").appendQueryParameter("redirect_uri", redirect)
                    .appendQueryParameter("scope", SCOPES).appendQueryParameter("resource", RESOURCE)
                    .appendQueryParameter("state", state).appendQueryParameter("nonce", nonce)
                    .appendQueryParameter("code_challenge_method", "S256")
                    .appendQueryParameter("code_challenge", base64(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(UTF_8))));
            if (DYNAMIC.equals(client)) uri.appendQueryParameter("agent_name_hint", "Antigravity");
            else if (account.has("session")) uri.appendQueryParameter("id_token_hint", account.getJSONObject("session").getString("id_token"));
            a.check();
            c.startActivity(new Intent(Intent.ACTION_VIEW, uri.build()).addCategory(Intent.CATEGORY_BROWSABLE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Map<String,String> query = callback(a, host, state);
            a.check();
            if (workspaceDenied(query.get("error"), query.get("error_code"))) {
                failure = WORKSPACE_DENIED;
                return;
            }
            if (query.containsKey("error") || query.containsKey("error_code")) {
                failure = "ChatGPT authorization was not granted";
                return;
            }
            String issued = query.containsKey("client_id") ? query.get("client_id") : client;
            if (DYNAMIC.equals(issued) || !issued.matches("[a-zA-Z0-9._~-]{1,512}")
                    || (!DYNAMIC.equals(client) && !client.equals(issued))
                    || (query.containsKey("iss") && !AUTH.equals(query.get("iss")))) return;
            String code = query.get("code");
            if (code == null || code.isEmpty()) return;
            Response r = request(TOKEN, "grant_type", "authorization_code", "client_id", issued,
                    "code", code, "code_verifier", verifier, "redirect_uri", redirect, "resource", RESOURCE);
            a.check();
            if (r.status != 200) {
                if (WORKSPACE_DENIED.equals(r.error())) {
                    failure = WORKSPACE_DENIED;
                } else if ("invalid_grant".equals(r.error())) {
                    failure = "ChatGPT authorization code expired. Please try again.";
                }
                return;
            }
            JSONObject tokens = r.json();
            JSONObject session = session(tokens);
            String jwt = required(tokens, "id_token");
            JSONObject claims = ChatGptIdentity.verify(jwt, issued, nonce);
            String subject = required(claims, "sub");
            if (account.has("sub") && !subject.equals(account.getString("sub"))) {
                failure = "The ChatGPT account does not match the saved registration";
                return;
            }
            account.put("client_id", issued).put("sub", subject).put("email", claims.optString("email", null))
                    .put("session", session.put("id_token", jwt));
            synchronized (STORE) {
                synchronized (UI) { a.check(); a.committing = true; }
                save(c, account);
                synchronized (UI) { if (!loggingOut) blocked = false; }
            }
            failure = null;
        } catch (SocketTimeoutException e) {
            failure = "ChatGPT sign-in timed out";
        } catch (Exception ignored) {
            // Exceptions can contain the authorization URL, callback or token response.
        } finally {
            a.close();
            synchronized (UI) {
                if (attempt == a) { attempt = null; if (!loggingOut) error = failure; }
            }
        }
    }

    private static Map<String,String> callback(Attempt a, String host, String state) throws IOException {
        long end = SystemClock.elapsedRealtime() + 300_000;
        try {
            for (int i = 0; i < 64; i++) {
                a.check();
                long remaining = end - SystemClock.elapsedRealtime();
                if (remaining <= 0) break;
                a.listener.setSoTimeout((int) remaining);
                try (Socket s = a.listener.accept()) {
                    a.peer = s;
                    a.check();
                    ScheduledFuture<?> timeout = TIMER.schedule(() -> {
                        try { s.close(); } catch (IOException ignored) {}
                    }, Math.min(3000, Math.max(0, end - SystemClock.elapsedRealtime())), TimeUnit.MILLISECONDS);
                    try {
                        Map<String,String> params = parseCallback(s.getInputStream(), host);
                        if (params == null || !state.equals(params.get("state")) || SystemClock.elapsedRealtime() >= end) continue;
                        try {
                            s.getOutputStream().write(("HTTP/1.1 200 OK\r\nConnection: close\r\nCache-Control: no-store\r\n"
                                    + "Referrer-Policy: no-referrer\r\nContent-Security-Policy: default-src 'none'\r\n"
                                    + "Content-Type: text/plain; charset=utf-8\r\n\r\nReturn to Antigravity to check sign-in status.").getBytes(UTF_8));
                        } catch (IOException ignored) {}
                        return params;
                    } catch (IOException | IllegalArgumentException ignored) {
                        // Ignore incomplete connections, browser preconnects and malformed requests.
                    } finally { timeout.cancel(false); }
                }
            }
            throw new SocketTimeoutException();
        } finally { a.close(); }
    }

    private static Map<String,String> parseCallback(InputStream raw, String host) throws IOException {
        BufferedInputStream in = new BufferedInputStream(raw);
        StringBuilder headers = new StringBuilder();
        while (headers.length() < 16384) {
            int ch = in.read();
            if (ch < 0 || ch > 126 || (ch < 32 && ch != 10 && ch != 13)) return null;
            headers.append((char) ch);
            int n = headers.length();
            if (ch == 10 && n >= 4 && headers.substring(n - 4).equals("\r\n\r\n")) break;
        }
        String text = headers.toString();
        if (!text.endsWith("\r\n\r\n")) return null;
        String[] lines = text.split("\r\n");
        String prefix = "GET /auth/callback?";
        if (lines.length < 2 || !lines[0].startsWith(prefix) || !lines[0].endsWith(" HTTP/1.1")) return null;
        boolean found = false;
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0 || lines[i].startsWith(" ")) return null;
            if (lines[i].substring(0, colon).trim().equalsIgnoreCase("Host")) {
                if (found || !host.equals(lines[i].substring(colon + 1).trim())) return null;
                found = true;
            }
        }
        if (!found) return null;
        String query = lines[0].substring(prefix.length(), lines[0].length() - 9);
        if (query.contains(" ") || query.contains("#")) return null;
        Map<String,String> params = new HashMap<>();
        for (String part : query.split("&")) {
            int eq = part.indexOf('=');
            if (eq <= 0 || params.put(URLDecoder.decode(part.substring(0, eq), "UTF-8"),
                    URLDecoder.decode(part.substring(eq + 1), "UTF-8")) != null) return null;
        }
        return params;
    }

    private static String required(JSONObject obj, String name) throws Exception {
        Object value = obj.opt(name);
        if (!(value instanceof String) || ((String) value).trim().isEmpty()) throw new IOException();
        return (String) value;
    }

    private static JSONObject session(JSONObject tokens) throws Exception {
        String scope = required(tokens, "scope");
        List<String> granted = Arrays.asList(scope.split(" +"));
        long ttl = tokens.getLong("expires_in");
        String access = required(tokens, "access_token");
        if (!"Bearer".equalsIgnoreCase(required(tokens, "token_type")) || !granted.contains(DIRECT)
                || !granted.contains("resource.invoke") || ttl <= 0 || ttl > 86400
                || !access.matches("[!-~]+")) throw new IOException();
        long now = System.currentTimeMillis() / 1000;
        long earliest = tokens.optLong("earliest_refresh_at", 0);
        if (earliest > 100000000000L) earliest /= 1000;
        return new JSONObject().put("access_token", access).put("scope", scope)
                .put("refresh_token", required(tokens, "refresh_token"))
                .put("expires", now + ttl).put("earliest", earliest);
    }

    private static void checkActive() throws IOException {
        synchronized (UI) { if (blocked || loggingOut) throw new IOException(); }
    }

    /** Background threads only. Re-read under lock before spending a rotating refresh token. */
    public static String accessToken(Context c) throws Exception {
        synchronized (STORE) {
            try (FileOutputStream lock = new FileOutputStream(new File(c.getNoBackupFilesDir(), ALIAS + ".lock"), true);
                 FileLock ignored = lock.getChannel().lock()) {
                checkActive();
                JSONObject account = read(c);
                JSONObject old = account.getJSONObject("session");
                long now = System.currentTimeMillis() / 1000;
                if (now + 90 >= old.getLong("expires") && now >= old.optLong("earliest")) {
                    Response r = request(TOKEN, "grant_type", "refresh_token", "client_id", required(account, "client_id"),
                            "refresh_token", required(old, "refresh_token"), "resource", RESOURCE);
                    if (r.status != 200) {
                        switch (r.error()) {
                            case "invalid_grant": case "invalid_refresh_token": case "token_expired":
                            case "refresh_token_expired": case "refresh_token_invalidated": case "refresh_token_reused":
                                account.remove("session");
                                save(c, account);
                                break;
                            case "invalid_client":
                                synchronized (UI) { error = "Invalid ChatGPT client registration"; }
                                break;
                            default:
                                if ((r.status >= 500 || r.status == 429) && old.getLong("expires") > System.currentTimeMillis() / 1000) {
                                    checkActive();
                                    return required(old, "access_token");
                                }
                        }
                        throw new IOException();
                    }
                    JSONObject replacement;
                    try {
                        // A refresh is bound to the original verified grant. Keep only the
                        // previously verified ID token as a hint, not an unverified new JWT.
                        replacement = session(r.json()).put("id_token", required(old, "id_token"));
                    } catch (Exception e) {
                        account.remove("session");
                        save(c, account);
                        throw new IOException();
                    }
                    save(c, account.put("session", replacement));
                    old = replacement;
                }
                checkActive();
                if (old.getLong("expires") <= System.currentTimeMillis() / 1000) throw new IOException();
                return required(old, "access_token");
            } catch (Exception e) {
                throw new IOException("ChatGPT access unavailable. Check your connection or sign in again.");
            }
        }
    }

    private static void logout(Context c) {
        String warning = null;
        synchronized (STORE) {
            try {
                JSONObject account = read(c);
                if (account.has("session")) {
                    if (!revoke(account)) warning = "Signed out locally. Remote revocation was not confirmed. Disconnect the app in ChatGPT Settings.";
                    account.remove("session");
                    save(c, account);
                }
            } catch (Exception e) {
                warning = "Could not clear ChatGPT account storage. Retry sign-out.";
            } finally {
                synchronized (UI) {
                    loggingOut = false;
                    snapshot = result("signed_out", null, null);
                    error = warning;
                }
            }
        }
    }

    private static boolean revoke(JSONObject account) {
        for (int i = 0; i < 3; i++) {
            try {
                if (i > 0) Thread.sleep(500L << (i - 1));
                Response discovery = request(AUTH + "/.well-known/openid-configuration");
                if (discovery.status >= 500) continue;
                if (discovery.status != 200) return false;
                JSONObject config = discovery.json();
                String endpoint = required(config, "revocation_endpoint");
                if (!AUTH.equals(config.optString("issuer")) || !endpoint.startsWith(AUTH + "/")) return false;
                Response r = request(endpoint, "token", required(account.getJSONObject("session"), "refresh_token"),
                        "token_type_hint", "refresh_token", "client_id", required(account, "client_id"));
                if (r.status < 500) return r.status == 200;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception ignored) {}
        }
        return false;
    }

    private static final class Response {
        final int status;
        final String body;
        Response(int status, String body) { this.status = status; this.body = body; }
        JSONObject json() throws Exception { return new JSONObject(body); }
        String error() {
            try {
                JSONObject data = json();
                JSONObject nested = data.optJSONObject("error");
                if (workspaceDenied(data.optString("error_code"), data.optString("code"))
                        || (nested != null && workspaceDenied(nested.optString("error_code"), nested.optString("code"))))
                    return WORKSPACE_DENIED;
                return nested == null ? data.optString("error", data.optString("code")) : nested.optString("code");
            } catch (Exception ignored) { return ""; }
        }
    }

    private static Response request(String url, String... form) throws Exception {
        HttpsURLConnection conn = (HttpsURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(12000);
        conn.setInstanceFollowRedirects(false);
        conn.setUseCaches(false);
        conn.setRequestProperty("Accept", "application/json");
        try {
            if (form.length > 0) {
                StringBuilder body = new StringBuilder();
                for (int i = 0; i < form.length; i += 2) {
                    if (i > 0) body.append('&');
                    body.append(form[i]).append('=').append(URLEncoder.encode(form[i + 1], "UTF-8"));
                }
                byte[] bytes = body.toString().getBytes(UTF_8);
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = conn.getOutputStream()) { out.write(bytes); }
            }
            int status = conn.getResponseCode();
            try (InputStream in = status == 200 ? conn.getInputStream() : conn.getErrorStream()) {
                return new Response(status, in == null ? "" : new String(bounded(in), UTF_8));
            }
        } finally { conn.disconnect(); }
    }

    private static byte[] bounded(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int n; (n = in.read(buffer)) != -1;) {
            if (out.size() + n > 262144) throw new IOException();
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static SecretKey key(boolean create) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey existing = (SecretKey) ks.getKey(ALIAS, null);
        if (existing != null) return existing;
        if (!create) throw new IOException();
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return gen.generateKey();
    }

    private static AtomicFile file(Context c) {
        return new AtomicFile(new File(c.getNoBackupFilesDir(), ALIAS));
    }

    private static JSONObject read(Context c) throws Exception {
        AtomicFile file = file(c);
        byte[] bytes;
        try (InputStream in = file.openRead()) { bytes = bounded(in); }
        catch (FileNotFoundException e) {
            if (file.getBaseFile().exists()) throw e;
            return new JSONObject();
        }
        if (bytes.length < 28) throw new IOException();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, bytes, 0, 12));
        return new JSONObject(new String(cipher.doFinal(bytes, 12, bytes.length - 12), UTF_8));
    }

    private static void save(Context c, JSONObject account) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        byte[] iv = cipher.getIV();
        byte[] encrypted = cipher.doFinal(account.toString().getBytes(UTF_8));
        if (iv.length != 12 || encrypted.length + 12 > 262144) throw new IOException();
        AtomicFile file = file(c);
        FileOutputStream out = file.startWrite();
        try {
            android.system.Os.fchmod(out.getFD(), 0600);
            out.write(iv);
            out.write(encrypted);
            out.getFD().sync();
            file.finishWrite(out);
        } catch (Exception e) {
            file.failWrite(out);
            throw e;
        }
        publish(account);
    }
}
