package com.agy.core;

import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.URL;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import javax.net.ssl.HttpsURLConnection;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Verify SIWC ID tokens locally. Never resolve a key URL supplied by a token. */
final class ChatGptIdentity {
    private static final String ISSUER = "https://auth.openai.com";

    private static byte[] decode(String s) {
        require(s.matches("[a-zA-Z0-9_-]+"));
        return Base64.decode(s, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    private static void require(boolean ok) {
        if (!ok) throw new SecurityException("Invalid ChatGPT identity");
    }

    static JSONObject verify(String jwt, String clientId, String nonce) throws Exception {
        HttpsURLConnection conn = (HttpsURLConnection) new URL(ISSUER + "/.well-known/jwks.json").openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setUseCaches(false);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);
        try {
            require(conn.getResponseCode() == 200);
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                for (int n; (n = in.read(buf)) != -1;) {
                    require(out.size() + n <= 262144);
                    out.write(buf, 0, n);
                }
                JSONArray keys = new JSONObject(out.toString("UTF-8")).getJSONArray("keys");
                return verifyWithKeys(jwt, clientId, nonce, keys);
            }
        } finally { conn.disconnect(); }
    }

    static JSONObject verifyWithKeys(String jwt, String clientId, String nonce, JSONArray keys) throws Exception {
        require(jwt.length() <= 65536 && !clientId.isEmpty() && !nonce.isEmpty());
        String[] parts = jwt.split("\\.", -1);
        require(parts.length == 3);
        JSONObject header = new JSONObject(new String(decode(parts[0]), UTF_8));
        String kid = header.getString("kid");
        require(!kid.isEmpty() && "RS256".equals(header.opt("alg")) && !header.has("crit"));
        PublicKey selected = null;
        for (int i = 0; i < keys.length(); i++) {
            JSONObject k = keys.getJSONObject(i);
            if (!kid.equals(k.opt("kid"))) continue;
            require(selected == null && "RSA".equals(k.opt("kty"))
                    && "RS256".equals(k.optString("alg", "RS256")) && "sig".equals(k.optString("use", "sig")));
            BigInteger n = new BigInteger(1, decode(k.getString("n")));
            BigInteger e = new BigInteger(1, decode(k.getString("e")));
            require(n.bitLength() >= 2048 && n.bitLength() <= 8192);
            selected = KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(n, e));
        }
        require(selected != null);
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initVerify(selected);
        signature.update((parts[0] + "." + parts[1]).getBytes(US_ASCII));
        require(signature.verify(decode(parts[2])));
        JSONObject claims = new JSONObject(new String(decode(parts[1]), UTF_8));
        long now = System.currentTimeMillis() / 1000;
        long issued = claims.getLong("iat"), expires = claims.getLong("exp");
        JSONArray aud = claims.optJSONArray("aud");
        boolean match = clientId.equals(claims.opt("aud"));
        if (aud != null) {
            for (int i = 0; i < aud.length(); i++) match |= clientId.equals(aud.opt(i));
            if (aud.length() > 1) require(clientId.equals(claims.opt("azp")));
        }
        require(match && (!claims.has("azp") || clientId.equals(claims.opt("azp")))
                && ISSUER.equals(claims.opt("iss")) && nonce.equals(claims.opt("nonce"))
                && claims.opt("sub") instanceof String && !claims.getString("sub").trim().isEmpty()
                && issued > 0 && issued <= now + 5 && expires > issued && expires > now - 5
                && (!claims.has("nbf") || claims.getLong("nbf") <= now + 5));
        return claims;
    }
}
