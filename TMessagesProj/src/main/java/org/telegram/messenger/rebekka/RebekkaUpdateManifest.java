package org.telegram.messenger.rebekka;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.net.URI;
import java.util.Locale;

/** Bounded, identity-free release metadata. No Android or account state is read here. */
public final class RebekkaUpdateManifest {
    public static final String PACKAGE_NAME = "app.rebekka.messenger.web";
    public static final String MANIFEST_URL = "https://download.zettiks.ru:8444/rebekka/latest.json";
    public static final String MIRROR_MANIFEST_URL = "https://rebekkagram.ru:8444/rebekka/latest.json";
    public static final int MAX_RESPONSE_BYTES = 16384;
    public static final long CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L;
    public static final long RETRY_INTERVAL_MS = 15 * 60 * 1000L;
    public static final long MAX_IMAGE_BYTES = 8 * 1024 * 1024L;
    public static final long MAX_VIDEO_BYTES = 25 * 1024 * 1024L;

    public final long versionCode;
    public final String versionName;
    public final String apkUrl;
    public final String sha256;
    public final long sizeBytes;
    public final String changelog;
    public final Media media;
    /** Only delivered by the separate authenticated device-bound channel, never a public mirror. */
    public final String privateReleaseId;
    public final String customTitle;

    /** Optional presentation only. It never changes the APK URL, version or installation policy. */
    public static final class Media {
        public final String url;
        public final String mime;
        public final long sizeBytes;

        private Media(String url, String mime, long sizeBytes) {
            this.url = url;
            this.mime = mime;
            this.sizeBytes = sizeBytes;
        }
    }

    private RebekkaUpdateManifest(long versionCode, String versionName, String apkUrl,
                                 String sha256, long sizeBytes, String changelog, Media media) {
        this(versionCode, versionName, apkUrl, sha256, sizeBytes, changelog, media, null, null);
    }

    private RebekkaUpdateManifest(long versionCode, String versionName, String apkUrl,
                                 String sha256, long sizeBytes, String changelog, Media media,
                                 String privateReleaseId, String customTitle) {
        this.versionCode = versionCode;
        this.versionName = versionName;
        this.apkUrl = apkUrl;
        this.sha256 = sha256;
        this.sizeBytes = sizeBytes;
        this.changelog = changelog;
        this.media = media;
        this.privateReleaseId = privateReleaseId;
        this.customTitle = customTitle;
    }

    public boolean isPrivate() { return privateReleaseId != null; }

    /** Persist only bounded anonymous release metadata, never account or device data. */
    public String toJson() {
        try {
            JSONObject value = new JSONObject().put("schema", 1).put("package_name", PACKAGE_NAME)
                    .put("version_code", versionCode).put("version_name", versionName)
                    .put("apk_url", apkUrl).put("sha256", sha256).put("size_bytes", sizeBytes)
                    .put("changelog", changelog);
            if (media != null) value.put("media", new JSONObject().put("url", media.url)
                    .put("mime", media.mime).put("size_bytes", media.sizeBytes));
            if (isPrivate()) value.put("private_release_id", privateReleaseId).put("custom_title", customTitle);
            return value.toString();
        } catch (Exception ignored) { return ""; }
    }

    public static RebekkaUpdateManifest parse(String json) throws Exception {
        if (json == null || json.length() == 0 || json.length() > MAX_RESPONSE_BYTES) invalid();
        JSONTokener input = new JSONTokener(json);
        Object root = input.nextValue();
        if (!(root instanceof JSONObject) || input.nextClean() != 0) invalid();
        JSONObject value = (JSONObject) root;
        if (number(value, "schema") != 1 || !PACKAGE_NAME.equals(string(value, "package_name"))) invalid();
        long code = number(value, "version_code");
        long size = number(value, "size_bytes");
        String name = string(value, "version_name");
        String url = string(value, "apk_url");
        String digest = string(value, "sha256");
        String notes = string(value, "changelog").replace("\r\n", "\n");
        String privateId = null, title = null;
        if (value.has("private_release_id")) {
            privateId = string(value, "private_release_id");
            title = string(value, "custom_title");
            if (!privateId.matches("[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")
                    || title.trim().isEmpty() || title.length() > 120) invalid();
            for (int i = 0; i < title.length(); i++) {
                char c = title.charAt(i);
                if (Character.isISOControl(c) || (c >= 0x202a && c <= 0x202e) || (c >= 0x2066 && c <= 0x2069)) invalid();
                if (Character.isHighSurrogate(c)) {
                    if (++i >= title.length() || !Character.isLowSurrogate(title.charAt(i))) invalid();
                } else if (Character.isLowSurrogate(c)) invalid();
            }
            if (!isPrivateApkUrl(url, privateId) || value.has("media")) invalid();
        } else if (value.has("custom_title")) invalid();
        if (code <= 0 || code > Integer.MAX_VALUE || size < 1024 || size > 512 * 1024 * 1024L
                || !name.matches("[A-Za-z0-9][A-Za-z0-9._+ -]{0,63}")
                || !digest.matches("[A-Fa-f0-9]{64}") || !(privateId == null ? isTrustedApkUrl(url) : isPrivateApkUrl(url, privateId))
                || notes.trim().isEmpty() || notes.length() > 4000) invalid();
        for (int i = 0; i < notes.length(); i++) {
            char ch = notes.charAt(i);
            if ((Character.isISOControl(ch) && ch != '\n' && ch != '\t')
                    || (ch >= '\u202a' && ch <= '\u202e') || (ch >= '\u2066' && ch <= '\u2069')) invalid();
            if (Character.isHighSurrogate(ch)) {
                if (++i >= notes.length() || !Character.isLowSurrogate(notes.charAt(i))) invalid();
            } else if (Character.isLowSurrogate(ch)) invalid();
        }
        Media media = null;
        if (value.has("media") && !value.isNull("media")) {
            Object candidate = value.get("media");
            if (!(candidate instanceof JSONObject)) invalid();
            JSONObject asset = (JSONObject) candidate;
            String mediaUrl = string(asset, "url");
            String mime = string(asset, "mime");
            long bytes = number(asset, "size_bytes");
            if (!isTrustedMediaUrl(mediaUrl, mime) || bytes <= 0
                    || bytes > ("video/mp4".equals(mime) ? MAX_VIDEO_BYTES : MAX_IMAGE_BYTES)) invalid();
            media = new Media(mediaUrl, mime, bytes);
        }
        return new RebekkaUpdateManifest(code, name, url, digest.toLowerCase(Locale.US), size, notes, media, privateId, title);
    }

    public static boolean isPrivateApkUrl(String url, String id) {
        return id != null && id.matches("[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")
                && ("https://rebekka.zettiks.ru/api/app/private-updates/" + id + "/apk").equals(url);
    }

    public static boolean isTrustedApkUrl(String value) {
        try {
            URI url = trustedUri(value);
            return url != null && url.getRawPath() != null
                    && url.getRawPath().matches("/rebekka/releases/Rebekka-[A-Za-z0-9][A-Za-z0-9._-]{0,79}\\.apk");
        } catch (Exception ignored) { return false; }
    }

    /** Only the two exact immutable release origins; no credentials or remote embeds. */
    public static boolean isTrustedMediaUrl(String value, String mime) {
        if (value == null || value.length() > 256 || mime == null) return false;
        String extension;
        if ("image/png".equals(mime)) extension = "png";
        else if ("image/jpeg".equals(mime)) extension = "jpg";
        else if ("image/webp".equals(mime)) extension = "webp";
        else if ("video/mp4".equals(mime)) extension = "mp4";
        else return false;
        try {
            URI url = trustedUri(value);
            return url != null && url.getRawPath() != null
                    && url.getRawPath().matches("/rebekka/releases/Rebekka-[A-Za-z0-9][A-Za-z0-9._-]{0,79}\\." + extension);
        } catch (Exception ignored) { return false; }
    }

    public static boolean isTrustedManifestUrl(String value) {
        return MANIFEST_URL.equals(value) || MIRROR_MANIFEST_URL.equals(value);
    }

    private static URI trustedUri(String value) throws Exception {
        if (value == null || value.length() > 256) return null;
        URI url = new URI(value);
        String host = url.getHost();
        if (!"https".equals(url.getScheme())
                || !("download.zettiks.ru".equals(host) || "rebekkagram.ru".equals(host))
                || url.getPort() != 8444 || !(host + ":8444").equals(url.getRawAuthority())
                || url.getRawUserInfo() != null || url.getRawQuery() != null || url.getRawFragment() != null) return null;
        return url;
    }

    /** Preserve immutable paths/hash/size when a known mirror delivered a release successfully. */
    RebekkaUpdateManifest atManifestOrigin(String manifestUrl) {
        if (!isTrustedManifestUrl(manifestUrl)) throw new IllegalArgumentException("Untrusted release origin");
        String origin = manifestUrl.substring(0, manifestUrl.length() - "/rebekka/latest.json".length());
        try {
            String apk = origin + new URI(apkUrl).getRawPath();
            Media artwork = media == null ? null : new Media(origin + new URI(media.url).getRawPath(), media.mime, media.sizeBytes);
            if (!isTrustedApkUrl(apk) || (artwork != null && !isTrustedMediaUrl(artwork.url, artwork.mime))) invalid();
            return new RebekkaUpdateManifest(versionCode, versionName, apk, sha256, sizeBytes, changelog, artwork);
        } catch (Exception invalidOrigin) { throw new IllegalArgumentException("Invalid release origin"); }
    }

    /** lastVersion is session-local: Later suppresses only this launch, never a later launch/day. */
    public static boolean shouldPrompt(long candidate, long installed, long shownThisLaunch, boolean manual) {
        if (candidate <= installed || installed <= 0 || candidate > Integer.MAX_VALUE) return false;
        return manual || candidate > shownThisLaunch;
    }

    /** Kept for existing reflective clients; callers must pass a launch-local lastVersion. */
    public static boolean shouldPrompt(long candidate, long installed, long lastVersion,
                                       long lastAt, long now, boolean manual) {
        return shouldPrompt(candidate, installed, lastVersion, manual);
    }

    /** Invalid/far-future persisted clocks cannot suppress checks forever. */
    public static boolean checkDue(long nextAt, long now) {
        return nextAt <= 0 || now >= nextAt || nextAt - now > CHECK_INTERVAL_MS;
    }

    private static long number(JSONObject value, String key) throws Exception {
        Object candidate = value.get(key);
        if (!(candidate instanceof Integer) && !(candidate instanceof Long)) invalid();
        return ((Number) candidate).longValue();
    }

    private static String string(JSONObject value, String key) throws Exception {
        Object candidate = value.get(key);
        if (!(candidate instanceof String)) invalid();
        return (String) candidate;
    }

    private static void invalid() {
        throw new IllegalArgumentException("Invalid release metadata");
    }
}
