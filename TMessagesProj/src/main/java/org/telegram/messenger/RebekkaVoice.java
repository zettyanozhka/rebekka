package org.telegram.messenger;

import android.content.Context;
import org.json.JSONObject;
import org.telegram.messenger.video.AudioDecoder;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.*;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class RebekkaVoice {
    private static final String MODEL = "vosk-model-small-ru-0.22";
    private static final ExecutorService queue = Executors.newSingleThreadExecutor();
    public interface Callback { void done(String text, String error); }

    public static void run(MessageObject msg, Callback callback) {
        queue.execute(() -> {
            try {
                String path = msg.messageOwner.attachPath;
                File audio = path == null ? null : new File(path);
                if (audio == null || !audio.isFile()) {
                    audio = FileLoader.getInstance(msg.currentAccount).getPathToMessage(msg.messageOwner);
                }
                if (audio == null || !audio.isFile()) {
                    AndroidUtilities.runOnUIThread(() -> callback.done(null, "Сначала скачайте голосовое сообщение"));
                    return;
                }
                String text = recognize(ApplicationLoader.applicationContext, audio);
                AndroidUtilities.runOnUIThread(() -> callback.done(text, "Не удалось разобрать речь"));
            } catch (Exception | LinkageError | OutOfMemoryError e) {
                FileLog.e(e);
                AndroidUtilities.runOnUIThread(() -> callback.done(null, "Не удалось расшифровать голосовое на устройстве"));
            }
        });
    }

    private static String modelPath(Context context) throws IOException {
        File parent = context.getNoBackupFilesDir();
        File model = new File(parent, MODEL);
        File ready = new File(model, ".ready");
        if (!ready.isFile()) {
            byte[] buf = new byte[65536];
            try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(context.getAssets().open(MODEL + ".zip")))) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (entry.isDirectory()) continue;
                    File file = new File(parent, entry.getName());
                    if (!file.getCanonicalPath().startsWith(model.getCanonicalPath() + File.separator)) throw new IOException("model path");
                    File dir = file.getParentFile();
                    if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("model directory");
                    try (OutputStream out = new BufferedOutputStream(new FileOutputStream(file))) {
                        int count;
                        while ((count = zip.read(buf)) != -1) out.write(buf, 0, count);
                    }
                }
            }
            if (!new File(model, "am/final.mdl").isFile() || !ready.createNewFile()) throw new IOException("incomplete model");
        }
        return model.getAbsolutePath();
    }

    public static String recognize(Context context, File audio) throws Exception {
        StringBuilder text = new StringBuilder();
        try (Model model = new Model(modelPath(context))) {
            AudioDecoder decoder = new AudioDecoder(audio.getAbsolutePath());
            try {
                if (decoder.getEndTimeUs() < 0) decoder.setEndTimeUs(Long.MAX_VALUE);
                decoder.start();
                try (Recognizer recognizer = new Recognizer(model, decoder.getSampleRate())) {
                    short[] pcm = new short[8192];
                    while (!decoder.isDecodingDone()) {
                        AudioDecoder.DecodedBufferData block = decoder.decode();
                        if (block.index < 0) continue;
                        try {
                            if (block.byteBuffer == null || block.size == 0) continue;
                            ShortBuffer samples = block.byteBuffer.order(ByteOrder.nativeOrder()).asShortBuffer();
                            int channels = decoder.getChannelCount();
                            if (channels < 1 || channels > 8) throw new IOException("audio channels");
                            while (samples.remaining() >= channels) {
                                int n = Math.min(pcm.length, samples.remaining() / channels);
                                for (int i = 0; i < n; i++) {
                                    int sum = 0;
                                    for (int c = 0; c < channels; c++) sum += samples.get();
                                    pcm[i] = (short)(sum / channels);
                                }
                                if (recognizer.acceptWaveForm(pcm, n)) append(text, recognizer.getResult());
                            }
                        } finally {
                            decoder.releaseOutputBuffer(block.index);
                        }
                    }
                    append(text, recognizer.getFinalResult());
                }
            } finally {
                decoder.release();
            }
        }
        return text.toString();
    }

    private static void append(StringBuilder result, String json) throws Exception {
        String part = new JSONObject(json).optString("text").trim();
        if (!part.isEmpty()) {
            if (result.length() > 0) result.append(' ');
            result.append(part);
        }
    }
}
