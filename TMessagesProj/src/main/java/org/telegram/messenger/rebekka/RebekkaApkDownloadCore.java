package org.telegram.messenger.rebekka;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.URI;
import java.security.MessageDigest;
import java.util.Locale;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Bounded, resumable APK transfer. Package-private seams permit tests without widening production trust. */
final class RebekkaApkDownloadCore {
    interface Control {
        boolean cancelled();
        void call(Call call);
        void progress(long bytes);
        default String authorization() throws IOException { return null; }
    }

    static final class Cancelled extends IOException {
        Cancelled() { super("Update download cancelled"); }
    }

    static final class IntegrityFailure extends IOException {
        IntegrityFailure(String message) { super(message); }
    }

    private RebekkaApkDownloadCore() { }

    static File transfer(OkHttpClient client, RebekkaUpdateManifest release, File partial, Control control) throws IOException {
        if (!(release.isPrivate() ? RebekkaUpdateManifest.isPrivateApkUrl(release.apkUrl, release.privateReleaseId)
                : RebekkaUpdateManifest.isTrustedApkUrl(release.apkUrl))) throw new IOException("Untrusted update URL");
        if (partial.length() > release.sizeBytes) removePartial(partial);
        IOException last = null;
        for (String url : release.isPrivate() ? new String[]{release.apkUrl} : origins(release.apkUrl)) {
            checkCancelled(control);
            String authorization = release.isPrivate() ? control.authorization() : null;
            if (release.isPrivate() && (authorization == null || !authorization.matches("Bearer [A-Za-z0-9_-]{32,128}")))
                throw new IOException("Private access unavailable");
            if (partial.isFile() && partial.length() == release.sizeBytes) {
                try {
                    verifyBytes(partial, release, control);
                    control.progress(release.sizeBytes);
                    return partial;
                } catch (IntegrityFailure invalid) {
                    removePartial(partial);
                }
            }
            long offset = partial.isFile() ? partial.length() : 0;
            control.progress(offset);
            Request.Builder builder = new Request.Builder().url(url).get()
                    .header("Accept", "application/vnd.android.package-archive")
                    .header("Accept-Encoding", "identity").header("Cache-Control", "no-cache");
            if (offset > 0) builder.header("Range", "bytes=" + offset + "-");
            if (authorization != null) builder.header("Authorization", authorization);
            Call call = client.newCall(builder.build());
            control.call(call);
            try (Response response = call.execute()) {
                checkCancelled(control);
                if (!url.equals(response.request().url().toString())) throw new IOException("Unexpected update URL");
                if (response.code() == 416 && offset > 0) {
                    // A stale or unsupported range cannot trap every future retry at the same offset.
                    // Complete partials were already SHA-verified above; only our own incomplete file is reset.
                    removePartial(partial);
                    throw new IOException("Update range unavailable");
                }
                ResponseBody body = response.body();
                if (body == null) throw new IOException("Empty update response");
                long start = validateResponse(response.code(), response.header("Content-Range"),
                        response.header("Content-Encoding"), body.contentLength(), offset, release.sizeBytes);
                try (InputStream input = body.byteStream(); RandomAccessFile output = new RandomAccessFile(partial, "rw")) {
                    if (start == 0) output.setLength(0); // A server ignoring Range must replace, never append.
                    output.seek(start);
                    byte[] buffer = new byte[64 * 1024];
                    long count = start;
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        checkCancelled(control);
                        if (read > release.sizeBytes - count) throw new IntegrityFailure("Update exceeds expected size");
                        output.write(buffer, 0, read);
                        count += read;
                        control.progress(count);
                    }
                    checkCancelled(control);
                    output.getFD().sync();
                    if (count != release.sizeBytes) throw new IOException("Incomplete update download");
                }
                verifyBytes(partial, release, control);
                return partial;
            } catch (IOException error) {
                checkCancelled(control);
                last = error;
                if (error instanceof IntegrityFailure) removePartial(partial);
            } finally {
                control.call(null);
            }
        }
        throw last == null ? new IOException("Update unavailable") : last;
    }

    static long validateResponse(int status, String range, String encoding, long contentLength,
                                 long offset, long expectedSize) throws IOException {
        if (expectedSize < 1024 || expectedSize > 512 * 1024 * 1024L || offset < 0 || offset > expectedSize)
            throw new IntegrityFailure("Invalid update size");
        if (encoding != null && !"identity".equalsIgnoreCase(encoding.trim())) throw new IOException("Encoded update response");
        long start;
        if (status == 200) {
            if (range != null) throw new IOException("Unexpected update range");
            start = 0;
        } else if (status == 206) {
            String expectedRange = "bytes " + offset + "-" + (expectedSize - 1) + "/" + expectedSize;
            if (!expectedRange.equals(range)) throw new IOException("Invalid update range");
            start = offset;
        } else {
            throw new IOException("Update HTTP " + status);
        }
        if (contentLength >= 0 && contentLength != expectedSize - start) throw new IOException("Invalid update length");
        return start;
    }

    static String[] origins(String original) throws IOException {
        if (!RebekkaUpdateManifest.isTrustedApkUrl(original)) throw new IOException("Untrusted update URL");
        try {
            URI uri = new URI(original);
            String alternate = ("download.zettiks.ru".equals(uri.getHost()) ? "https://rebekkagram.ru:8444" :
                    "https://download.zettiks.ru:8444") + uri.getRawPath();
            if (!RebekkaUpdateManifest.isTrustedApkUrl(alternate)) throw new IOException("Untrusted update mirror");
            return new String[]{original, alternate};
        } catch (java.net.URISyntaxException error) { throw new IOException("Invalid update URL"); }
    }

    static void verifyBytes(File file, RebekkaUpdateManifest release, Control control) throws IOException {
        checkCancelled(control);
        if (!file.isFile() || file.length() != release.sizeBytes) throw new IntegrityFailure("Invalid update size");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = new FileInputStream(file)) {
                byte[] buffer = new byte[64 * 1024];
                long count = 0;
                int read;
                while ((read = input.read(buffer)) != -1) {
                    checkCancelled(control);
                    count += read;
                    if (count > release.sizeBytes) throw new IntegrityFailure("Update exceeds expected size");
                    digest.update(buffer, 0, read);
                }
                if (count != release.sizeBytes) throw new IntegrityFailure("Invalid update size");
            }
            if (!release.sha256.equals(hex(digest.digest()))) throw new IntegrityFailure("Update SHA-256 mismatch");
        } catch (java.security.NoSuchAlgorithmException error) { throw new IOException("SHA-256 unavailable"); }
        checkCancelled(control);
    }

    static String hex(byte[] value) {
        StringBuilder result = new StringBuilder(value.length * 2);
        for (byte item : value) result.append(String.format(Locale.US, "%02x", item & 255));
        return result.toString();
    }

    private static void removePartial(File file) throws IOException {
        if (file.exists() && !file.delete()) throw new IOException("Could not reset update partial file");
    }

    private static void checkCancelled(Control control) throws Cancelled {
        if (control.cancelled() || Thread.currentThread().isInterrupted()) throw new Cancelled();
    }
}
