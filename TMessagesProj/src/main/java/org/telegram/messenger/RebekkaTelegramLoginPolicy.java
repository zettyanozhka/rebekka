package org.telegram.messenger;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

/** Pure validation policy. No Android state, network, identity claims or secrets. */
public final class RebekkaTelegramLoginPolicy {
    public static final String ORIGIN = "https://rebekka.zettiks.ru";
    public static final String CALLBACK = ORIGIN + "/api/app/telegram-login/callback";
    public static final String SCOPE = "shared_profiles:write";
    public static final long MAX_SESSION_SECONDS = 30L * 86400;
    public static final long MAX_PENDING_MILLIS = 600_000;

    private RebekkaTelegramLoginPolicy() { }

    public static boolean opaque43(String value) {
        return value != null && value.matches("[A-Za-z0-9_-]{43}")
                && "AEIMQUYcgkosw048".indexOf(value.charAt(42)) >= 0;
    }

    public static boolean account(String value) {
        return value != null && value.matches("[1-9][0-9]{0,15}");
    }

    public static boolean same(String left, String right) {
        return left != null && right != null && MessageDigest.isEqual(
                left.getBytes(StandardCharsets.US_ASCII), right.getBytes(StandardCharsets.US_ASCII));
    }

    public static String authorizationUrl(String raw) {
        try {
            if (raw == null || raw.length() > 4096) return null;
            URI url = new URI(raw);
            if (!"https".equals(url.getScheme()) || !"oauth.telegram.org".equals(url.getRawAuthority())
                    || !"/auth".equals(url.getRawPath()) || url.getRawFragment() != null) return null;
            Map<String, String> query = query(url.getRawQuery(), true);
            if (query == null || query.size() != 8 || !accountClient(query.get("client_id"))
                    || !CALLBACK.equals(query.get("redirect_uri")) || !"code".equals(query.get("response_type"))
                    || !"openid profile".equals(query.get("scope")) || !"S256".equals(query.get("code_challenge_method"))
                    || !opaque43(query.get("state")) || !opaque43(query.get("nonce"))
                    || !opaque43(query.get("code_challenge"))) return null;
            return raw;
        } catch (Exception ignored) { return null; }
    }

    private static boolean accountClient(String value) {
        return value != null && value.matches("[1-9][0-9]{0,19}");
    }

    public static final class Callback {
        public final String transactionId, code;
        public final boolean failed;
        private Callback(String transactionId, String code, boolean failed) {
            this.transactionId = transactionId; this.code = code; this.failed = failed;
        }
    }

    /** Exactly the one-use handoff; never accepts ID tokens, identities, URLs or extras. */
    public static Callback callback(String raw) {
        try {
            if (raw == null || raw.length() > 256) return null;
            URI url = new URI(raw);
            if (!"rebekkalogin".equals(url.getScheme()) || !"callback".equals(url.getRawAuthority())
                    || !"".equals(url.getRawPath()) || url.getRawFragment() != null) return null;
            Map<String, String> values = query(url.getRawQuery(), false);
            if (values == null || values.size() != 2 || !opaque43(values.get("transaction_id"))) return null;
            if (values.containsKey("code") && opaque43(values.get("code"))) {
                return new Callback(values.get("transaction_id"), values.get("code"), false);
            }
            if ("login_failed".equals(values.get("error"))) {
                return new Callback(values.get("transaction_id"), null, true);
            }
            return null;
        } catch (Exception ignored) { return null; }
    }

    private static Map<String, String> query(String value, boolean decode) throws Exception {
        if (value == null || value.length() == 0) return null;
        Map<String, String> result = new HashMap<>();
        for (String item : value.split("&", -1)) {
            int separator = item.indexOf('=');
            if (separator < 1 || item.indexOf('=', separator + 1) >= 0) return null;
            String key = item.substring(0, separator), content = item.substring(separator + 1);
            if (decode) {
                key = URLDecoder.decode(key, "UTF-8");
                content = URLDecoder.decode(content, "UTF-8");
            } else if (!key.matches("[a-z_]+") || !content.matches("[A-Za-z0-9_-]+")) return null;
            if (result.put(key, content) != null) return null;
        }
        return result;
    }

    public static boolean pendingTime(long createdWall, long deadlineWall, long createdElapsed,
                                      long nowWall, long nowElapsed) {
        return createdWall > 0 && createdElapsed >= 0 && deadlineWall > createdWall
                && deadlineWall - createdWall <= MAX_PENDING_MILLIS
                && nowWall >= createdWall - 30_000 && nowWall < deadlineWall
                && nowElapsed >= createdElapsed && nowElapsed - createdElapsed < MAX_PENDING_MILLIS;
    }

    public static boolean sessionTime(long issued, long expiry, long now) {
        return issued > 0 && expiry > issued && expiry - issued <= MAX_SESSION_SECONDS * 1000
                && now >= issued - 30_000 && now < expiry;
    }
}
