package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Movie;
import android.graphics.Paint;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;

import org.telegram.messenger.rebekka.RebekkaLocalMediaPolicy;
import org.telegram.messenger.rebekka.RebekkaBannerCrop;
import org.telegram.messenger.rebekka.RebekkaYuv420;
import org.telegram.messenger.rebekka.RebekkaMediaCommitGate;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Private normalized copies only. The selected URI is never modified, uploaded or retained. */
public final class RebekkaLocalMedia {
    private static final ThreadPoolExecutor WORK = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(3));
    private static final int MAX_POSTER_PROBES = 180;
    private static final int POSTER_PROBE_EDGE = 160;
    public interface Callback { void complete(File file, String error); }
    public interface ProgressCallback { void progress(int percentage); }
    public interface PreviewCallback { void complete(Bitmap bitmap, String error); }
    private RebekkaLocalMedia() { }
    private static SharedPreferences prefs() { return ApplicationLoader.applicationContext.getSharedPreferences("rebekka_local_media_v1", Context.MODE_PRIVATE); }
    private static File directory() {
        File result = new File(ApplicationLoader.applicationContext.getFilesDir(), "rebekka-local-media");
        if (!result.isDirectory() && !result.mkdirs()) throw new IllegalStateException("Не удалось открыть локальное хранилище");
        return result;
    }
    private static String key(int account, long peer, boolean banner) {
        return account + "_" + UserConfig.getInstance(account).getClientUserId() + (banner ? "_banner_" + peer : "_wallpaper");
    }
    public static File get(int account, long peer, boolean banner) {
        try {
            String name = prefs().getString(key(account, peer, banner), null);
            if (name == null || !name.matches("[a-f0-9-]{36}\\.(jpg|mp4)")) return null;
            File file = new File(directory(), name);
            return file.isFile() && RebekkaLocalMediaPolicy.validOutput(file.length()) ? file : null;
        } catch (RuntimeException ignored) { return null; }
    }
    public static void remove(int account, long peer, boolean banner) {
        File old = get(account, peer, banner);
        if (!prefs().edit().remove(key(account, peer, banner)).commit()) throw new IllegalStateException("Не удалось сохранить настройки");
        if (old != null) old.delete();
    }
    public static Future<?> importMedia(int account, long peer, boolean banner, Uri uri, Callback callback) {
        return importMedia(account, peer, banner, uri, RebekkaBannerCrop.CENTER, callback);
    }
    public static Future<?> importMedia(int account, long peer, boolean banner, Uri uri, RebekkaBannerCrop crop, Callback callback) {
        return importMedia(account, peer, banner, uri, crop, null, callback);
    }
    public static Future<?> importMedia(int account, long peer, boolean banner, Uri uri, RebekkaBannerCrop crop, ProgressCallback progress, Callback callback) {
        final String ownerKey = key(account, peer, banner);
        final RebekkaBannerCrop transform = crop != null ? crop : RebekkaBannerCrop.CENTER;
        final RebekkaMediaCommitGate commitGate = new RebekkaMediaCommitGate();
        WORK.purge();
        FutureTask<Void> task = new FutureTask<Void>(() -> {
            File source = null, output = null;
            String error = null;
            try {
                source = copySource(uri);
                checkCancelled();
                boolean gif;
                try (FileInputStream in = new FileInputStream(source)) {
                    byte[] header = new byte[6];
                    gif = in.read(header) == 6 && header[0] == 'G' && header[1] == 'I' && header[2] == 'F';
                }
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(source.getPath(), bounds);
                boolean photo = bounds.outWidth > 0 && !gif;
                output = new File(directory(), UUID.randomUUID() + (photo ? ".jpg" : ".mp4"));
                if (photo) encodePhoto(source, output, banner, bounds, transform);
                else encodeLoop(source, output, banner, gif, bounds, transform, progress);
                checkCancelled();
                if (!RebekkaLocalMediaPolicy.validOutput(output.length())) throw new IllegalArgumentException("Обработанный файл больше 32 МБ");
                // Do not attach an import to another account after logout/account-slot reuse.
                if (!ownerKey.equals(key(account, peer, banner))) throw new IllegalStateException("Аккаунт изменился; выбери файл заново");
                File old = get(account, peer, banner);
                // FutureTask remains cancellable until run() returns, even
                // after preferences were saved. Claim this boundary first:
                // accepted cancellation must preserve both old preference and
                // old file; cancellation after it must keep the result callback.
                if (!commitGate.tryBeginCommit()) throw new InterruptedException();
                if (!prefs().edit().putString(ownerKey, output.getName()).commit()) throw new IllegalStateException("Не удалось сохранить настройки");
                if (old != null && !old.equals(output)) old.delete();
            } catch (Exception ex) {
                error = ex instanceof InterruptedException ? "Импорт отменён" : (ex.getMessage() == null ? "Не удалось обработать медиа" : ex.getMessage());
                if (output != null) output.delete();
                output = null;
            } catch (OutOfMemoryError ex) {
                error = "Файл слишком сложный для памяти устройства; выбери меньший";
                if (output != null) output.delete();
                output = null;
            } finally { if (source != null) source.delete(); }
            File result = output;
            String message = error;
            AndroidUtilities.runOnUIThread(() -> callback.complete(result, message));
            return null;
        }) {
            @Override public boolean cancel(boolean mayInterruptIfRunning) {
                return commitGate.tryCancel() && super.cancel(mayInterruptIfRunning);
            }
        };
        WORK.execute(task);
        return task;
    }
    /** Bounded animation poster; the source URI and private staging copy are never retained. */
    public static Future<?> loadPreview(Uri uri, PreviewCallback callback) {
        WORK.purge();
        return WORK.submit(() -> {
            File source = null;
            Bitmap bitmap = null;
            String error = null;
            try {
                source = copySource(uri);
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(source.getPath(), bounds);
                if (bounds.outWidth > 0) {
                    boolean gif;
                    try (FileInputStream in = new FileInputStream(source)) {
                        byte[] header = new byte[3];
                        gif = in.read(header) == 3 && header[0] == 'G' && header[1] == 'I' && header[2] == 'F';
                        if (gif &&
                                (source.length() > RebekkaLocalMediaPolicy.MAX_GIF_BYTES || bounds.outWidth > 2048 || bounds.outHeight > 2048))
                            throw new IllegalArgumentException("Для GIF: до 12 МБ и 2048×2048");
                    }
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inSampleSize = RebekkaLocalMediaPolicy.sampleSize(bounds.outWidth, bounds.outHeight);
                    bitmap = BitmapFactory.decodeFile(source.getPath(), options);
                    if (bitmap == null) throw new IllegalArgumentException("Не удалось прочитать изображение");
                    bitmap = orient(source, bitmap);
                    // GIFs often begin with a transparent/black disposal frame. A still
                    // frame-zero decoder made the whole crop editor appear broken.
                    if (gif && blankPoster(bitmap)) {
                        Movie movie = Movie.decodeFile(source.getPath());
                        if (movie != null) {
                            Bitmap frame = Bitmap.createBitmap(bitmap.getWidth(), bitmap.getHeight(), Bitmap.Config.ARGB_8888);
                            try {
                                Canvas canvas = new Canvas(frame);
                                int window = RebekkaLocalMediaPolicy.loopDuration(movie.duration() > 0 ? movie.duration() : 1000);
                                int probes = Math.min(MAX_POSTER_PROBES, RebekkaLocalMediaPolicy.frameCount(window));
                                for (int probe = 1; probe < probes; probe++) {
                                    checkCancelled();
                                    canvas.drawColor(Color.BLACK);
                                    canvas.save();
                                    canvas.scale(frame.getWidth() / (float) movie.width(), frame.getHeight() / (float) movie.height());
                                    movie.setTime(posterProbeTime(probe, probes, window)); movie.draw(canvas, 0, 0);
                                    canvas.restore();
                                    if (!blankPoster(frame)) { bitmap.recycle(); bitmap = frame; frame = null; break; }
                                }
                            } finally { if (frame != null) frame.recycle(); }
                        }
                    }
                } else {
                    MediaMetadataRetriever retriever = new MediaMetadataRetriever();
                    try {
                        retriever.setDataSource(source.getPath());
                        int width = Integer.parseInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                        int height = Integer.parseInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                        if (width <= 0 || height <= 0 || width > 7680 || height > 7680 || (long) width * height > 34_000_000) throw new IllegalArgumentException("Видео слишком большого разрешения");
                        bitmap = Build.VERSION.SDK_INT >= 27 ? retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 1280, 1280) : retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                        if (bitmap == null) throw new IllegalArgumentException("Не удалось прочитать видео");
                        bitmap = boundedVideoPoster(bitmap);
                        if (blankPoster(bitmap)) {
                            int window = RebekkaLocalMediaPolicy.loopDuration(Long.parseLong(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)));
                            int probes = Math.min(MAX_POSTER_PROBES, RebekkaLocalMediaPolicy.frameCount(window));
                            for (int probe = 1; probe < probes; probe++) {
                                checkCancelled();
                                long timeUs = posterProbeTime(probe, probes, window) * 1000L;
                                // Scan at thumbnail size; allocate a full poster only
                                // once a real visible frame is found. At most one
                                // scratch frame lives alongside the retained poster.
                                Bitmap frame = Build.VERSION.SDK_INT >= 27 ? retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, POSTER_PROBE_EDGE, POSTER_PROBE_EDGE) : retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST);
                                boolean visible;
                                try { visible = frame != null && !blankPoster(frame); }
                                finally { if (frame != null) frame.recycle(); }
                                if (visible) {
                                    checkCancelled();
                                    Bitmap poster = Build.VERSION.SDK_INT >= 27 ? retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, 1280, 1280) : retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST);
                                    if (poster == null) throw new IllegalArgumentException("Не удалось прочитать кадр видео");
                                    bitmap.recycle(); bitmap = poster;
                                    bitmap = boundedVideoPoster(bitmap);
                                    break;
                                }
                            }
                        }
                    } finally { retriever.release(); }
                }
                checkCancelled();
            } catch (Exception ex) {
                error = ex instanceof InterruptedException ? "Импорт отменён" : "Не удалось открыть медиа";
                if (bitmap != null) bitmap.recycle();
                bitmap = null;
            } catch (OutOfMemoryError ex) {
                error = "Выберите файл меньшего размера";
                if (bitmap != null) bitmap.recycle();
                bitmap = null;
            } finally { if (source != null) source.delete(); }
            Bitmap result = bitmap;
            String message = error;
            AndroidUtilities.runOnUIThread(() -> callback.complete(result, message));
        });
    }
    /** Probe exported frame times, never a later unexported scene or an intervening blank GIF disposal frame. */
    private static int posterProbeTime(int probe, int probes, int windowMs) {
        int finalFrame = RebekkaLocalMediaPolicy.frameCount(windowMs) - 1;
        int frame = probes <= 1 ? 0 : (int) ((long) probe * finalFrame / (probes - 1));
        return frame * 1000 / RebekkaLocalMediaPolicy.FPS;
    }
    private static Bitmap boundedVideoPoster(Bitmap bitmap) {
        if (bitmap.getWidth() <= 2048 && bitmap.getHeight() <= 2048) return bitmap;
        float scale = 2048f / Math.max(bitmap.getWidth(), bitmap.getHeight());
        Bitmap result = Bitmap.createScaledBitmap(bitmap, Math.max(1, Math.round(bitmap.getWidth() * scale)), Math.max(1, Math.round(bitmap.getHeight() * scale)), true);
        if (result != bitmap) bitmap.recycle();
        return result;
    }
    /** Sparse RGB/alpha probe, only for choosing a useful animation poster; never rejects photos. */
    private static boolean blankPoster(Bitmap bitmap) {
        for (int y = 0; y < 7; y++) for (int x = 0; x < 7; x++) {
            int color = bitmap.getPixel((2 * x + 1) * bitmap.getWidth() / 14, (2 * y + 1) * bitmap.getHeight() / 14);
            if (Color.alpha(color) > 8 && (Color.red(color) > 12 || Color.green(color) > 12 || Color.blue(color) > 12)) return false;
        }
        return true;
    }
    private static File copySource(Uri uri) throws Exception {
        if (uri == null || !("content".equals(uri.getScheme()) || "file".equals(uri.getScheme()))) throw new IllegalArgumentException("Выберите файл с устройства");
        File source = new File(ApplicationLoader.applicationContext.getCacheDir(), "rebekka-import-" + UUID.randomUUID());
        try (InputStream input = ApplicationLoader.applicationContext.getContentResolver().openInputStream(uri); FileOutputStream dest = new FileOutputStream(source)) {
            if (input == null) throw new IllegalArgumentException("Файл недоступен");
            byte[] buffer = new byte[65536];
            long total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                checkCancelled();
                total += count;
                if (total > RebekkaLocalMediaPolicy.MAX_SOURCE_BYTES) throw new IllegalArgumentException("Исходный файл больше 128 МБ");
                dest.write(buffer, 0, count);
            }
            return source;
        } catch (Exception | OutOfMemoryError ex) { source.delete(); throw ex; }
    }
    private static void checkCancelled() throws InterruptedException { if (Thread.currentThread().isInterrupted()) throw new InterruptedException(); }
    private static Bitmap crop(Bitmap input, int width, int height, RebekkaBannerCrop transform) {
        Bitmap result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(result);
        canvas.drawColor(Color.BLACK);
        float[] placed = transform.placement(input.getWidth(), input.getHeight(), width, height);
        Matrix matrix = new Matrix();
        matrix.setScale(placed[0], placed[0]);
        matrix.postTranslate(placed[1], placed[2]);
        canvas.drawBitmap(input, matrix, new Paint(Paint.FILTER_BITMAP_FLAG));
        return result;
    }
    private static Bitmap orient(File source, Bitmap bitmap) throws Exception {
        try {
            androidx.exifinterface.media.ExifInterface exif = new androidx.exifinterface.media.ExifInterface(source);
            int rotation = exif.getRotationDegrees();
            if (rotation != 0 || exif.isFlipped()) {
                Matrix transform = new Matrix();
                if (exif.isFlipped()) transform.postScale(-1, 1);
                transform.postRotate(rotation);
                Bitmap oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), transform, true);
                if (oriented != bitmap) { bitmap.recycle(); bitmap = oriented; }
            }
        } catch (java.io.IOException ignored) { }
        return bitmap;
    }
    private static void encodePhoto(File source, File output, boolean banner, BitmapFactory.Options bounds, RebekkaBannerCrop transform) throws Exception {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = RebekkaLocalMediaPolicy.sampleSize(bounds.outWidth, bounds.outHeight);
        Bitmap decoded = BitmapFactory.decodeFile(source.getPath(), options);
        if (decoded == null) throw new IllegalArgumentException("Не удалось прочитать изображение");
        Bitmap image = null;
        try {
            decoded = orient(source, decoded);
            int[] size = RebekkaLocalMediaPolicy.outputSize(decoded.getWidth(), decoded.getHeight(), banner, transform.zoom, false);
            image = crop(decoded, size[0], size[1], transform);
            checkCancelled();
            // Encode once from source pixels. Re-importing an untouched source is
            // never a chain of successively lower JPEG quality attempts.
            try (FileOutputStream stream = new FileOutputStream(output)) {
                if (!image.compress(Bitmap.CompressFormat.JPEG, 94, stream)) throw new IllegalStateException("Не удалось сохранить фото");
            }
            if (!RebekkaLocalMediaPolicy.validOutput(output.length())) throw new IllegalArgumentException("Обработанное фото больше 32 МБ");
        } finally { if (image != null) image.recycle(); decoded.recycle(); }
    }
    private static void encodeLoop(File source, File output, boolean banner, boolean gif, BitmapFactory.Options bounds, RebekkaBannerCrop transform, ProgressCallback progress) throws Exception {
        Movie movie = null;
        MediaMetadataRetriever retriever = null;
        try {
            int duration, sourceWidth, sourceHeight;
            if (gif) {
                if (source.length() > RebekkaLocalMediaPolicy.MAX_GIF_BYTES || bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > 2048 || bounds.outHeight > 2048) throw new IllegalArgumentException("Для GIF: до 12 МБ и 2048×2048");
                movie = Movie.decodeFile(source.getPath());
                if (movie == null) throw new IllegalArgumentException("Этот GIF не поддерживается");
                duration = RebekkaLocalMediaPolicy.loopDuration(movie.duration() > 0 ? movie.duration() : 1000);
                sourceWidth = movie.width(); sourceHeight = movie.height();
            } else {
                retriever = new MediaMetadataRetriever();
                retriever.setDataSource(source.getPath());
                duration = RebekkaLocalMediaPolicy.loopDuration(Long.parseLong(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)));
                sourceWidth = Integer.parseInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                sourceHeight = Integer.parseInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                if (sourceWidth <= 0 || sourceHeight <= 0 || sourceWidth > 7680 || sourceHeight > 7680 || (long) sourceWidth * sourceHeight > 34_000_000) throw new IllegalArgumentException("Видео слишком большого разрешения");
                String rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
                if ("90".equals(rotation) || "270".equals(rotation)) { int swap = sourceWidth; sourceWidth = sourceHeight; sourceHeight = swap; }
            }
            int[] size = RebekkaLocalMediaPolicy.outputSize(sourceWidth, sourceHeight, banner, transform.zoom, true);
            List<EncoderChoice> choices = encoderChoices(size[0], size[1]);
            long deadline = android.os.SystemClock.elapsedRealtime() + 90_000;
            Exception lastFailure = null;
            for (int attempt = 0; attempt < Math.min(choices.size(), 6); attempt++) {
                checkCancelled();
                if (android.os.SystemClock.elapsedRealtime() >= deadline) break;
                EncoderChoice choice = choices.get(attempt);
                try {
                    encodeLoopAttempt(output, movie, retriever, duration, sourceWidth, sourceHeight, choice, transform, deadline, progress);
                    return;
                } catch (MediaCodec.CodecException | EncoderFailure ex) {
                    // Vendor codecs can reject a format even after advertising it.
                    // Retry another compatible encoder/viewport from the original,
                    // never recompress a failed derivative or alter the source.
                    lastFailure = ex;
                    FileLog.e(ex);
                    output.delete();
                }
            }
            if (lastFailure != null) FileLog.e(lastFailure);
            throw new IllegalArgumentException("Не удалось сохранить анимацию кодировщиком устройства. Попробуйте другое видео или GIF.");
        } finally { if (retriever != null) try { retriever.release(); } catch (Exception ignored) { } }
    }
    private static final class EncoderFailure extends Exception {
        EncoderFailure(String message) { super(message); }
        EncoderFailure(Exception cause) { super(cause); }
    }
    private static final class EncoderChoice {
        final String name;
        final int width, height, bitrate;
        EncoderChoice(String name, int width, int height, int bitrate) {
            this.name = name; this.width = width; this.height = height; this.bitrate = bitrate;
        }
    }
    /** Prefer full source detail, but never ask an arbitrary first AVC codec for an unsupported viewport. */
    private static List<EncoderChoice> encoderChoices(int width, int height) {
        List<EncoderChoice> result = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        for (MediaCodecInfo codec : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (!codec.isEncoder() || Build.VERSION.SDK_INT >= 29 && codec.isAlias()) continue;
            try {
                MediaCodecInfo.CodecCapabilities capabilities = codec.getCapabilitiesForType("video/avc");
                boolean flexible = false;
                for (int color : capabilities.colorFormats) if (color == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible) flexible = true;
                if (!flexible) continue;
                MediaCodecInfo.VideoCapabilities video = capabilities.getVideoCapabilities();
                if (video == null) continue;
                for (int maxEdge : new int[]{RebekkaLocalMediaPolicy.MAX_VIDEO_EDGE, 1280, 960}) {
                    int[] aligned = RebekkaLocalMediaPolicy.alignedVideoSize(width, height, video.getWidthAlignment(), video.getHeightAlignment(), maxEdge);
                    if (aligned == null || !video.areSizeAndRateSupported(aligned[0], aligned[1], RebekkaLocalMediaPolicy.FPS)) continue;
                    int bitrate = video.getBitrateRange().clamp(RebekkaLocalMediaPolicy.videoBitrate(aligned[0], aligned[1]));
                    MediaFormat format = encodingFormat(aligned[0], aligned[1], bitrate);
                    if (!capabilities.isFormatSupported(format)) continue;
                    String key = codec.getName() + ':' + aligned[0] + 'x' + aligned[1];
                    if (seen.add(key)) result.add(new EncoderChoice(codec.getName(), aligned[0], aligned[1], bitrate));
                }
            } catch (RuntimeException ignored) { /* Some codecs do not implement AVC or report malformed ranges. */ }
        }
        // Stable ordering preserves the platform preference among equal-resolution codecs.
        Collections.sort(result, Comparator.comparingLong((EncoderChoice c) -> (long) c.width * c.height).reversed());
        return result;
    }
    private static MediaFormat encodingFormat(int width, int height, int bitrate) {
        MediaFormat format = MediaFormat.createVideoFormat("video/avc", width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, RebekkaLocalMediaPolicy.FPS);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        return format;
    }
    private static void encodeLoopAttempt(File output, Movie movie, MediaMetadataRetriever retriever, int duration,
            int sourceWidth, int sourceHeight, EncoderChoice choice, RebekkaBannerCrop transform, long deadline, ProgressCallback progress) throws Exception {
        MediaCodec codec = null;
        MediaMuxer muxer = null;
        boolean started = false, completed = false;
        try {
            int width = choice.width, height = choice.height;
            // Request enough pixels for the selected cover crop, not an image
            // already fitted inside the destination rectangle (which discards
            // detail before the user-selected zoom is applied).
            float decodeScale = Math.min(1f, Math.max(width / (float) sourceWidth, height / (float) sourceHeight) * transform.zoom);
            int frameWidth = Math.max(1, Math.round(sourceWidth * decodeScale));
            int frameHeight = Math.max(1, Math.round(sourceHeight * decodeScale));
            int frameSample = RebekkaLocalMediaPolicy.sampleSize(frameWidth, frameHeight);
            frameWidth = Math.max(1, frameWidth / frameSample);
            frameHeight = Math.max(1, frameHeight / frameSample);
            MediaFormat format = encodingFormat(width, height, choice.bitrate);
            try { codec = MediaCodec.createByCodecName(choice.name); }
            catch (java.io.IOException ex) { throw new EncoderFailure(ex); }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            muxer = new MediaMuxer(output.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int totalFrames = RebekkaLocalMediaPolicy.frameCount(duration), submitted = 0, track = -1;
            boolean sentEnd = false, done = false;
            long attemptDeadline = Math.min(deadline, android.os.SystemClock.elapsedRealtime() + 45_000);
            long lastProgress = android.os.SystemClock.elapsedRealtime();
            long encodedBytes = 0;
            int reportedPercent = -1;
            YuvWriter writer = new YuvWriter(width);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (!done) {
                checkCancelled();
                long now = android.os.SystemClock.elapsedRealtime();
                if (now > attemptDeadline || now - lastProgress > 12_000) throw new EncoderFailure("Кодировщик не завершил обработку вовремя");
                if (!sentEnd) {
                    int index = codec.dequeueInputBuffer(10000);
                    if (index >= 0) {
                        long timestamp = submitted * 1_000_000L / RebekkaLocalMediaPolicy.FPS;
                        if (submitted == totalFrames) {
                            codec.queueInputBuffer(index, 0, 0, timestamp, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            sentEnd = true;
                        } else {
                            Bitmap frame;
                            if (movie != null) {
                                frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                                Canvas canvas = new Canvas(frame);
                                canvas.drawColor(Color.BLACK);
                                float[] placed = transform.placement(movie.width(), movie.height(), width, height);
                                canvas.translate(placed[1], placed[2]);
                                canvas.scale(placed[0], placed[0]);
                                movie.setTime((int) (timestamp / 1000));
                                movie.draw(canvas, 0, 0);
                            } else {
                                Bitmap raw = Build.VERSION.SDK_INT >= 27 ? retriever.getScaledFrameAtTime(timestamp, MediaMetadataRetriever.OPTION_CLOSEST, frameWidth, frameHeight) : retriever.getFrameAtTime(timestamp, MediaMetadataRetriever.OPTION_CLOSEST);
                                if (raw == null) throw new java.io.IOException("Не удалось прочитать кадр видео");
                                try { frame = crop(raw, width, height, transform); } finally { raw.recycle(); }
                            }
                            Image input = codec.getInputImage(index);
                            if (input == null) { frame.recycle(); throw new EncoderFailure("Кодировщик устройства не поддерживает этот формат"); }
                            try { writer.write(frame, input); } finally { frame.recycle(); input.close(); }
                            codec.queueInputBuffer(index, 0, width * height * 3 / 2, timestamp, 0);
                            submitted++;
                            lastProgress = android.os.SystemClock.elapsedRealtime();
                            int percent = Math.min(99, submitted * 100 / totalFrames);
                            if (progress != null && percent >= reportedPercent + 3) {
                                reportedPercent = percent;
                                AndroidUtilities.runOnUIThread(() -> progress.progress(percent));
                            }
                        }
                    }
                }
                int index;
                while ((index = codec.dequeueOutputBuffer(info, 10000)) != MediaCodec.INFO_TRY_AGAIN_LATER) {
                    checkCancelled();
                    if (android.os.SystemClock.elapsedRealtime() > attemptDeadline) throw new EncoderFailure("Обработка заняла слишком много времени");
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (started) throw new IllegalStateException("Формат кодировщика изменился повторно");
                        track = muxer.addTrack(codec.getOutputFormat()); muxer.start(); started = true;
                    } else if (index >= 0) {
                        ByteBuffer encoded = codec.getOutputBuffer(index);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0;
                        if (info.size > 0) {
                            if (!started || encoded == null) throw new IllegalStateException("Некорректный поток кодировщика");
                            encoded.position(info.offset); encoded.limit(info.offset + info.size);
                            muxer.writeSampleData(track, encoded, info);
                            encodedBytes += info.size;
                            lastProgress = android.os.SystemClock.elapsedRealtime();
                            if (encodedBytes > RebekkaLocalMediaPolicy.MAX_OUTPUT_BYTES) throw new IllegalArgumentException("Обработанное видео больше 32 МБ");
                        }
                        done = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                        codec.releaseOutputBuffer(index, false);
                        if (done) break;
                    }
                }
            }
            if (!started) throw new IllegalArgumentException("Не удалось создать видео");
            completed = true;
        } catch (IllegalStateException | IllegalArgumentException ex) {
            throw new EncoderFailure(ex);
        } finally {
            if (codec != null) { try { codec.stop(); } catch (Exception ignored) { } try { codec.release(); } catch (Exception ignored) { } }
            if (muxer != null) {
                try { if (started) muxer.stop(); }
                catch (Exception ex) { if (completed) throw new EncoderFailure(ex); }
                finally { try { muxer.release(); } catch (Exception ignored) { } }
            }
        }
    }
    private static final class YuvWriter {
        final int[] pixels;
        final byte[] yRow, uRow, vRow;
        YuvWriter(int width) { pixels = new int[width * 2]; yRow = new byte[width * 2]; uRow = new byte[width / 2]; vRow = new byte[width / 2]; }
        void write(Bitmap bitmap, Image image) throws InterruptedException, EncoderFailure {
            int width = bitmap.getWidth(), height = bitmap.getHeight();
            Image.Plane[] planes = image.getPlanes();
            if (planes.length != 3 || image.getWidth() < width || image.getHeight() < height) throw new EncoderFailure("Неподдерживаемый YUV");
            ByteBuffer[] buffers = new ByteBuffer[3];
            int[] starts = new int[3];
            for (int p = 0; p < 3; p++) { buffers[p] = planes[p].getBuffer().duplicate(); starts[p] = buffers[p].position(); }
            for (int y = 0; y < height; y += 2) {
                checkCancelled();
                bitmap.getPixels(pixels, 0, width, 0, y, width, 2);
                RebekkaYuv420.convertRows(pixels, width, yRow, uRow, vRow);
                row(buffers[0], starts[0], planes[0], y, yRow, 0, width);
                row(buffers[0], starts[0], planes[0], y + 1, yRow, width, width);
                row(buffers[1], starts[1], planes[1], y / 2, uRow, 0, width / 2);
                row(buffers[2], starts[2], planes[2], y / 2, vRow, 0, width / 2);
            }
        }
        private static void row(ByteBuffer buffer, int start, Image.Plane plane, int y, byte[] bytes, int offset, int count) throws EncoderFailure {
            try { RebekkaYuv420.putRow(buffer, start, plane.getRowStride(), plane.getPixelStride(), y, bytes, offset, count); }
            catch (IllegalArgumentException ex) { throw new EncoderFailure(ex); }
        }
    }
}
